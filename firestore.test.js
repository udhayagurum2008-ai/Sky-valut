const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_001";
const BOB_UID = "bob_uid_002";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validProfilePayload(uid, now = new Date(Date.now() - 1000)) {
  return {
    userId: uid,
    email: `${uid}@skyvault.app`,
    displayName: "Alex Morgan",
    storageLimitBytes: 1000000000000,
    createdAt: now,
    updatedAt: now,
  };
}

function validFilePayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    name: "Aurora_Lake.jpg",
    fileType: "PHOTO",
    sizeBytes: 4200000,
    mimeType: "image/jpeg",
    b2ObjectKey: `users/${uid}/file_1/Aurora_Lake.jpg`,
    b2VersionsCount: 1,
    favourite: false,
    trashed: false,
    shareEnabled: false,
    shareViewsCount: 0,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write profiles or files", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set(validProfilePayload(ALICE_UID))
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("files").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("files")
      .doc("file_1")
      .set(validFilePayload(ALICE_UID))
  );
});

test("Owner can create & update their profile, cannot tamper with quota or shadow fields", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const profileRef = aliceDb.collection("users").doc(ALICE_UID);

  await assertSucceeds(profileRef.set(validProfilePayload(ALICE_UID)));
  await assertSucceeds(profileRef.get());

  // Valid partial update
  await assertSucceeds(
    profileRef.update({
      displayName: "Alex M.",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Quota tampering must fail
  await assertFails(
    profileRef.update({
      storageLimitBytes: 999999999999,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Shadow field injection must fail
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .update({
        isAdmin: true,
        updatedAt: new Date(Date.now() - 500),
      })
  );
});

test("Owner can CRUD vault files with exact Kotlin payloads and list subcollection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const filesCol = aliceDb.collection("users").doc(ALICE_UID).collection("files");

  // List empty subcollection (mirrors observeVaultItems)
  await assertSucceeds(filesCol.get());

  // Create file (no @DocumentId `id` field)
  await assertSucceeds(filesCol.doc("file_1").set(validFilePayload(ALICE_UID)));

  // Reject payload containing @DocumentId `id` key
  await assertFails(
    filesCol.doc("file_bad_id").set({
      id: "file_bad_id",
      ...validFilePayload(ALICE_UID),
    })
  );

  // Reject future tampered timestamp
  await assertFails(
    filesCol.doc("file_future").set(
      validFilePayload(ALICE_UID, {
        createdAt: new Date(Date.now() + 60000),
        updatedAt: new Date(Date.now() + 60000),
      })
    )
  );

  // Action: Rename & Move
  await assertSucceeds(
    filesCol.doc("file_1").update({
      name: "Aurora_Final.jpg",
      parentFolderId: "folder_trips",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Action: Toggle Favourite
  await assertSucceeds(
    filesCol.doc("file_1").update({
      favourite: true,
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Action: Manage Share Link
  await assertSucceeds(
    filesCol.doc("file_1").update({
      shareToken: "sv_12345",
      shareUrl: "https://skyvault.app/s/sv_12345",
      shareEnabled: true,
      shareExpiryOption: "DAYS_7",
      shareExpiresAtMs: Date.now() + 7 * 86400000,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Action: Move to Trash
  await assertSucceeds(
    filesCol.doc("file_1").update({
      trashed: true,
      trashedAtMs: Date.now(),
      shareEnabled: false,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Immutable createdAt mutation must fail
  await assertFails(
    filesCol.doc("file_1").update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Delete permanently
  await assertSucceeds(filesCol.doc("file_1").delete());
});

test("Cross-user isolation: Bob cannot read, list, create, update, or delete Alice's vault", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db
      .collection("users")
      .doc(ALICE_UID)
      .collection("files")
      .doc("alice_secret")
      .set(validFilePayload(ALICE_UID));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceFilesFromBob = bobDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("files");

  await assertFails(aliceFilesFromBob.get());
  await assertFails(aliceFilesFromBob.doc("alice_secret").get());
  await assertFails(
    aliceFilesFromBob.doc("alice_secret").update({
      name: "Hijacked.jpg",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(aliceFilesFromBob.doc("alice_secret").delete());
  await assertFails(
    aliceFilesFromBob.doc("injected").set(validFilePayload(BOB_UID))
  );
});

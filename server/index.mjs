import "dotenv/config";
import crypto from "node:crypto";
import express from "express";
import cors from "cors";
import helmet from "helmet";
import { initializeApp, applicationDefault, getApps } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore, FieldValue } from "firebase-admin/firestore";
import {
  S3Client,
  PutObjectCommand,
  GetObjectCommand,
  CreateMultipartUploadCommand,
  UploadPartCommand,
  CompleteMultipartUploadCommand,
  AbortMultipartUploadCommand,
  ListObjectVersionsCommand,
  DeleteObjectsCommand,
} from "@aws-sdk/client-s3";
import { getSignedUrl } from "@aws-sdk/s3-request-presigner";

const ONE_TB_BYTES = 1_000_000_000_000; // 1000 GB hard quota
const MAX_SINGLE_PART_BYTES = 16 * 1024 * 1024; // 16 MB
const MULTIPART_CHUNK_BYTES = 8 * 1024 * 1024; // 8 MB per part (B2 minimum is 5 MB)
const UPLOAD_URL_TTL_SECONDS = 600; // 10 minutes
const DOWNLOAD_URL_TTL_SECONDS = 300; // 5 minutes
const TRASH_RETENTION_MS = 30 * 24 * 60 * 60 * 1000; // 30 days

// Validate required server-only environment variables at startup
const requiredEnv = ["B2_KEY_ID", "B2_APP_KEY", "B2_BUCKET", "B2_ENDPOINT", "B2_REGION", "ALLOWED_EMAILS"];
const missingEnv = requiredEnv.filter((key) => !process.env[key]);
if (missingEnv.length > 0) {
  console.warn(`[SkyVault Server] Missing environment variables: ${missingEnv.join(", ")}`);
}

const allowedEmails = new Set(
  (process.env.ALLOWED_EMAILS || "")
    .split(",")
    .map((e) => e.trim().toLowerCase())
    .filter(Boolean)
);

if (getApps().length === 0) {
  initializeApp({ credential: applicationDefault() });
}

const auth = getAuth();
const databaseId =
  process.env.FIREBASE_DATABASE_ID ||
  "ai-studio-android-skyvault-b9f78e24-a07d-46b8-af0d-d7143f3dc8a8";
const db = getFirestore(databaseId);

const s3 = new S3Client({
  region: process.env.B2_REGION || "us-west-004",
  endpoint: process.env.B2_ENDPOINT,
  forcePathStyle: true,
  requestChecksumCalculation: "WHEN_REQUIRED",
  responseChecksumValidation: "WHEN_REQUIRED",
  credentials: {
    accessKeyId: process.env.B2_KEY_ID || "",
    secretAccessKey: process.env.B2_APP_KEY || "",
  },
});

const app = express();
app.use(helmet());
app.use(express.json({ limit: "256kb" }));

const corsOrigins = (process.env.CORS_ORIGINS || "")
  .split(",")
  .map((o) => o.trim())
  .filter(Boolean);

app.use(
  cors({
    origin(origin, cb) {
      // Allow native mobile clients (no Origin header) and explicitly allowlisted origins
      if (!origin || corsOrigins.includes(origin)) return cb(null, true);
      return cb(new Error("Origin not allowed by CORS policy"));
    },
    credentials: true,
  })
);

function sanitizeFileName(name) {
  const base = String(name || "file")
    .replace(/[/\\]/g, "_")
    .replace(/[^a-zA-Z0-9._-]/g, "_")
    .slice(0, 180);
  return base.length > 0 ? base : "file";
}

function assertOwnedKey(uid, objectKey) {
  const expectedPrefix = `users/${uid}/`;
  if (typeof objectKey !== "string" || !objectKey.startsWith(expectedPrefix) || objectKey.includes("..")) {
    return false;
  }
  return true;
}

async function getUserUsedBytes(uid) {
  const snap = await db.collection("users").doc(uid).collection("files").get();
  let total = 0;
  for (const doc of snap.docs) {
    const data = doc.data();
    if (data.fileType !== "FOLDER" && typeof data.sizeBytes === "number" && data.sizeBytes > 0) {
      total += data.sizeBytes;
    }
  }
  return total;
}

// Mandatory auth + ALLOWED_EMAILS middleware on every protected route
async function requireAllowedUser(req, res, next) {
  try {
    const header = req.headers.authorization || "";
    if (!header.startsWith("Bearer ")) {
      return res.status(401).json({ error: "Missing Bearer ID token" });
    }
    const idToken = header.slice(7).trim();
    const decoded = await auth.verifyIdToken(idToken, true);
    const email = (decoded.email || "").toLowerCase();

    if (!email || decoded.email_verified !== true) {
      return res.status(403).json({ error: "Verified Google email is required" });
    }
    if (allowedEmails.size > 0 && !allowedEmails.has(email)) {
      return res.status(403).json({ error: "Access restricted: email is not in ALLOWED_EMAILS" });
    }

    req.user = { uid: decoded.uid, email };
    return next();
  } catch (err) {
    return res.status(401).json({ error: "Invalid or expired Firebase ID token" });
  }
}

app.get("/health", (_req, res) => {
  res.json({ ok: true, service: "skyvault-b2-server" });
});

// 1. Verify login + allowlist + authoritative quota
app.get("/api/auth/verify", requireAllowedUser, async (req, res) => {
  try {
    const usedBytes = await getUserUsedBytes(req.user.uid);
    return res.json({
      allowed: true,
      uid: req.user.uid,
      email: req.user.email,
      usedBytes,
      limitBytes: ONE_TB_BYTES,
    });
  } catch (err) {
    console.error("[verify] error", err);
    return res.status(500).json({ error: "Failed to verify vault quota" });
  }
});

// 2. Single-part presigned PUT URL (files <= 16 MB) with server-side 1000 GB check
app.post("/api/uploads/presign", requireAllowedUser, async (req, res) => {
  try {
    const { fileName, mimeType, sizeBytes, includeThumbnail } = req.body || {};
    const parsedSize = Number(sizeBytes);
    if (!fileName || !Number.isFinite(parsedSize) || parsedSize < 0 || parsedSize > MAX_SINGLE_PART_BYTES) {
      return res.status(400).json({ error: "Invalid file metadata or file exceeds single-part limit" });
    }

    const usedBytes = await getUserUsedBytes(req.user.uid);
    if (usedBytes + parsedSize > ONE_TB_BYTES) {
      return res.status(413).json({
        error: "Storage quota exceeded (1000 GB limit)",
        usedBytes,
        limitBytes: ONE_TB_BYTES,
      });
    }

    const fileId = crypto.randomUUID().replace(/-/g, "");
    const objectKey = `users/${req.user.uid}/vault/v2/${fileId}.enc`;
    const contentType = "application/octet-stream";

    const putUrl = await getSignedUrl(
      s3,
      new PutObjectCommand({
        Bucket: process.env.B2_BUCKET,
        Key: objectKey,
        ContentType: contentType,
      }),
      { expiresIn: UPLOAD_URL_TTL_SECONDS }
    );

    let thumbnailKey = null;
    let thumbnailPutUrl = null;
    if (includeThumbnail === true) {
      thumbnailKey = `users/${req.user.uid}/vault/v2/${fileId}.th.enc`;
      thumbnailPutUrl = await getSignedUrl(
        s3,
        new PutObjectCommand({
          Bucket: process.env.B2_BUCKET,
          Key: thumbnailKey,
          ContentType: "application/octet-stream",
        }),
        { expiresIn: UPLOAD_URL_TTL_SECONDS }
      );
    }

    return res.json({
      fileId,
      objectKey,
      putUrl,
      thumbnailKey,
      thumbnailPutUrl,
      expiresInSeconds: UPLOAD_URL_TTL_SECONDS,
    });
  } catch (err) {
    console.error("[presign] error", err);
    return res.status(500).json({ error: "Failed to generate upload URL" });
  }
});

// 3. Multipart upload initiation (large files > 16 MB) with 1000 GB quota check
app.post("/api/uploads/multipart/init", requireAllowedUser, async (req, res) => {
  try {
    const { fileName, mimeType, sizeBytes, includeThumbnail } = req.body || {};
    const parsedSize = Number(sizeBytes);
    if (!fileName || !Number.isFinite(parsedSize) || parsedSize <= 0 || parsedSize > ONE_TB_BYTES) {
      return res.status(400).json({ error: "Invalid multipart file size" });
    }

    const usedBytes = await getUserUsedBytes(req.user.uid);
    if (usedBytes + parsedSize > ONE_TB_BYTES) {
      return res.status(413).json({
        error: "Storage quota exceeded (1000 GB limit)",
        usedBytes,
        limitBytes: ONE_TB_BYTES,
      });
    }

    const fileId = crypto.randomUUID().replace(/-/g, "");
    const objectKey = `users/${req.user.uid}/vault/v2/${fileId}.enc`;
    const contentType = "application/octet-stream";

    const created = await s3.send(
      new CreateMultipartUploadCommand({
        Bucket: process.env.B2_BUCKET,
        Key: objectKey,
        ContentType: contentType,
      })
    );

    let thumbnailKey = null;
    let thumbnailPutUrl = null;
    if (includeThumbnail === true) {
      thumbnailKey = `users/${req.user.uid}/vault/v2/${fileId}.th.enc`;
      thumbnailPutUrl = await getSignedUrl(
        s3,
        new PutObjectCommand({
          Bucket: process.env.B2_BUCKET,
          Key: thumbnailKey,
          ContentType: "application/octet-stream",
        }),
        { expiresIn: UPLOAD_URL_TTL_SECONDS }
      );
    }

    const totalParts = Math.ceil(parsedSize / MULTIPART_CHUNK_BYTES);
    return res.json({
      fileId,
      objectKey,
      uploadId: created.UploadId,
      partSizeBytes: MULTIPART_CHUNK_BYTES,
      totalParts,
      thumbnailKey,
      thumbnailPutUrl,
    });
  } catch (err) {
    console.error("[multipart/init] error", err);
    return res.status(500).json({ error: "Failed to initiate multipart upload" });
  }
});

// 4. Sign an individual multipart chunk URL (supports pause/resume/retry)
app.post("/api/uploads/multipart/part-url", requireAllowedUser, async (req, res) => {
  try {
    const { objectKey, uploadId, partNumber } = req.body || {};
    const partNum = Number(partNumber);
    if (!assertOwnedKey(req.user.uid, objectKey) || !uploadId || !Number.isInteger(partNum) || partNum < 1 || partNum > 10000) {
      return res.status(400).json({ error: "Invalid multipart part request" });
    }

    const partUrl = await getSignedUrl(
      s3,
      new UploadPartCommand({
        Bucket: process.env.B2_BUCKET,
        Key: objectKey,
        UploadId: String(uploadId),
        PartNumber: partNum,
      }),
      { expiresIn: UPLOAD_URL_TTL_SECONDS }
    );

    return res.json({ partNumber: partNum, partUrl, expiresInSeconds: UPLOAD_URL_TTL_SECONDS });
  } catch (err) {
    console.error("[multipart/part-url] error", err);
    return res.status(500).json({ error: "Failed to sign multipart part URL" });
  }
});

// 5. Complete multipart upload
app.post("/api/uploads/multipart/complete", requireAllowedUser, async (req, res) => {
  try {
    const { objectKey, uploadId, parts } = req.body || {};
    if (!assertOwnedKey(req.user.uid, objectKey) || !uploadId || !Array.isArray(parts) || parts.length === 0) {
      return res.status(400).json({ error: "Invalid multipart completion payload" });
    }

    const sanitizedParts = parts
      .map((p) => ({ PartNumber: Number(p.partNumber), ETag: String(p.eTag) }))
      .sort((a, b) => a.PartNumber - b.PartNumber);

    await s3.send(
      new CompleteMultipartUploadCommand({
        Bucket: process.env.B2_BUCKET,
        Key: objectKey,
        UploadId: String(uploadId),
        MultipartUpload: { Parts: sanitizedParts },
      })
    );

    return res.json({ completed: true, objectKey });
  } catch (err) {
    console.error("[multipart/complete] error", err);
    return res.status(500).json({ error: "Failed to complete multipart upload" });
  }
});

// 6. Abort cancelled multipart upload
app.post("/api/uploads/multipart/abort", requireAllowedUser, async (req, res) => {
  try {
    const { objectKey, uploadId } = req.body || {};
    if (!assertOwnedKey(req.user.uid, objectKey) || !uploadId) {
      return res.status(400).json({ error: "Invalid abort payload" });
    }
    await s3.send(
      new AbortMultipartUploadCommand({
        Bucket: process.env.B2_BUCKET,
        Key: objectKey,
        UploadId: String(uploadId),
      })
    );
    return res.json({ aborted: true });
  } catch (err) {
    console.error("[multipart/abort] error", err);
    return res.status(500).json({ error: "Failed to abort multipart upload" });
  }
});

// 7. Direct short-lived presigned GET URL for download or preview
app.post("/api/files/download-url", requireAllowedUser, async (req, res) => {
  try {
    const { fileId, asAttachment, thumbnail } = req.body || {};
    if (typeof fileId !== "string" || !/^[a-zA-Z0-9_-]{1,128}$/.test(fileId)) {
      return res.status(400).json({ error: "Invalid fileId" });
    }

    const docSnap = await db.collection("users").doc(req.user.uid).collection("files").doc(fileId).get();
    if (!docSnap.exists) {
      return res.status(404).json({ error: "File not found" });
    }
    const data = docSnap.data();
    const targetKey = thumbnail && data.b2ThumbnailKey ? data.b2ThumbnailKey : data.b2ObjectKey;
    if (!targetKey || !assertOwnedKey(req.user.uid, targetKey)) {
      return res.status(404).json({ error: "No stored B2 object for this file" });
    }

    const safeName = sanitizeFileName(data.name || "download");
    const responseMime = targetKey.endsWith(".enc")
      ? "application/octet-stream"
      : thumbnail && data.b2ThumbnailKey
        ? "image/jpeg"
        : (data.mimeType || "application/octet-stream");
    const url = await getSignedUrl(
      s3,
      new GetObjectCommand({
        Bucket: process.env.B2_BUCKET,
        Key: targetKey,
        ResponseContentType: responseMime,
        ResponseContentDisposition: asAttachment ? `attachment; filename="${safeName}"` : "inline",
      }),
      { expiresIn: DOWNLOAD_URL_TTL_SECONDS }
    );

    return res.json({
      url,
      fileName: data.name,
      mimeType: responseMime,
      expiresInSeconds: DOWNLOAD_URL_TTL_SECONDS,
    });
  } catch (err) {
    console.error("[download-url] error", err);
    return res.status(500).json({ error: "Failed to generate download URL" });
  }
});

// 7b. Batch short-lived signed thumbnail URLs (saves data and reduces round trips)
app.post("/api/files/batch-thumbnails", requireAllowedUser, async (req, res) => {
  try {
    const { fileIds } = req.body || {};
    if (!Array.isArray(fileIds) || fileIds.length === 0 || fileIds.length > 50) {
      return res.status(400).json({ error: "Provide between 1 and 50 fileIds" });
    }

    const validIds = fileIds.filter(
      (id) => typeof id === "string" && /^[a-zA-Z0-9_-]{1,128}$/.test(id)
    );
    const urls = {};

    await Promise.all(
      validIds.map(async (fileId) => {
        const snap = await db.collection("users").doc(req.user.uid).collection("files").doc(fileId).get();
        if (!snap.exists) return;
        const data = snap.data();
        const key = data.b2ThumbnailKey || (data.fileType === "PHOTO" ? data.b2ObjectKey : null);
        if (!key || !assertOwnedKey(req.user.uid, key)) return;

        const signed = await getSignedUrl(
          s3,
          new GetObjectCommand({
            Bucket: process.env.B2_BUCKET,
            Key: key,
            ResponseContentDisposition: "inline",
          }),
          { expiresIn: DOWNLOAD_URL_TTL_SECONDS }
        );
        urls[fileId] = signed;
      })
    );

    return res.json({ urls, expiresInSeconds: DOWNLOAD_URL_TTL_SECONDS });
  } catch (err) {
    console.error("[batch-thumbnails] error", err);
    return res.status(500).json({ error: "Failed to sign thumbnail URLs" });
  }
});

// Helper: remove EVERY B2 object version + delete marker for a single key (or direct delete on R2)
async function purgeB2ObjectKey(key) {
  const isR2 = String(process.env.B2_ENDPOINT || "").includes(".r2.cloudflarestorage.com");
  if (isR2) {
    const res = await s3.send(
      new DeleteObjectsCommand({
        Bucket: process.env.B2_BUCKET,
        Delete: { Objects: [{ Key: key }], Quiet: true },
      })
    );
    if (res.Errors && res.Errors.length > 0) {
      throw new Error(`R2 delete error for ${key}: ${res.Errors[0].Message || res.Errors[0].Code}`);
    }
    return 1;
  }
  let deletedVersions = 0;
  let keyMarker;
  let versionIdMarker;
  let pageGuard = 0;
  do {
    pageGuard += 1;
    if (pageGuard > 200) {
      throw new Error(`Exceeded pagination guard while deleting versions for ${key}`);
    }
    const listed = await s3.send(
      new ListObjectVersionsCommand({
        Bucket: process.env.B2_BUCKET,
        Prefix: key,
        KeyMarker: keyMarker,
        VersionIdMarker: versionIdMarker,
      })
    );
    const toDelete = [];
    for (const v of listed.Versions || []) {
      if (v.Key === key) toDelete.push({ Key: v.Key, VersionId: v.VersionId });
    }
    for (const m of listed.DeleteMarkers || []) {
      if (m.Key === key) toDelete.push({ Key: m.Key, VersionId: m.VersionId });
    }
    if (toDelete.length > 0) {
      const res = await s3.send(
        new DeleteObjectsCommand({
          Bucket: process.env.B2_BUCKET,
          Delete: { Objects: toDelete, Quiet: true },
        })
      );
      if (res.Errors && res.Errors.length > 0) {
        throw new Error(`Cloud delete error for ${key}: ${res.Errors[0].Message || res.Errors[0].Code}`);
      }
      deletedVersions += toDelete.length;
    }
    keyMarker = listed.IsTruncated ? listed.NextKeyMarker : undefined;
    versionIdMarker = listed.IsTruncated ? listed.NextVersionIdMarker : undefined;
  } while (keyMarker);
  return deletedVersions;
}

function escapeHtml(input) {
  return String(input || "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function formatBytesHuman(bytes) {
  const n = Number(bytes) || 0;
  if (n >= 1e9) return `${(n / 1e9).toFixed(1)} GB`;
  if (n >= 1e6) return `${(n / 1e6).toFixed(1)} MB`;
  if (n >= 1e3) return `${Math.round(n / 1e3)} KB`;
  return `${n} B`;
}

// 8. Permanent delete: removes EVERY B2 object version + thumbnail versions
app.post("/api/files/permanent-delete", requireAllowedUser, async (req, res) => {
  try {
    const { objectKeys } = req.body || {};
    if (!Array.isArray(objectKeys) || objectKeys.length === 0 || objectKeys.length > 50) {
      return res.status(400).json({ error: "Invalid objectKeys list" });
    }

    let deletedVersions = 0;
    for (const key of objectKeys) {
      if (!assertOwnedKey(req.user.uid, key)) {
        return res.status(403).json({ error: "Unauthorized object key" });
      }
      deletedVersions += await purgeB2ObjectKey(key);
    }

    return res.json({ deletedVersions });
  } catch (err) {
    console.error("[permanent-delete] error", err);
    return res.status(500).json({ error: "Failed to purge B2 file versions" });
  }
});

// 9. Register or update a public share token in the server-only shareLinks index
app.post("/api/shares/register", requireAllowedUser, async (req, res) => {
  try {
    const { fileId, token, previousToken } = req.body || {};
    if (
      typeof fileId !== "string" || !/^[a-zA-Z0-9_-]{1,128}$/.test(fileId) ||
      typeof token !== "string" || !/^[a-zA-Z0-9_-]{8,64}$/.test(token)
    ) {
      return res.status(400).json({ error: "Invalid fileId or share token" });
    }

    const fileSnap = await db.collection("users").doc(req.user.uid).collection("files").doc(fileId).get();
    if (!fileSnap.exists) {
      return res.status(404).json({ error: "File not found" });
    }
    const fileData = fileSnap.data() || {};
    if (typeof fileData.b2ObjectKey === "string" && fileData.b2ObjectKey.endsWith(".enc")) {
      return res.status(403).json({ error: "Public share links are disabled for zero-knowledge encrypted (.enc) vault files" });
    }

    if (typeof previousToken === "string" && previousToken !== token && /^[a-zA-Z0-9_-]{8,64}$/.test(previousToken)) {
      const prevRef = db.collection("shareLinks").doc(previousToken);
      const prevSnap = await prevRef.get();
      if (prevSnap.exists && prevSnap.data()?.uid === req.user.uid) {
        await prevRef.delete();
      }
    }

    await db.collection("shareLinks").doc(token).set({
      uid: req.user.uid,
      fileId,
      updatedAt: FieldValue.serverTimestamp(),
    });

    return res.json({ registered: true, token });
  } catch (err) {
    console.error("[shares/register] error", err);
    return res.status(500).json({ error: "Failed to register share link" });
  }
});

// 10. Revoke a share token from the server-only shareLinks index
app.post("/api/shares/revoke", requireAllowedUser, async (req, res) => {
  try {
    const { token } = req.body || {};
    if (typeof token !== "string" || !/^[a-zA-Z0-9_-]{8,64}$/.test(token)) {
      return res.status(400).json({ error: "Invalid share token" });
    }
    const ref = db.collection("shareLinks").doc(token);
    const snap = await ref.get();
    if (snap.exists && snap.data()?.uid === req.user.uid) {
      await ref.delete();
    }
    return res.json({ revoked: true });
  } catch (err) {
    console.error("[shares/revoke] error", err);
    return res.status(500).json({ error: "Failed to revoke share link" });
  }
});

// 11. Public share link resolver: enforces enabled flag, not-trashed, and expiry, then issues short-lived B2 signed URL
app.get("/s/:token", async (req, res) => {
  try {
    const token = String(req.params.token || "");
    if (!/^[a-zA-Z0-9_-]{8,64}$/.test(token)) {
      return res.status(404).type("html").send("<h1>Link not found</h1>");
    }

    const linkSnap = await db.collection("shareLinks").doc(token).get();
    if (!linkSnap.exists) {
      return res.status(404).type("html").send("<h1>Share link not found or revoked</h1>");
    }

    const { uid, fileId } = linkSnap.data() || {};
    if (!uid || !fileId) {
      return res.status(404).type("html").send("<h1>Share link unavailable</h1>");
    }

    const fileRef = db.collection("users").doc(uid).collection("files").doc(fileId);
    const fileSnap = await fileRef.get();
    if (!fileSnap.exists) {
      return res.status(404).type("html").send("<h1>File no longer exists</h1>");
    }

    const data = fileSnap.data();
    const isExpired = typeof data.shareExpiresAtMs === "number" && Date.now() > data.shareExpiresAtMs;
    if (data.trashed === true || data.shareEnabled !== true || data.shareToken !== token || isExpired) {
      return res.status(410).type("html").send(
        `<!doctype html><html><body style="font-family:Inter,system-ui,sans-serif;background:#0B1020;color:#F8FAFC;display:grid;place-items:center;min-height:100vh;margin:0"><div style="max-width:420px;padding:32px;border-radius:16px;background:rgba(255,255,255,0.06);border:1px solid rgba(255,255,255,0.12);text-align:center"><h2 style="margin:0 0 8px">Share Link Unavailable</h2><p style="color:#94A3B8;margin:0">${isExpired ? "This link has expired." : "This link has been turned off by the owner."}</p></div></body></html>`
      );
    }

    if (!data.b2ObjectKey || !assertOwnedKey(uid, data.b2ObjectKey)) {
      return res.status(404).type("html").send("<h1>File payload not found</h1>");
    }
    if (data.b2ObjectKey.endsWith(".enc")) {
      return res.status(403).type("html").send("<h1>Public links are disabled for encrypted zero-knowledge vault files</h1>");
    }

    // Increment view counter safely via Admin SDK
    await fileRef.update({ shareViewsCount: FieldValue.increment(1) }).catch(() => {});

    const safeFileName = sanitizeFileName(data.name || "download");
    const wantDownload = req.query.download === "1";

    if (wantDownload) {
      const downloadUrl = await getSignedUrl(
        s3,
        new GetObjectCommand({
          Bucket: process.env.B2_BUCKET,
          Key: data.b2ObjectKey,
          ResponseContentType: data.mimeType || "application/octet-stream",
          ResponseContentDisposition: `attachment; filename="${safeFileName}"`,
        }),
        { expiresIn: DOWNLOAD_URL_TTL_SECONDS }
      );
      return res.redirect(302, downloadUrl);
    }

    const escapedName = escapeHtml(data.name || "Shared file");
    const escapedMime = escapeHtml(data.mimeType || "application/octet-stream");
    const sizeText = escapeHtml(formatBytesHuman(data.sizeBytes));
    const escapedToken = encodeURIComponent(token);

    return res.status(200).type("html").send(`<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>${escapedName} — SkyVault</title>
</head>
<body style="font-family:Inter,system-ui,-apple-system,sans-serif;background:radial-gradient(circle at top,#1E1B4B,#0B1020 65%);color:#F8FAFC;display:grid;place-items:center;min-height:100vh;margin:0;padding:24px;box-sizing:border-box;">
  <main style="width:100%;max-width:440px;padding:28px;border-radius:16px;background:rgba(19,27,50,0.82);border:1px solid rgba(255,255,255,0.14);box-shadow:0 20px 50px rgba(0,0,0,0.45);text-align:center;">
    <div style="font-size:13px;font-weight:700;letter-spacing:0.08em;color:#06B6D4;text-transform:uppercase;margin-bottom:10px;">SkyVault Shared File</div>
    <h1 style="font-size:20px;margin:0 0 8px;word-break:break-word;">${escapedName}</h1>
    <p style="font-size:13px;color:#94A3B8;margin:0 0 24px;">${sizeText} &bull; ${escapedMime}</p>
    <a href="/s/${escapedToken}?download=1" style="display:inline-block;width:100%;padding:14px 20px;border-radius:14px;background:linear-gradient(135deg,#4F46E5,#06B6D4);color:#FFFFFF;font-weight:600;text-decoration:none;box-sizing:border-box;">Download File</a>
    <p style="font-size:11px;color:#64748B;margin:16px 0 0;">Direct download served via short-lived cloud storage signed link.</p>
  </main>
</body>
</html>`);
  } catch (err) {
    console.error("[share/resolve] error", err);
    return res.status(500).type("html").send("<h1>Unable to open shared link</h1>");
  }
});

// 12. Purge trashed items older than 30 days (removes all B2 versions + Firestore docs)
async function purgeExpiredTrashForUser(uid) {
  const cutoffMs = Date.now() - TRASH_RETENTION_MS;
  const snap = await db
    .collection("users")
    .doc(uid)
    .collection("files")
    .where("trashed", "==", true)
    .get();

  let purgedFiles = 0;
  let purgedVersions = 0;

  for (const doc of snap.docs) {
    const data = doc.data();
    if (typeof data.trashedAtMs !== "number" || data.trashedAtMs > cutoffMs) continue;

    const keys = [data.b2ObjectKey, data.b2ThumbnailKey].filter(
      (k) => typeof k === "string" && assertOwnedKey(uid, k)
    );
    for (const key of keys) {
      purgedVersions += await purgeB2ObjectKey(key);
    }
    if (typeof data.shareToken === "string" && /^[a-zA-Z0-9_-]{8,64}$/.test(data.shareToken)) {
      await db.collection("shareLinks").doc(data.shareToken).delete().catch(() => {});
    }
    await doc.ref.delete();
    purgedFiles += 1;
  }

  return { purgedFiles, purgedVersions };
}

app.post("/api/trash/purge-expired", requireAllowedUser, async (req, res) => {
  try {
    const result = await purgeExpiredTrashForUser(req.user.uid);
    return res.json(result);
  } catch (err) {
    console.error("[trash/purge-expired] error", err);
    return res.status(500).json({ error: "Failed to purge expired trash items" });
  }
});

// Automatic daily 30-day Trash sweep across all users
async function runScheduledTrashSweep() {
  try {
    const usersSnap = await db.collection("users").get();
    for (const userDoc of usersSnap.docs) {
      const { purgedFiles } = await purgeExpiredTrashForUser(userDoc.id);
      if (purgedFiles > 0) {
        console.log(`[SkyVault Sweep] Purged ${purgedFiles} expired trash item(s) for ${userDoc.id}`);
      }
    }
  } catch (err) {
    console.warn("[SkyVault Sweep] Skipped scheduled trash sweep:", err.message);
  }
}

const port = Number(process.env.PORT || 8080);
app.listen(port, () => {
  console.log(`SkyVault B2 Signing Server listening on port ${port}`);
  // Run once 60s after boot, then every 24 hours
  setTimeout(runScheduledTrashSweep, 60_000).unref();
  setInterval(runScheduledTrashSweep, 24 * 60 * 60 * 1000).unref();
});

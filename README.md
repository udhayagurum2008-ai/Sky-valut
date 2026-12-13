# SkyVault — Private 1000 GB Cloud Storage

SkyVault is a private personal cloud storage app powered by **Kotlin & Jetpack Compose** (Android), **Firebase Auth (Google Sign-In)**, **Cloud Firestore** (file metadata, folders, favourites, share links, and 30-day Trash), and **Backblaze B2** (private S3-compatible bucket for direct presigned uploads and downloads).

---

## Architecture Overview

- **Android App (`/app`)**: Material 3 glass-card UI (dark & light themes, Reduce Motion support), Google Sign-In via Credential Manager, real-time Firestore vault sync, direct B2 single-part & resumable multipart uploads (pause/resume/retry), data-saving thumbnails, native photo/video/audio/PDF previews, share links with expiry, and 30-day Trash.
- **Companion Signing Server (`/server`)**: Lightweight Node.js / Express server that holds all secret Backblaze B2 keys, verifies every caller's Firebase Google ID token, checks `ALLOWED_EMAILS`, enforces the **1000 GB** quota before every upload, signs short-lived B2 URLs, resolves public `/s/:token` share links, purges all B2 object versions on permanent delete, and automatically empties Trash items older than 30 days.

> **Security note:** Your Backblaze B2 keys (`B2_KEY_ID`, `B2_APP_KEY`) and `ALLOWED_EMAILS` live **only** on the server (`/server/.env`) and are never compiled into the Android APK.

---

## Step 1: Set Up Your Private Backblaze B2 Bucket

1. Sign in to [Backblaze B2 Cloud Storage](https://www.backblaze.com/cloud-storage).
2. Click **Buckets → Create a Bucket**:
   - **Bucket Unique Name**: Choose a unique name (e.g., `skyvault-private-files`). This is your `B2_BUCKET`.
   - **Files in Bucket are**: Select **Private** (required — never make your vault public).
   - **Default Encryption**: Enable **SSE-B2** (recommended).
   - **Object Lock**: Leave **Disabled** (otherwise permanent delete cannot purge versions).
3. On your new bucket's card, note the **Endpoint** value (for example: `s3.us-west-004.backblazeb2.com`):
   - `B2_ENDPOINT` = `https://s3.us-west-004.backblazeb2.com`
   - `B2_REGION` = `us-west-004` (the middle segment of the endpoint)
4. Recommended: Open **Lifecycle Settings** on the bucket and keep default version history (SkyVault's permanent delete automatically removes every historical version and delete marker).

---

## Step 2: Create a Scoped Backblaze Application Key

1. In Backblaze B2, go to **Application Keys → Add a New Application Key**.
2. Fill in:
   - **Name of Key**: `skyvault-server-key`
   - **Allow access to Bucket(s)**: Select **only** your `skyvault-private-files` bucket.
   - **Type of Access**: **Read and Write**
   - **Allow List All Bucket Names**: Checked (optional)
3. Click **Create New Key** and copy the two values shown once:
   - `keyID` → save as `B2_KEY_ID`
   - `applicationKey` → save as `B2_APP_KEY`

---

## Step 3: Configure Backblaze B2 CORS Rules

Because SkyVault uploads and downloads **directly** between your device and Backblaze B2 using short-lived signed URLs (including multipart uploads that require reading the `ETag` response header), configure S3-compatible CORS rules on your bucket.

### Option A — Using the Backblaze B2 CLI (Recommended)

Install the B2 CLI (`pip install b2`), authorize with your account (`b2 account authorize`), and run:

```bash
b2 bucket update --cors-rules '[
  {
    "corsRuleName": "skyvaultDirectTransfers",
    "allowedOrigins": [
      "https://your-skyvault-domain.example.com",
      "http://localhost:3000"
    ],
    "allowedHeaders": [
      "authorization",
      "content-type",
      "x-amz-*"
    ],
    "allowedOperations": [
      "s3_put",
      "s3_get",
      "s3_head"
    ],
    "exposeHeaders": [
      "ETag",
      "Content-Length",
      "Content-Type"
    ],
    "maxAgeSeconds": 3600
  }
]' YOUR_BUCKET_NAME allPrivate
```

> **Why `exposeHeaders: ["ETag"]` matters:** Every 8 MB chunk of a multipart upload returns an `ETag` header from B2. Exposing `ETag` lets clients complete and resume multipart uploads reliably. Replace `https://your-skyvault-domain.example.com` with your real HTTPS domain(s); avoid `"*"` in production.

### Option B — Using the Backblaze Web Console

1. Open your bucket → **Bucket Settings → CORS Rules**.
2. Select **Share everything in this bucket with every origin** only for quick testing, **or** select **Custom** and paste the exact JSON array from Option A above.

---

## Step 4: Configure & Run the Companion Signing Server (`/server`)

1. Open a terminal in the `/server` directory and install dependencies:
   ```bash
   cd server
   npm install
   ```
2. Copy the example environment file and fill in your real secrets:
   ```bash
   cp .env.example .env
   ```
3. Edit `server/.env`:
   ```env
   PORT=8080

   # Backblaze B2 S3-Compatible Credentials (SERVER ONLY)
   B2_KEY_ID=your_b2_key_id
   B2_APP_KEY=your_b2_application_key
   B2_BUCKET=skyvault-private-files
   B2_ENDPOINT=https://s3.us-west-004.backblazeb2.com
   B2_REGION=us-west-004

   # Comma-separated allowlist of Google emails permitted to use SkyVault
   ALLOWED_EMAILS=you@gmail.com

   # Firestore Named Database ID (matches app/src/main/res/values/firebase_applet_config.xml)
   FIREBASE_DATABASE_ID=ai-studio-android-skyvault-b9f78e24-a07d-46b8-af0d-d7143f3dc8a8

   # Allowed HTTPS browser origins (comma-separated, no wildcard)
   CORS_ORIGINS=https://your-skyvault-domain.example.com
   ```
4. Provide Firebase Admin credentials so the server can verify Google ID tokens and read Firestore:
   - On **Google Cloud Run**: Attached automatically via the project's default service account (grant **Cloud Datastore User** / **Firebase Admin** permissions).
   - Locally: Download a Firebase service account JSON from **Firebase Console → Project Settings → Service Accounts** and set:
     ```bash
     export GOOGLE_APPLICATION_CREDENTIALS="/path/to/service-account.json"
     ```
5. Start the server:
   ```bash
   npm start
   ```
   Verify it is healthy at `GET http://localhost:8080/health` (`{"ok":true,"service":"skyvault-b2-server"}`).

> **Hosting tip:** Deploy `/server` to **Cloud Run**, **Render**, **Railway**, or **Fly.io** so it gets an automatic HTTPS URL (e.g. `https://skyvault-api.example.run.app`).

---

## Step 5: Connect the SkyVault Android App

1. Open **SkyVault** on your Android phone and sign in with an email listed in `ALLOWED_EMAILS`.
2. Go to **Settings → Backblaze B2 Signing Server**.
3. Enter your deployed server's HTTPS URL (e.g., `https://skyvault-api.example.run.app`) and tap **Connect & Verify**.
   - If testing against a local server on the Android Emulator, use `http://10.0.2.2:8080`.
4. Once connected:
   - Tap the center **+** button to upload single or multiple files (files over 16 MB automatically use resumable 8 MB multipart uploads with pause, resume, and retry).
   - Photos and videos automatically upload lightweight thumbnails to save mobile data.
   - Tap any file to preview images, videos, audio, PDFs, or text files directly via short-lived signed URLs, or download straight to `Downloads/SkyVault`.
   - Share links (`https://<your-server>/s/<token>`) support expiry (`24h`, `7d`, `30d`, `No expiry`), instant on/off switches, and revocation.
   - Items moved to **Trash** can be restored within **30 days**; expired Trash items and permanent deletes purge every file version from Backblaze B2.

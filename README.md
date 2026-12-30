# SkyVault v2 — Zero-Knowledge Multi-Cloud Vault

SkyVault is a **zero-knowledge, client-side encrypted** personal vault for Android (Kotlin + Jetpack Compose) with **smart on-device organization** and a **38 GB safe multi-cloud free pool** (Oracle Cloud + Backblaze B2 + Cloudflare R2) — no paid backend server required.

---

## Privacy & Security Guarantee (SKV2)

- **Mandatory Client-Side Encryption (`AES-256-GCM`)**: Every file, thumbnail, and directory index (`index_v2.enc`) is encrypted *on your phone* before leaving the device.
- **Chunked AEAD Framing**: 4 MB chunks with unique per-chunk IVs (`randomPrefix(8B) || chunkIndex(4B)`) and authenticated AAD binding chunk index, final flag, and chunk size — blocking reordering, tampering, and truncation.
- **Key Wrapping (`DEK`/`KEK`)**: A random 256-bit Data Encryption Key is wrapped twice using `PBKDF2WithHmacSHA256` (`210,000` iterations):
  1. Your **Vault Master Password**
  2. A one-time **24-character Recovery Key** (`XXXX-XXXX-XXXX-XXXX-XXXX-XXXX`)
- **Zero Outside Access**:
  - Cloud buckets store only opaque random keys (`vault/v2/<uuid>.enc`, `vault/v2/<uuid>.th.enc`) with `application/octet-stream` — **zero real filenames, extensions, or folders are visible to Oracle, Backblaze, or Cloudflare**.
  - Public unencrypted cloud share links are **strictly disabled**.
  - `FLAG_SECURE` blocks screenshots, screen recording, and Android Recents previews by default.
  - `android:allowBackup="false"` and strict `data_extraction_rules.xml` / `backup_rules.xml` block Android cloud backups of keys and blobs.
  - Hardware-backed **Biometric Unlock** (`BiometricPrompt` + `CryptoObject`), escalating monotonic brute-force lockout, and immediate RAM zeroing + decrypted cache wiping on lock.
  - **Honest Limits**: Losing *both* your Master Password and Recovery Key means files are permanently unrecoverable. Providers can still see approximate encrypted blob size, total bytes stored, upload timestamps, and IP address.

---

## Multi-Cloud Free Pool (38 GB Safe Cap / 40 GB Nominal)

| Provider | Free Tier | Safe App Cap | S3 Endpoint Format | Key Notes |
| --- | --- | --- | --- | --- |
| **Oracle Cloud Object Storage** | 20 GB Always Free | `19.0 GB` | `https://<ns>.compat.objectstorage.<region>.oci.customer-oci.com` (or `.oraclecloud.com`) | Requires card check at sign-up; keep active so idle ≥30d accounts aren't reclaimed; strict 20 GB limit post-trial. |
| **Backblaze B2** | 10 GB Free | `9.5 GB` | `https://s3.<region>.backblazeb2.com` | Use a non-master bucket-scoped Read/Write App Key. Free API calls & egress up to 3× stored data. |
| **Cloudflare R2** | 10 GB/mo Free | `9.5 GB` | `https://<account-id>.r2.cloudflarestorage.com` | Region `auto`, zero egress fees, 1M Class A & 10M Class B free ops/mo. Versioning skipped automatically. |

SkyVault works **immediately out of the box** in **On-Device Encrypted Vault** mode (no Firebase `google-services.json` or cloud keys needed to start!), and seamlessly migrates encrypted `.enc` blobs to your multi-cloud pool once you connect any combination of Oracle, B2, or R2.

---

## Smart Auto-Organizer (100% On-Device)

Runs locally **before encryption** (zero cloud scanning):
- Sorts into **IDs & Official Docs**, **Bills & Receipts**, **Screenshots & Scans**, **Work & Study**, **Photos / YYYY-MM**, **Videos / YYYY-MM**, **Audio & Voice Notes**, and **Archives & Apps**.
- **SHA-256 Duplicate Finder** computes hashes during encryption so exact copies are flagged to reclaim free pool space.
- **Large File Radar (>25 MB)** helps manage your 38 GB safe cap.

---

## Build & Verify

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

GitHub Actions (`.github/workflows/ci-and-apk.yml`) runs unit tests, lint, and publishes **one single downloadable `.apk`** release automatically whenever a `v*` tag is pushed.

Companion signing server (`/server/index.mjs`) is optional (the Android app connects directly via HTTPS AWS SigV4) and has been updated for `forcePathStyle: true`, `WHEN_REQUIRED` checksums (R2/B2/OCI compatible), opaque `.enc` keys, and R2-safe deletes.

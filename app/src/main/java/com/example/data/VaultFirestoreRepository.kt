package com.example.data

import android.content.Context
import androidx.annotation.Keep
import com.example.R
import com.example.model.ShareExpiryOption
import com.example.model.ShareLinkInfo
import com.example.model.StorageSummary
import com.example.model.VaultFileType
import com.example.model.VaultItem
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

@Keep
@IgnoreExtraProperties
data class VaultFileDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val fileType: String = "DOCUMENT",
    val parentFolderId: String? = null,
    val sizeBytes: Long = 0L,
    val mimeType: String = "application/octet-stream",
    val b2ObjectKey: String? = null,
    val b2ThumbnailKey: String? = null,
    val b2VersionsCount: Int = 1,
    val favourite: Boolean = false,
    val trashed: Boolean = false,
    val trashedAtMs: Long? = null,
    val durationLabel: String? = null,
    val pageCount: Int? = null,
    val shareToken: String? = null,
    val shareUrl: String? = null,
    val shareEnabled: Boolean = false,
    val shareExpiryOption: String? = null,
    val shareExpiresAtMs: Long? = null,
    val shareViewsCount: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toVaultItem(): VaultItem {
        val parsedType = VaultFileType.entries.firstOrNull { it.name == fileType } ?: VaultFileType.DOCUMENT
        val displayTs = updatedAt ?: createdAt
        val epochMs = displayTs?.toDate()?.time ?: System.currentTimeMillis()
        val modifiedText = formatModifiedLabel(epochMs)

        val daysLeft = if (trashed && trashedAtMs != null) {
            val elapsedMs = (System.currentTimeMillis() - trashedAtMs).coerceAtLeast(0L)
            val remainingMs = (30L * 86_400_000L - elapsedMs).coerceAtLeast(0L)
            ceil(remainingMs.toDouble() / 86_400_000.0).toInt().coerceIn(0, 30)
        } else 30

        val shareInfo = if (!shareToken.isNullOrBlank() && !shareUrl.isNullOrBlank()) {
            val opt = ShareExpiryOption.entries.firstOrNull { it.name == shareExpiryOption }
                ?: ShareExpiryOption.DAYS_7
            val expiryText = formatExpiryLabel(opt, shareExpiresAtMs)
            ShareLinkInfo(
                token = shareToken,
                url = shareUrl,
                isEnabled = shareEnabled,
                expiryLabel = expiryText,
                expiryOption = opt,
                viewsCount = shareViewsCount
            )
        } else null

        return VaultItem(
            id = id,
            name = name,
            type = parsedType,
            parentFolderId = parentFolderId,
            sizeBytes = sizeBytes,
            mimeType = mimeType,
            modifiedLabel = if (trashed) "In Trash • $daysLeft d left" else modifiedText,
            modifiedEpochMs = epochMs,
            isFavourite = favourite,
            isTrashed = trashed,
            trashedDaysLeft = daysLeft,
            durationLabel = durationLabel,
            pageCount = pageCount,
            shareLink = shareInfo,
            b2VersionsCount = b2VersionsCount,
            b2ObjectKey = b2ObjectKey,
            b2ThumbnailKey = b2ThumbnailKey
        )
    }

    companion object {
        private fun formatModifiedLabel(epochMs: Long): String {
            val diff = System.currentTimeMillis() - epochMs
            return when {
                diff < 60_000L -> "Just now"
                diff < 3_600_000L -> "${(diff / 60_000L).coerceAtLeast(1)} mins ago"
                diff < 86_400_000L -> "${(diff / 3_600_000L).coerceAtLeast(1)} hrs ago"
                else -> SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(epochMs))
            }
        }

        private fun formatExpiryLabel(option: ShareExpiryOption, expiresAtMs: Long?): String {
            if (option == ShareExpiryOption.NEVER || expiresAtMs == null) return "No expiry"
            val rem = expiresAtMs - System.currentTimeMillis()
            if (rem <= 0L) return "Expired"
            val hours = ceil(rem.toDouble() / 3_600_000.0).toInt()
            return if (hours <= 48) "Expires in ${hours}h" else "Expires in ${ceil(hours / 24.0).toInt()} days"
        }
    }
}

class VaultFirestoreRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "Signed-in user changed; refusing cross-user Firestore operation." }
        }
        return uid
    }

    private fun userFilesCol(userId: String) =
        db.collection("users").document(userId).collection("files")

    suspend fun ensureUserProfile(userId: String, email: String, displayName: String): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val safeEmail = email.trim().take(254).ifBlank { "$uid@skyvault.app" }
            val safeName = displayName.trim().take(120).ifBlank { "SkyVault User" }
            val docRef = db.collection("users").document(uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val createPayload = mapOf(
                    "userId" to uid,
                    "email" to safeEmail,
                    "displayName" to safeName,
                    "storageLimitBytes" to StorageSummary.ONE_TB_BYTES,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(createPayload).await()
            } else {
                docRef.update(
                    mapOf(
                        "email" to safeEmail,
                        "displayName" to safeName,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeVaultItems(userId: String): Flow<List<VaultItem>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/files"
        emitAll(
            userFilesCol(uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        VaultFileDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).map { it.toVaultItem() }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createFileRecord(
        userId: String,
        fileId: String? = null,
        name: String,
        fileType: VaultFileType,
        parentFolderId: String?,
        sizeBytes: Long,
        mimeType: String,
        b2ObjectKey: String? = null,
        b2ThumbnailKey: String? = null,
        durationLabel: String? = null,
        pageCount: Int? = null
    ): Result<String> {
        val cleanName = name.trim().take(255)
        if (cleanName.isEmpty()) return Result.failure(IllegalArgumentException("File name cannot be empty"))
        val safeSize = sizeBytes.coerceIn(0L, StorageSummary.ONE_TB_BYTES)
        val safeMime = mimeType.trim().take(128).ifBlank { "application/octet-stream" }

        var docPath = "users/$userId/files"
        return try {
            val uid = requireUserId(userId)
            val docRef = if (!fileId.isNullOrBlank() && fileId.matches(Regex("^[a-zA-Z0-9_\\-]{1,128}$"))) {
                userFilesCol(uid).document(fileId)
            } else {
                userFilesCol(uid).document()
            }
            docPath = docRef.path

            val rawMap = mutableMapOf<String, Any?>(
                "userId" to uid,
                "name" to cleanName,
                "fileType" to fileType.name,
                "parentFolderId" to parentFolderId?.takeIf { it.isNotBlank() },
                "sizeBytes" to safeSize,
                "mimeType" to safeMime,
                "b2ObjectKey" to b2ObjectKey?.take(512),
                "b2ThumbnailKey" to b2ThumbnailKey?.take(512),
                "b2VersionsCount" to 1,
                "favourite" to false,
                "trashed" to false,
                "durationLabel" to durationLabel?.take(32),
                "pageCount" to pageCount?.coerceIn(1, 10000),
                "shareEnabled" to false,
                "shareViewsCount" to 0,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            @Suppress("UNCHECKED_CAST")
            val payload = rawMap.filterValues { it != null } as Map<String, Any>
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun renameItem(userId: String, fileId: String, newName: String): Result<Unit> {
        val clean = newName.trim().take(255)
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Name cannot be blank"))
        val path = "users/$userId/files/$fileId"
        return try {
            val uid = requireUserId(userId)
            userFilesCol(uid).document(fileId).update(
                mapOf(
                    "name" to clean,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun moveItems(userId: String, itemIds: Set<String>, targetFolderId: String?): Result<Unit> {
        val path = "users/$userId/files"
        return try {
            val uid = requireUserId(userId)
            val validIds = itemIds.filter { it != targetFolderId && it.isNotBlank() }
            if (validIds.isEmpty()) return Result.success(Unit)
            val batch = db.batch()
            validIds.forEach { id ->
                val ref = userFilesCol(uid).document(id)
                batch.update(
                    ref,
                    mapOf(
                        "parentFolderId" to targetFolderId,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun setFavourite(userId: String, fileId: String, favourite: Boolean): Result<Unit> {
        val path = "users/$userId/files/$fileId"
        return try {
            val uid = requireUserId(userId)
            userFilesCol(uid).document(fileId).update(
                mapOf(
                    "favourite" to favourite,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun moveToTrash(userId: String, itemIds: Set<String>): Result<Unit> {
        val path = "users/$userId/files"
        return try {
            val uid = requireUserId(userId)
            if (itemIds.isEmpty()) return Result.success(Unit)
            val nowMs = System.currentTimeMillis()
            itemIds.distinct().chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { id ->
                    batch.update(
                        userFilesCol(uid).document(id),
                        mapOf(
                            "trashed" to true,
                            "trashedAtMs" to nowMs,
                            "shareEnabled" to false,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun restoreFromTrash(userId: String, fileId: String): Result<Unit> =
        restoreItemsFromTrash(userId, listOf(fileId), resetToRootId = null)

    suspend fun restoreItemsFromTrash(
        userId: String,
        fileIds: List<String>,
        resetToRootId: String? = null
    ): Result<Unit> {
        val path = "users/$userId/files"
        return try {
            val uid = requireUserId(userId)
            if (fileIds.isEmpty()) return Result.success(Unit)
            // Chunk batches at 400 docs to stay safely under Firestore's 500-op batch limit
            fileIds.distinct().chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { id ->
                    batch.update(
                        userFilesCol(uid).document(id),
                        mapOf(
                            "trashed" to false,
                            "trashedAtMs" to null,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.commit().await()
            }
            if (resetToRootId != null) {
                // Separate update matching the Rename/Move rule branch cleanly
                userFilesCol(uid).document(resetToRootId).update(
                    mapOf(
                        "parentFolderId" to null,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deletePermanently(userId: String, fileIds: List<String>): Result<Unit> {
        val path = "users/$userId/files"
        return try {
            val uid = requireUserId(userId)
            if (fileIds.isEmpty()) return Result.success(Unit)
            fileIds.distinct().chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { id ->
                    batch.delete(userFilesCol(uid).document(id))
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun updateShareLink(
        userId: String,
        fileId: String,
        token: String,
        url: String,
        expiryOption: ShareExpiryOption
    ): Result<Unit> {
        val path = "users/$userId/files/$fileId"
        val expiresAtMs = when (expiryOption) {
            ShareExpiryOption.HOURS_24 -> System.currentTimeMillis() + 86_400_000L
            ShareExpiryOption.DAYS_7 -> System.currentTimeMillis() + 7L * 86_400_000L
            ShareExpiryOption.DAYS_30 -> System.currentTimeMillis() + 30L * 86_400_000L
            ShareExpiryOption.NEVER -> null
        }
        return try {
            val uid = requireUserId(userId)
            userFilesCol(uid).document(fileId).update(
                mapOf(
                    "shareToken" to token.take(64),
                    "shareUrl" to url.take(512),
                    "shareEnabled" to true,
                    "shareExpiryOption" to expiryOption.name,
                    "shareExpiresAtMs" to expiresAtMs,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleShareEnabled(userId: String, fileId: String, enabled: Boolean): Result<Unit> {
        val path = "users/$userId/files/$fileId"
        return try {
            val uid = requireUserId(userId)
            userFilesCol(uid).document(fileId).update(
                mapOf(
                    "shareEnabled" to enabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun revokeShareLink(userId: String, fileId: String): Result<Unit> {
        val path = "users/$userId/files/$fileId"
        return try {
            val uid = requireUserId(userId)
            userFilesCol(uid).document(fileId).update(
                mapOf(
                    "shareToken" to null,
                    "shareUrl" to null,
                    "shareEnabled" to false,
                    "shareExpiryOption" to null,
                    "shareExpiresAtMs" to null,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }
}

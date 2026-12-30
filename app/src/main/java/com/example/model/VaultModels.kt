package com.example.model

import androidx.annotation.DrawableRes
import java.util.Locale

enum class VaultFileType(val label: String) {
    PHOTO("Photos"),
    VIDEO("Videos"),
    DOCUMENT("Documents"),
    AUDIO("Audio"),
    FOLDER("Folder"),
    ARCHIVE("Archives")
}

enum class ShareExpiryOption(val label: String) {
    HOURS_24("24 hours"),
    DAYS_7("7 days"),
    DAYS_30("30 days"),
    NEVER("No expiry")
}

data class ShareLinkInfo(
    val token: String,
    val url: String,
    val isEnabled: Boolean,
    val expiryLabel: String,
    val expiryOption: ShareExpiryOption,
    val viewsCount: Int = 0
)

data class VaultItem(
    val id: String,
    val name: String,
    val type: VaultFileType,
    val parentFolderId: String? = null,
    val sizeBytes: Long,
    val mimeType: String,
    val modifiedLabel: String,
    val modifiedEpochMs: Long,
    val isFavourite: Boolean = false,
    val isTrashed: Boolean = false,
    val trashedDaysLeft: Int = 30,
    val trashedAtMs: Long? = null,
    val thumbnailRes: Int? = null,
    val localUri: String? = null,
    val remoteThumbnailUrl: String? = null,
    val durationLabel: String? = null,
    val pageCount: Int? = null,
    val pdfSamplePages: List<String> = emptyList(),
    val shareLink: ShareLinkInfo? = null,
    val b2VersionsCount: Int = 1,
    val b2ObjectKey: String? = null,
    val b2ThumbnailKey: String? = null,
    val cloudProvider: com.example.data.CloudProvider = com.example.data.CloudProvider.LOCAL_VAULT,
    val smartCategory: String? = null,
    val contentSha256: String? = null,
    val encryptedSizeBytes: Long = sizeBytes,
    val isZeroKnowledgeEncrypted: Boolean = true
) {
    val isFolder: Boolean get() = type == VaultFileType.FOLDER
    val isPreviewable: Boolean get() = !isFolder
}

enum class UploadStatus {
    UPLOADING,
    PAUSED,
    FAILED,
    COMPLETED
}

data class UploadTransfer(
    val id: String,
    val fileName: String,
    val fileType: VaultFileType,
    val totalBytes: Long,
    val uploadedBytes: Long,
    val speedBytesPerSec: Long,
    val status: UploadStatus,
    val isMultipart: Boolean = false,
    val currentPart: Int = 1,
    val totalParts: Int = 1,
    val parentFolderId: String? = null,
    val localUri: String? = null,
    val mimeType: String = "application/octet-stream",
    val errorMessage: String? = null,
    val phaseLabel: String = "Encrypting (AES-256-GCM)",
    val targetProviderLabel: String = ""
) {
    val progress: Float
        get() = if (totalBytes <= 0L) 0f else (uploadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)

    val remainingSeconds: Long
        get() {
            if (status != UploadStatus.UPLOADING || speedBytesPerSec <= 0L) return 0L
            val remaining = (totalBytes - uploadedBytes).coerceAtLeast(0L)
            return (remaining / speedBytesPerSec).coerceAtLeast(1L)
        }
}

enum class SortOption(val label: String) {
    DATE_DESC("Newest first"),
    DATE_ASC("Oldest first"),
    NAME_ASC("Name (A–Z)"),
    NAME_DESC("Name (Z–A)"),
    SIZE_DESC("Largest first"),
    TYPE("File type")
}

enum class FileFilter(val label: String) {
    ALL("All"),
    RECENT("Recent"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    DOCUMENTS("Documents"),
    AUDIO("Audio"),
    FAVOURITES("Favourites")
}

enum class MainTab {
    HOME,
    FILES,
    SHARED,
    SETTINGS
}

sealed interface AppScreen {
    data object Splash : AppScreen
    data object Login : AppScreen
    data class Main(val tab: MainTab = MainTab.HOME) : AppScreen
    data object Trash : AppScreen
    data object CloudAccount : AppScreen
    data object SecurityCenter : AppScreen
    data object SmartInsights : AppScreen
    data class Preview(val fileIds: List<String>, val initialIndex: Int) : AppScreen
}

data class StorageSummary(
    val usedBytes: Long,
    val limitBytes: Long = SAFE_MULTI_CLOUD_POOL_BYTES,
    val photosBytes: Long,
    val videosBytes: Long,
    val documentsBytes: Long,
    val audioBytes: Long,
    val otherBytes: Long,
    val photosCount: Int,
    val videosCount: Int,
    val documentsCount: Int,
    val audioCount: Int,
    val encryptedCount: Int = 0
) {
    val usedFraction: Float
        get() = if (limitBytes <= 0L) 0f else (usedBytes.toDouble() / limitBytes.toDouble()).toFloat().coerceIn(0f, 1f)

    val remainingBytes: Long
        get() = (limitBytes - usedBytes).coerceAtLeast(0L)

    companion object {
        const val ONE_GB_BYTES: Long = 1_000_000_000L
        const val ONE_TB_BYTES: Long = 1_000L * ONE_GB_BYTES
        const val SAFE_MULTI_CLOUD_POOL_BYTES: Long = 38_000_000_000L // Oracle 19 + B2 9.5 + R2 9.5 GB
    }
}

data class UserProfile(
    val displayName: String,
    val email: String,
    val initials: String,
    val isAllowlisted: Boolean = true
)

object VaultFormatters {
    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1_000.0
        val mb = kb * 1_000.0
        val gb = mb * 1_000.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.1f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatGbNumber(bytes: Long): String {
        val gb = bytes.toDouble() / StorageSummary.ONE_GB_BYTES.toDouble()
        return String.format(Locale.US, "%.1f", gb)
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 MB/s"
        val mb = bytesPerSec.toDouble() / 1_000_000.0
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.1f MB/s", mb)
        } else {
            val kb = bytesPerSec.toDouble() / 1_000.0
            String.format(Locale.US, "%.0f KB/s", kb)
        }
    }

    fun formatEta(seconds: Long): String {
        if (seconds <= 0L) return "--:--"
        val mins = seconds / 60
        val secs = seconds % 60
        return if (mins > 0) {
            String.format(Locale.US, "%dm %02ds left", mins, secs)
        } else {
            String.format(Locale.US, "%ds left", secs)
        }
    }
}

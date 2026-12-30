package com.example.organizer

import com.example.model.VaultFileType
import com.example.model.VaultItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class SmartCategory(
    val displayName: String,
    val folderName: String,
    val shortBadge: String
) {
    IDS_DOCS("IDs & Official Docs", "IDs & Official Docs", "ID / Official"),
    BILLS_RECEIPTS("Bills & Receipts", "Bills & Receipts", "Receipt"),
    SCREENSHOTS_SCANS("Screenshots & Scans", "Screenshots & Scans", "Scan"),
    WORK_STUDY("Work & Study", "Work & Study", "Work"),
    PHOTOS("Photos", "Photos", "Photo"),
    VIDEOS("Videos", "Videos", "Video"),
    AUDIO_NOTES("Audio & Voice Notes", "Audio & Voice Notes", "Audio"),
    ARCHIVES_APPS("Archives & Installers", "Archives & Apps", "Archive"),
    OTHER("General Files", "General", "File")
}

data class DuplicateGroup(
    val sha256: String,
    val items: List<VaultItem>,
    val reclaimableBytes: Long
)

data class OrganizeSuggestion(
    val itemId: String,
    val itemName: String,
    val targetCategory: SmartCategory,
    val targetFolderPath: String
)

data class VaultInsightReport(
    val duplicates: List<DuplicateGroup>,
    val totalDuplicateBytes: Long,
    val largeFiles: List<VaultItem>,
    val categoryCounts: Map<SmartCategory, Int>,
    val categoryBytes: Map<SmartCategory, Long>
)

/**
 * 100% on-device Smart Auto-Organizer for SkyVault.
 * Classifies files locally BEFORE encryption so zero plaintext keywords or filenames
 * are ever sent to any cloud storage provider or third-party AI service.
 */
object SmartVaultOrganizer {

    const val LARGE_FILE_THRESHOLD_BYTES: Long = 25L * 1024L * 1024L // 25 MB

    private val idKeywords = listOf(
        "aadhaar", "aadhar", "uidai", "pan_card", "pancard", "pan", "passport", "visa",
        "license", "licence", "driving", "voter", "epic_card", "epic card", "epic_no", "birth_cert", "certificate",
        "marksheet", "degree", "diploma", "resume", "cv", "curriculum", "contract",
        "agreement", "deed", "kyc", "insurance", "policy"
    )

    private val billKeywords = listOf(
        "invoice", "receipt", "bill", "statement", "bank", "upi", "payment", "gst",
        "itr", "tax", "salary", "payslip", "pay_slip", "form16", "electricity",
        "recharge", "booking", "ticket", "order_", "rent"
    )

    private val scanKeywords = listOf(
        "screenshot", "screen_shot", "screen-", "scr_", "camscanner", "adobe scan",
        "adobescan", "docscan", "scan_", "scanned", "img_scan"
    )

    private val workStudyKeywords = listOf(
        "notes", "lecture", "assignment", "homework", "exam", "syllabus", "question",
        "slides", "presentation", "report", "project", "budget", "spreadsheet", "sheet",
        "minutes", "meeting", "proposal", "handbook", "manual", "ebook"
    )

    private val audioNoteKeywords = listOf(
        "voice", "recording", "call_rec", "callrec", "memo", "podcast", "audiobook", "lecture_audio"
    )

    private val archiveExts = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "apk", "aab", "iso", "dmg")
    private val workDocExts = setOf("doc", "docx", "xls", "xlsx", "csv", "ppt", "pptx", "odt", "ods", "odp", "md", "txt")
    private val photoExts = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "raw", "dng")
    private val videoExts = setOf("mp4", "mkv", "mov", "webm", "avi", "m4v", "3gp")
    private val audioExts = setOf("mp3", "wav", "m4a", "flac", "ogg", "aac", "opus", "amr")

    fun classify(fileName: String, mimeType: String, fileType: VaultFileType? = null): SmartCategory {
        val lower = fileName.lowercase(Locale.US)
        val ext = lower.substringAfterLast('.', "")
        val mime = mimeType.lowercase(Locale.US)

        if (fileType == VaultFileType.ARCHIVE || mime == "application/zip" || ext in archiveExts) {
            return SmartCategory.ARCHIVES_APPS
        }

        // Check high-value personal document categories first
        if (containsKeyword(lower, idKeywords)) {
            return SmartCategory.IDS_DOCS
        }
        if (containsKeyword(lower, billKeywords)) {
            return SmartCategory.BILLS_RECEIPTS
        }
        if (containsKeyword(lower, scanKeywords)) {
            return SmartCategory.SCREENSHOTS_SCANS
        }

        if (fileType == VaultFileType.VIDEO || mime.startsWith("video/") || ext in videoExts) {
            return SmartCategory.VIDEOS
        }
        if (fileType == VaultFileType.AUDIO || mime.startsWith("audio/") || ext in audioExts || containsKeyword(lower, audioNoteKeywords)) {
            return SmartCategory.AUDIO_NOTES
        }
        if (fileType == VaultFileType.PHOTO || mime.startsWith("image/") || ext in photoExts) {
            return SmartCategory.PHOTOS
        }
        if (containsKeyword(lower, workStudyKeywords) || ext in workDocExts || mime.contains("presentation") || mime.contains("spreadsheet") || mime.contains("wordprocessing")) {
            return SmartCategory.WORK_STUDY
        }
        if (fileType == VaultFileType.DOCUMENT || mime == "application/pdf" || ext == "pdf") {
            return SmartCategory.WORK_STUDY
        }
        return SmartCategory.OTHER
    }

    /**
     * Suggests a neat auto-folder path for an uploaded file (e.g. `Photos/2026-12` or `IDs & Official Docs`).
     */
    fun suggestFolderPath(
        fileName: String,
        mimeType: String,
        fileType: VaultFileType,
        modifiedEpochMs: Long
    ): String {
        val category = classify(fileName, mimeType, fileType)
        return when (category) {
            SmartCategory.PHOTOS -> {
                val monthFolder = formatYearMonth(modifiedEpochMs)
                "${category.folderName}/$monthFolder"
            }
            SmartCategory.VIDEOS -> {
                val monthFolder = formatYearMonth(modifiedEpochMs)
                "${category.folderName}/$monthFolder"
            }
            else -> category.folderName
        }
    }

    fun inferVaultFileType(fileName: String, mimeType: String): VaultFileType {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        val mime = mimeType.lowercase(Locale.US)
        return when {
            mime.startsWith("image/") || ext in photoExts -> VaultFileType.PHOTO
            mime.startsWith("video/") || ext in videoExts -> VaultFileType.VIDEO
            mime.startsWith("audio/") || ext in audioExts -> VaultFileType.AUDIO
            mime == "application/zip" || ext in archiveExts -> VaultFileType.ARCHIVE
            else -> VaultFileType.DOCUMENT
        }
    }

    fun analyzeVault(items: List<VaultItem>): VaultInsightReport {
        val activeFiles = items.filter { !it.isFolder && !it.isTrashed }

        val duplicates = activeFiles
            .filter { !it.contentSha256.isNullOrBlank() }
            .groupBy { it.contentSha256!! }
            .filterValues { it.size > 1 }
            .map { (hash, group) ->
                val sorted = group.sortedBy { it.modifiedEpochMs }
                val reclaimable = sorted.drop(1).sumOf { it.sizeBytes }
                DuplicateGroup(sha256 = hash, items = sorted, reclaimableBytes = reclaimable)
            }
            .sortedByDescending { it.reclaimableBytes }

        val largeFiles = activeFiles
            .filter { it.sizeBytes >= LARGE_FILE_THRESHOLD_BYTES }
            .sortedByDescending { it.sizeBytes }

        val counts = mutableMapOf<SmartCategory, Int>()
        val bytes = mutableMapOf<SmartCategory, Long>()
        for (item in activeFiles) {
            val cat = item.smartCategory?.let { name ->
                SmartCategory.entries.firstOrNull { it.name == name }
            } ?: classify(item.name, item.mimeType, item.type)
            counts[cat] = (counts[cat] ?: 0) + 1
            bytes[cat] = (bytes[cat] ?: 0L) + item.sizeBytes
        }

        return VaultInsightReport(
            duplicates = duplicates,
            totalDuplicateBytes = duplicates.sumOf { it.reclaimableBytes },
            largeFiles = largeFiles,
            categoryCounts = counts,
            categoryBytes = bytes
        )
    }

    fun buildOrganizeSuggestions(items: List<VaultItem>): List<OrganizeSuggestion> {
        return items
            .filter { !it.isFolder && !it.isTrashed && it.parentFolderId == null }
            .map { item ->
                val cat = classify(item.name, item.mimeType, item.type)
                OrganizeSuggestion(
                    itemId = item.id,
                    itemName = item.name,
                    targetCategory = cat,
                    targetFolderPath = suggestFolderPath(item.name, item.mimeType, item.type, item.modifiedEpochMs)
                )
            }
    }

    private fun containsKeyword(lowerName: String, keywords: List<String>): Boolean {
        val normalized = lowerName.replace('-', ' ').replace('_', ' ').replace('.', ' ')
        return keywords.any { kw ->
            val cleanKw = kw.replace('-', ' ').replace('_', ' ').trim()
            if (cleanKw.isEmpty()) return@any false
            val boundaryRegex = Regex("(?<![a-z0-9])${Regex.escape(cleanKw)}(?![a-z0-9])")
            boundaryRegex.containsMatchIn(normalized) || boundaryRegex.containsMatchIn(lowerName)
        }
    }

    private fun formatYearMonth(epochMs: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM", Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }
        return sdf.format(Date(if (epochMs > 0L) epochMs else System.currentTimeMillis()))
    }
}

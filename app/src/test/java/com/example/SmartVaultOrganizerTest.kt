package com.example.organizer

import com.example.model.VaultFileType
import com.example.model.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartVaultOrganizerTest {

    @Test
    fun `classifies personal documents receipts scans media and archives accurately`() {
        assertEquals(SmartCategory.IDS_DOCS, SmartVaultOrganizer.classify("Aadhaar_Card_Front.pdf", "application/pdf"))
        assertEquals(SmartCategory.IDS_DOCS, SmartVaultOrganizer.classify("passport_scan.jpg", "image/jpeg"))
        assertEquals(SmartCategory.BILLS_RECEIPTS, SmartVaultOrganizer.classify("Electricity_Bill_Dec.pdf", "application/pdf"))
        assertEquals(SmartCategory.BILLS_RECEIPTS, SmartVaultOrganizer.classify("UPI_receipt_2026.png", "image/png"))
        assertEquals(SmartCategory.SCREENSHOTS_SCANS, SmartVaultOrganizer.classify("Screenshot_20261230_1012.png", "image/png"))
        assertEquals(SmartCategory.WORK_STUDY, SmartVaultOrganizer.classify("CS101_Notes.pdf", "application/pdf"))
        assertEquals(SmartCategory.WORK_STUDY, SmartVaultOrganizer.classify("Budget.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        assertEquals(SmartCategory.PHOTOS, SmartVaultOrganizer.classify("IMG_20261230_120001.jpg", "image/jpeg"))
        assertEquals(SmartCategory.VIDEOS, SmartVaultOrganizer.classify("Trip_Clip.mp4", "video/mp4"))
        assertEquals(SmartCategory.AUDIO_NOTES, SmartVaultOrganizer.classify("voice_memo.m4a", "audio/mp4"))
        assertEquals(SmartCategory.ARCHIVES_APPS, SmartVaultOrganizer.classify("Backup.zip", "application/zip"))
        // Regression tests for substring false positives
        assertEquals(SmartCategory.WORK_STUDY, SmartVaultOrganizer.classify("japan trip.pdf", "application/pdf"))
        assertEquals(SmartCategory.WORK_STUDY, SmartVaultOrganizer.classify("syntax_notes.pdf", "application/pdf"))
        assertEquals(SmartCategory.WORK_STUDY, SmartVaultOrganizer.classify("parent_meeting.pdf", "application/pdf"))
        assertEquals(SmartCategory.WORK_STUDY, SmartVaultOrganizer.classify("advisor_guide.pdf", "application/pdf"))
        assertEquals(SmartCategory.VIDEOS, SmartVaultOrganizer.classify("epic_vacation.mp4", "video/mp4"))
        assertEquals(SmartCategory.IDS_DOCS, SmartVaultOrganizer.classify("pan_card.pdf", "application/pdf"))
        assertEquals(SmartCategory.BILLS_RECEIPTS, SmartVaultOrganizer.classify("tax_return.pdf", "application/pdf"))
        assertEquals(SmartCategory.BILLS_RECEIPTS, SmartVaultOrganizer.classify("rent_receipt.pdf", "application/pdf"))
    }

    @Test
    fun `detects exact duplicate hashes and computes reclaimable bytes`() {
        val items = listOf(
            sampleItem("1", "copy_a.jpg", 4_000_000L, sha = "abc123", mod = 100L),
            sampleItem("2", "copy_b.jpg", 4_000_000L, sha = "abc123", mod = 200L),
            sampleItem("3", "copy_c.jpg", 4_000_000L, sha = "abc123", mod = 300L),
            sampleItem("4", "unique.pdf", 2_000_000L, sha = "def456", mod = 400L)
        )
        val report = SmartVaultOrganizer.analyzeVault(items)
        assertEquals(1, report.duplicates.size)
        assertEquals(8_000_000L, report.totalDuplicateBytes)
        assertEquals("copy_a.jpg", report.duplicates.first().items.first().name)
    }

    @Test
    fun `builds neat organize suggestions for root files only`() {
        val items = listOf(
            sampleItem("1", "Passport.pdf", 500_000L, parent = null),
            sampleItem("2", "IMG_01.jpg", 2_000_000L, parent = null, type = VaultFileType.PHOTO, mime = "image/jpeg"),
            sampleItem("3", "AlreadySorted.pdf", 500_000L, parent = "dir_existing")
        )
        val suggestions = SmartVaultOrganizer.buildOrganizeSuggestions(items)
        assertEquals(2, suggestions.size)
        assertTrue(suggestions.any { it.itemId == "1" && it.targetFolderPath == "IDs & Official Docs" })
        assertTrue(suggestions.any { it.itemId == "2" && it.targetFolderPath.startsWith("Photos/") })
    }

    private fun sampleItem(
        id: String,
        name: String,
        size: Long,
        parent: String? = null,
        sha: String? = null,
        mod: Long = 1_767_000_000_000L,
        type: VaultFileType = VaultFileType.DOCUMENT,
        mime: String = "application/pdf"
    ) = VaultItem(
        id = id,
        name = name,
        type = type,
        parentFolderId = parent,
        sizeBytes = size,
        mimeType = mime,
        modifiedLabel = "Today",
        modifiedEpochMs = mod,
        contentSha256 = sha
    )
}

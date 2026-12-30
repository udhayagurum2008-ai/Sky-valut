package com.example.data

import com.example.crypto.VaultCryptoEngine
import com.example.model.VaultFileType
import com.example.model.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultIndexStoreTest {

    @Test
    fun `encrypt and decrypt index manifest preserves items and deletion tombstones`() {
        val dek = VaultCryptoEngine.generateRandomBytes(32)
        val now = System.currentTimeMillis()
        val items = listOf(
            sampleItem("a1", "passport.pdf", now),
            sampleItem("a2", "receipt.png", now - 5_000L)
        )
        val tombstones = mapOf("old_del" to now - 1_000L)

        val encrypted = VaultIndexStore.encryptIndexBlob(dek, items, tombstones, nowMs = now)
        val decoded = VaultIndexStore.decryptIndexManifest(dek, encrypted)

        assertEquals(2, decoded.items.size)
        assertEquals("passport.pdf", decoded.items[0].name)
        assertEquals(now - 1_000L, decoded.deletedIds["old_del"])
    }

    @Test
    fun `mergeIndexManifests prevents resurrecting deleted items from stale remote`() {
        val now = 1_767_000_000_000L
        val deletedItem = sampleItem("del_1", "secret.pdf", modified = now - 10_000L)
        val keptItem = sampleItem("keep_1", "notes.pdf", modified = now - 2_000L)

        val local = VaultIndexManifest(
            items = listOf(keptItem),
            deletedIds = mapOf("del_1" to now - 5_000L),
            updatedAtMs = now
        )
        val remote = VaultIndexManifest(
            items = listOf(deletedItem, keptItem),
            deletedIds = emptyMap(),
            updatedAtMs = now - 8_000L
        )

        val result = VaultIndexStore.mergeIndexManifests(local, remote, nowMs = now)
        assertEquals(1, result.merged.items.size)
        assertEquals("keep_1", result.merged.items.first().id)
        assertFalse(result.merged.items.any { it.id == "del_1" })
        assertTrue(result.merged.deletedIds.containsKey("del_1"))
    }

    @Test
    fun `mergeIndexManifests applies remote tombstone and keeps newer local edits`() {
        val now = 1_767_000_000_000L
        val localStale = sampleItem("r_del", "trash.pdf", modified = now - 20_000L)
        val localNewer = sampleItem("edit_1", "v2.pdf", modified = now - 1_000L)
        val remoteOlder = sampleItem("edit_1", "v1.pdf", modified = now - 15_000L)

        val local = VaultIndexManifest(items = listOf(localStale, localNewer), updatedAtMs = now)
        val remote = VaultIndexManifest(
            items = listOf(remoteOlder),
            deletedIds = mapOf("r_del" to now - 5_000L),
            updatedAtMs = now
        )

        val merged = VaultIndexStore.mergeIndexManifests(local, remote, nowMs = now).merged
        assertFalse(merged.items.any { it.id == "r_del" })
        assertEquals("v2.pdf", merged.items.single { it.id == "edit_1" }.name)
    }

    @Test
    fun `pruneTombstones expires entries older than 90 days`() {
        val now = 1_767_000_000_000L
        val expired = now - (VaultIndexStore.TOMBSTONE_RETENTION_MS + 1_000L)
        val recent = now - 5_000L
        val pruned = VaultIndexStore.pruneTombstones(
            mapOf("exp" to expired, "rec" to recent),
            nowMs = now
        )
        assertFalse(pruned.containsKey("exp"))
        assertTrue(pruned.containsKey("rec"))
    }

    private fun sampleItem(id: String, name: String, modified: Long) = VaultItem(
        id = id,
        name = name,
        type = VaultFileType.DOCUMENT,
        sizeBytes = 1024L,
        mimeType = "application/pdf",
        modifiedLabel = "Now",
        modifiedEpochMs = modified,
        cloudProvider = CloudProvider.LOCAL_VAULT
    )
}

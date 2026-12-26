package com.companion.cc.data.backup

import java.io.File
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupFileStoreTest {
    private val root = File(
        System.getProperty("java.io.tmpdir"),
        "sylora-backup-store-${UUID.randomUUID()}"
    )
    private val store = BackupFileStore(root)

    @After
    fun cleanup() {
        root.deleteRecursively()
    }

    @Test
    fun writeListReadDeleteRoundTrip() {
        val meta = meta("auto-1000.sylora", BackupPolicy.KIND_AUTO, createdAt = 1000)

        val stored = store.write(meta.name, "archive-content", meta)

        assertEquals("archive-content", store.readArchive(meta.name))
        assertEquals(meta.name, stored.name)
        assertEquals("archive-content".toByteArray().size.toLong(), stored.sizeBytes)
        assertEquals(listOf(meta.name), store.list().map { it.name })
        assertTrue(store.delete(meta.name))
        assertTrue(store.list().isEmpty())
        assertFalse(store.exists(meta.name))
    }

    @Test
    fun failedDeleteKeepsTheIndexForRecovery() {
        val name = "auto-10.sylora"
        val stored = store.write(name, "backup", meta(name, BackupPolicy.KIND_AUTO, 10))
        val archive = File(root, name)
        val moved = File(root, "pending")
        assertTrue(archive.renameTo(moved))
        assertFalse(store.delete(name))
        assertTrue(moved.renameTo(archive))
        assertEquals(listOf(stored), store.list())
    }

    @Test
    fun listIsNewestFirstAndIgnoresCorruptIndex() {
        store.write(meta("auto-1.sylora", BackupPolicy.KIND_AUTO, 1).name, "a", meta("auto-1.sylora", BackupPolicy.KIND_AUTO, 1))
        store.write(meta("auto-2.sylora", BackupPolicy.KIND_AUTO, 2).name, "b", meta("auto-2.sylora", BackupPolicy.KIND_AUTO, 2))
        store.write(meta("upgrade-3.sylora", BackupPolicy.KIND_UPGRADE, 3).name, "c", meta("upgrade-3.sylora", BackupPolicy.KIND_UPGRADE, 3))
        File(root, "broken-4.sylora").writeText("archive")
        File(root, "broken-4.sylora.json").writeText("{not-json")

        val listed = store.list()

        assertEquals(listOf("upgrade-3.sylora", "auto-2.sylora", "auto-1.sylora"), listed.map { it.name })
    }

    @Test
    fun pruneKeepsNewestEntriesOfAKind() {
        repeat(4) { index ->
            val createdAt = (index + 1) * 1000L
            val name = BackupPolicy.archiveName(BackupPolicy.KIND_AUTO, createdAt)
            store.write(name, "archive-$index", meta(name, BackupPolicy.KIND_AUTO, createdAt))
        }

        store.prune(BackupPolicy.KIND_AUTO, keep = 2, ownerId = "user-1")

        val remaining = store.listOfKind(BackupPolicy.KIND_AUTO)
        assertEquals(2, remaining.size)
        assertEquals(4000L, remaining.first().createdAt)
        assertEquals(3000L, remaining.last().createdAt)
    }

    @Test
    fun pruneNeverDeletesAnotherOwnersBackups() = runTest {
        repeat(3) { index ->
            val createdAt = (index + 1) * 1000L
            val name = BackupPolicy.archiveName(BackupPolicy.KIND_AUTO, createdAt)
            store.write(name, "own-$index", meta(name, BackupPolicy.KIND_AUTO, createdAt))
        }
        val foreignName = BackupPolicy.archiveName(BackupPolicy.KIND_UPGRADE, 5000L)
        store.write(
            foreignName,
            "foreign",
            meta(foreignName, BackupPolicy.KIND_UPGRADE, 5000L).copy(ownerId = "user-2")
        )

        store.prune(BackupPolicy.KIND_AUTO, keep = 1, ownerId = "user-1")

        assertEquals(
            listOf(3000L),
            store.listOfKind(BackupPolicy.KIND_AUTO)
                .filter { it.ownerId == "user-1" }
                .map { it.createdAt }
        )
        assertTrue(store.exists(foreignName))
    }

    @Test
    fun unsafeArchiveNamesAreRejected() {
        assertFalse(BackupPolicy.safeArchiveName("../escape.sylora"))
        assertFalse(BackupPolicy.safeArchiveName("no-suffix"))
        assertFalse(BackupPolicy.safeArchiveName("x.sylora.json"))
        assertFalse(BackupPolicy.safeArchiveName("bad name.sylora"))
        assertTrue(BackupPolicy.safeArchiveName("auto-1735000000000.sylora"))
    }

    @Test
    fun writingUnsafeNameThrowsAndNothingIsCreated() {
        try {
            store.write("../escape.sylora", "content", meta("escape.sylora", "auto", 1))
            throw AssertionError("expected BackupStorageException")
        } catch (expected: BackupStorageException) {
            assertTrue(root.listFiles()?.isEmpty() != false)
        }
    }

    @Test
    fun archiveOverwriteIsAtomicAndReplacesContent() {
        val name = "auto-10.sylora"
        store.write(name, "first", meta(name, BackupPolicy.KIND_AUTO, 10))
        store.write(name, "second", meta(name, BackupPolicy.KIND_AUTO, 10))

        assertEquals("second", store.readArchive(name))
        assertEquals(1, root.listFiles()?.count { it.name.endsWith(".sylora") })
    }

    @Test
    fun corruptedMetadataCannotLeakIntoListing() {
        val json = Json { ignoreUnknownKeys = true }
        val name = "auto-20.sylora"
        store.write(name, "content", meta(name, BackupPolicy.KIND_AUTO, 20))
        File(root, "$name.json").writeText(
            json.encodeToString(meta(name, BackupPolicy.KIND_AUTO, 20).copy(ownerId = ""))
        )

        // Metadata that no longer matches its archive is treated as corrupt.
        assertEquals(emptyList<BackupMeta>(), store.list())
    }

    private fun meta(name: String, kind: String, createdAt: Long): BackupMeta = BackupMeta(
        name = name,
        kind = kind,
        createdAt = createdAt,
        ownerId = "user-1",
        protection = BackupFormat.PROTECTION_DEVICE,
        messageCount = 3
    )
}
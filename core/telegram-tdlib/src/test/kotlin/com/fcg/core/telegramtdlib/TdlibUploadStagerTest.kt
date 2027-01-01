package com.fcg.core.telegramtdlib

import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.PreviewThumbnail
import com.fcg.core.model.Sha256
import com.fcg.core.telegramapi.ContentStreamProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class TdlibUploadStagerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val bytes = "original bytes \u0000\u0001 unchanged".toByteArray()
    private val sha = Sha256.hex(bytes)

    private fun provider(payload: ByteArray = bytes) = ContentStreamProvider {
        ByteArrayInputStream(payload)
    }

    private fun stager(): Pair<TdlibUploadStager, File> {
        val root = temporaryFolder.newFolder("staging")
        return TdlibUploadStager(root) to root
    }

    @Test
    fun `stages exact original bytes and verifies size and hash`() = runBlocking {
        val (stager, _) = stager()
        val progress = mutableListOf<Long>()
        val staged = stager.stage(
            displayName = "photo.jpg",
            declaredSizeBytes = bytes.size.toLong(),
            declaredSha256 = sha,
            content = provider(),
            onProgress = { progress += it },
        )
        try {
            assertTrue(staged.file.exists())
            assertArrayEquals(bytes, staged.file.readBytes())
            assertEquals(bytes.size.toLong(), staged.sizeBytes)
            assertEquals(sha, staged.sha256)
            assertTrue(progress.isNotEmpty())
            assertTrue(progress.zipWithNext().all { (a, b) -> b >= a })
            assertEquals(bytes.size.toLong(), progress.last())
        } finally {
            stager.cleanup(staged)
        }
        assertFalse(staged.file.exists())
        assertFalse(staged.file.parentFile!!.exists())
    }

    @Test
    fun `preview staging never overwrites an original with a colliding display name`() = runBlocking {
        val (stager, _) = stager()
        val originalBytes = "original file named like preview".toByteArray()
        val originalSha = com.fcg.core.model.Sha256.hex(originalBytes)
        val originalProvider = ContentStreamProvider { ByteArrayInputStream(originalBytes) }
        val staged = stager.stage(
            displayName = "fcg-preview.jpg",
            declaredSizeBytes = originalBytes.size.toLong(),
            declaredSha256 = originalSha,
            content = originalProvider,
            onProgress = {},
        )
        try {
            val previewBytes = "derived preview bytes".toByteArray()
            val previewFile = requireNotNull(
                stager.stageThumbnail(
                    staged,
                    PreviewThumbnail(previewBytes, PreviewThumbnail.MIME_JPEG, 80, 60),
                ),
            )
            assertTrue(previewFile != staged.file)
            assertEquals("fcg-preview.jpg", staged.file.name)
            assertArrayEquals(originalBytes, staged.file.readBytes())
            assertArrayEquals(previewBytes, previewFile.readBytes())
            assertArrayEquals(originalBytes, staged.file.readBytes())
        } finally {
            stager.cleanup(staged)
        }
        assertFalse(staged.file.parentFile!!.exists())
    }

    @Test
    fun `declared size mismatch fails without leaving staged data`() = runBlocking {
        val (stager, root) = stager()
        val failure = runCatching {
            stager.stage("photo.jpg", bytes.size + 1L, sha, provider(), {})
        }.exceptionOrNull()
        assertTrue(failure is TdlibStagingException)
        assertEquals(ErrorCategory.LOCAL_SOURCE_CHANGED, (failure as TdlibStagingException).category)
        assertEquals(0, root.listFiles()?.size ?: 0)
    }

    @Test
    fun `declared hash mismatch fails without leaving staged data`() = runBlocking {
        val (stager, root) = stager()
        val failure = runCatching {
            stager.stage("photo.jpg", bytes.size.toLong(), Sha256.hex("other".toByteArray()), provider(), {})
        }.exceptionOrNull()
        assertTrue(failure is TdlibStagingException)
        assertEquals(ErrorCategory.LOCAL_SOURCE_CHANGED, (failure as TdlibStagingException).category)
        assertEquals(0, root.listFiles()?.size ?: 0)
    }

    @Test
    fun `unsafe filenames are rejected before writing`() = runBlocking {
        val (stager, root) = stager()
        for (name in listOf("../escape.jpg", "a/b.jpg", "a\\b.jpg", "bad\u0000name", "trailing.")) {
            val failure = runCatching {
                stager.stage(name, bytes.size.toLong(), sha, provider(), {})
            }.exceptionOrNull()
            assertTrue("expected rejection for $name", failure is TdlibStagingException)
            assertEquals(
                ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                (failure as TdlibStagingException).category,
            )
        }
        assertEquals(0, root.listFiles()?.size ?: 0)
    }

    @Test
    fun `unreadable source fails safely`() = runBlocking {
        val (stager, root) = stager()
        val failure = runCatching {
            stager.stage(
                "photo.jpg",
                bytes.size.toLong(),
                sha,
                ContentStreamProvider { throw IOException("sensitive path") },
                {},
            )
        }.exceptionOrNull()
        assertTrue(failure is TdlibStagingException)
        val staging = failure as TdlibStagingException
        assertEquals(ErrorCategory.LOCAL_SOURCE_MISSING, staging.category)
        assertFalse(staging.message.orEmpty().contains("sensitive path"))
        assertEquals(0, root.listFiles()?.size ?: 0)
    }

    @Test
    fun `cancellation during staging propagates and cleans staged data`() = runBlocking {
        val (stager, root) = stager()
        val failure = runCatching {
            stager.stage(
                "photo.jpg",
                bytes.size.toLong(),
                sha,
                ContentStreamProvider { throw CancellationException("stop") },
                {},
            )
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(0, root.listFiles()?.size ?: 0)
    }

    @Test
    fun `orphaned uploads are cleaned but unrelated files are preserved`() {
        val root = temporaryFolder.newFolder("staging")
        val orphan = File(root, "upload-deadbeef").apply { mkdirs() }
        File(orphan, "photo.jpg").writeText("partial")
        val keep = File(root, "keep.txt").apply { writeText("keep") }
        TdlibUploadStager(root).cleanupOrphanedUploads()
        assertFalse(orphan.exists())
        assertTrue(keep.exists())
    }

    @Test
    fun `preview thumbnail is staged beside the original and cleaned with it`() = runBlocking {
        val (stager, _) = stager()
        val staged = stager.stage(
            displayName = "photo.jpg",
            declaredSizeBytes = bytes.size.toLong(),
            declaredSha256 = sha,
            content = provider(),
            onProgress = {},
        )
        try {
            val previewBytes = "small preview jpeg".toByteArray()
            val preview = PreviewThumbnail(previewBytes, PreviewThumbnail.MIME_JPEG, 80, 60)
            val previewFile = requireNotNull(stager.stageThumbnail(staged, preview))
            assertEquals(staged.file.parentFile, previewFile.parentFile)
            assertArrayEquals(previewBytes, previewFile.readBytes())
            assertArrayEquals(bytes, staged.file.readBytes())
            assertTrue(staged.file.exists())
        } finally {
            stager.cleanup(staged)
        }
        assertFalse(staged.file.parentFile!!.exists())
    }
}

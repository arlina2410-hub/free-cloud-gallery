package com.fcg.core.telegramtdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class TdlibDownloadPathsTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun roots(): Pair<TdlibApprovedFileRoots, File> {
        val base = temporaryFolder.newFolder("session")
        val files = File(base, "files").apply { mkdirs() }
        val database = File(base, "database").apply { mkdirs() }
        return TdlibApprovedFileRoots(files, database) to base
    }

    @Test
    fun `accepts canonical regular files under files and database directories`() {
        val base = temporaryFolder.newFolder("session")
        val files = File(base, "files").apply { mkdirs() }
        val database = File(base, "database").apply { mkdirs() }
        val roots = TdlibApprovedFileRoots(files, database)
        val filesCandidate = File(files, "documents/photo.jpg").apply {
            parentFile!!.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val databaseCandidate = File(database, "thumbnails/thumb.jpg").apply {
            parentFile!!.mkdirs()
            writeBytes(byteArrayOf(4, 5))
        }

        val first = roots.resolve(filesCandidate.absolutePath)
        assertTrue(first is TdlibResolvedPath.Approved)
        assertEquals(filesCandidate.canonicalFile, (first as TdlibResolvedPath.Approved).file)

        val second = roots.resolve(databaseCandidate.absolutePath)
        assertTrue(second is TdlibResolvedPath.Approved)
        assertEquals(databaseCandidate.canonicalFile, (second as TdlibResolvedPath.Approved).file)
    }

    @Test
    fun `rejects blank relative null-byte and traversal paths`() {
        val (roots, base) = roots()
        assertEquals(TdlibPathRejection.BLANK, rejected(roots.resolve(null)))
        assertEquals(TdlibPathRejection.BLANK, rejected(roots.resolve("")))
        assertEquals(TdlibPathRejection.BLANK, rejected(roots.resolve("   ")))
        assertEquals(TdlibPathRejection.NOT_ABSOLUTE, rejected(roots.resolve("files/photo.jpg")))
        val nulPath = File(base, "files").absolutePath + "\u0000/photo.jpg"
        assertEquals(
            TdlibPathRejection.TRAVERSAL,
            rejected(roots.resolve(nulPath)),
        )
        val files = File(base, "files")
        assertEquals(
            TdlibPathRejection.TRAVERSAL,
            rejected(roots.resolve(File(files, "../outside.jpg").path)),
        )
        assertEquals(
            TdlibPathRejection.OUTSIDE_APP_STORAGE,
            rejected(roots.resolve(File(base, "outside.jpg").absolutePath)),
        )
        // A normalized traversal that resolves inside the root is still rejected as traversal.
        File(files, "inside.jpg").writeBytes(byteArrayOf(1))
        assertEquals(
            TdlibPathRejection.TRAVERSAL,
            rejected(roots.resolve(File(files, "sub/../inside.jpg").path)),
        )
    }

    @Test
    fun `rejects paths outside approved roots even when the file exists`() {
        val (roots, base) = roots()
        val outside = File(base, "outside.jpg").apply { writeBytes(byteArrayOf(1)) }
        assertEquals(TdlibPathRejection.OUTSIDE_APP_STORAGE, rejected(roots.resolve(outside.absolutePath)))

        val sibling = File(base, "files-evil").apply { mkdirs() }
        val prefixTrick = File(sibling, "photo.jpg").apply { writeBytes(byteArrayOf(1)) }
        assertEquals(
            TdlibPathRejection.OUTSIDE_APP_STORAGE,
            rejected(roots.resolve(prefixTrick.absolutePath)),
        )

        val filesRoot = File(base, "files")
        assertEquals(TdlibPathRejection.OUTSIDE_APP_STORAGE, rejected(roots.resolve(filesRoot.absolutePath)))
    }

    @Test
    fun `rejects missing files and directories`() {
        val (roots, base) = roots()
        val files = File(base, "files")
        assertEquals(
            TdlibPathRejection.MISSING,
            rejected(roots.resolve(File(files, "missing.jpg").absolutePath)),
        )
        val directory = File(files, "folder").apply { mkdirs() }
        assertEquals(
            TdlibPathRejection.NOT_REGULAR_FILE,
            rejected(roots.resolve(directory.absolutePath)),
        )
    }

    @Test
    fun `rejects symlink files and symlinked directories inside approved roots`() {
        val (roots, base) = roots()
        val files = File(base, "files")
        val outside = File(base, "outside").apply { mkdirs() }
        val secret = File(outside, "secret.jpg").apply { writeBytes(byteArrayOf(9)) }
        val symlinkFile = File(files, "link.jpg")
        val symlinkDir = File(files, "linked-dir").apply { }
        try {
            Files.createSymbolicLink(symlinkFile.toPath(), secret.toPath())
            Files.createSymbolicLink(symlinkDir.toPath(), outside.toPath())
        } catch (_: UnsupportedOperationException) {
            return
        } catch (_: java.io.IOException) {
            return
        }

        assertEquals(
            TdlibPathRejection.SYMLINK,
            rejected(roots.resolve(symlinkFile.absolutePath)),
        )
        val throughDir = File(symlinkDir, "secret.jpg")
        assertEquals(TdlibPathRejection.SYMLINK, rejected(roots.resolve(throughDir.absolutePath)))
    }

    @Test
    fun `approved result always points at canonical regular file`() {
        val (roots, base) = roots()
        val candidate = File(File(File(base, "files"), "nested"), "pic.jpg").apply {
            parentFile!!.mkdirs()
            writeBytes(byteArrayOf(7, 8))
        }
        val result = roots.resolve(candidate.absolutePath)
        assertTrue(result is TdlibResolvedPath.Approved)
        val approved = (result as TdlibResolvedPath.Approved).file
        assertTrue(approved.isFile)
        assertFalse(Files.isSymbolicLink(approved.toPath()))
    }

    private fun rejected(result: TdlibResolvedPath): TdlibPathRejection =
        (result as? TdlibResolvedPath.Rejected)?.reason
            ?: throw AssertionError("Expected rejection but was $result")

    @Test
    fun `stale staging directory paths are never approved but are classified for redownload`() {
        val base = temporaryFolder.newFolder("session")
        val files = File(base, "files").apply { mkdirs() }
        val database = File(base, "database").apply { mkdirs() }
        val staging = File(base, "staging")
        val roots = TdlibApprovedFileRoots(files, database, staleDirectories = listOf(staging))
        val stale = File(File(staging, "upload-gone"), "photo.jpg")

        assertEquals(TdlibPathRejection.OUTSIDE_APP_STORAGE, rejected(roots.resolve(stale.absolutePath)))
        assertTrue(roots.isInsideStaleDirectory(stale.absolutePath))
        assertFalse(roots.isInsideStaleDirectory(staging.absolutePath))
        assertFalse(roots.isInsideStaleDirectory(File(staging, "../files/photo.jpg").path))
        assertFalse(roots.isInsideStaleDirectory(null))
        assertFalse(roots.isInsideStaleDirectory(""))
        assertFalse(roots.isInsideStaleDirectory("relative/photo.jpg"))

        val existing = File(staging, "present.jpg").apply {
            parentFile!!.mkdirs()
            writeBytes(byteArrayOf(1))
        }
        assertEquals(TdlibPathRejection.OUTSIDE_APP_STORAGE, rejected(roots.resolve(existing.absolutePath)))
        assertTrue(roots.isInsideStaleDirectory(existing.absolutePath))
    }
}

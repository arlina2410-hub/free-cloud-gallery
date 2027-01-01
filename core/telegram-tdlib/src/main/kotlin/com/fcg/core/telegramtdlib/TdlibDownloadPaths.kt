package com.fcg.core.telegramtdlib

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** Safe, non-sensitive reason tokens for rejected TDLib-returned local paths. */
internal enum class TdlibPathRejection {
    BLANK,
    NOT_ABSOLUTE,
    TRAVERSAL,
    OUTSIDE_APP_STORAGE,
    SYMLINK,
    MISSING,
    NOT_REGULAR_FILE,
}

internal sealed interface TdlibResolvedPath {
    data class Approved(val file: File) : TdlibResolvedPath
    data class Rejected(val reason: TdlibPathRejection) : TdlibResolvedPath
}

/**
 * Strict validation for local paths returned by TDLib for downloaded files.
 *
 * TDLib may keep a completed local location pointing at a staging path that FCG has already
 * deleted (uploads), or store a file in its database directory rather than the files directory
 * (for secure file types such as thumbnails). Only canonical regular files contained in FCG's
 * app-private TDLib files or database directories are accepted. Paths are never accepted from
 * remote input; only the path returned by TDLib's own file metadata is checked. Rejections never
 * include the rejected path in diagnostics.
 */
internal class TdlibApprovedFileRoots(
    filesDirectory: File,
    databaseDirectory: File,
    staleDirectories: List<File> = emptyList(),
) {
    private data class Root(val configured: Path, val canonical: Path)

    private val roots: List<Root> = listOf(filesDirectory, databaseDirectory).flatMap(::rootsFor)
    private val staleRoots: List<Path> = staleDirectories.flatMap { directory ->
        rootsFor(directory).map { it.canonical }
    }.distinct()

    private fun rootsFor(directory: File): List<Root> {
        val configured = directory.absoluteFile.toPath().normalize()
        val canonical = try {
            directory.canonicalFile.toPath()
        } catch (_: IOException) {
            configured
        }
        return if (canonical == configured) {
            listOf(Root(configured, canonical))
        } else {
            listOf(Root(configured, canonical), Root(canonical, canonical))
        }
    }

    /**
     * True when a TDLib-returned path lies inside a known stale/transient directory such as FCG's
     * upload staging root. Such paths are still never approved for reading; they only signal that
     * TDLib may have retained an upload path after FCG removed the staging file, so a fresh
     * download should be attempted.
     */
    fun isInsideStaleDirectory(rawPath: String?): Boolean {
        if (rawPath.isNullOrBlank() || rawPath.any { it == '\u0000' }) return false
        val rawFile = try {
            File(rawPath)
        } catch (_: Exception) {
            return false
        }
        if (!rawFile.isAbsolute) return false
        if (rawPath.split(File.separatorChar).any { it == ".." || it == "." }) return false
        val normalized = try {
            rawFile.toPath().normalize()
        } catch (_: Exception) {
            return false
        }
        val canonical = try {
            rawFile.canonicalFile.toPath()
        } catch (_: IOException) {
            normalized
        }
        return staleRoots.any { staleRoot ->
            normalized.startsWith(staleRoot) && normalized != staleRoot &&
                canonical.startsWith(staleRoot) && canonical != staleRoot
        }
    }

    fun resolve(rawPath: String?): TdlibResolvedPath {
        if (rawPath.isNullOrBlank()) return TdlibResolvedPath.Rejected(TdlibPathRejection.BLANK)
        if (rawPath.any { it == '\u0000' }) return TdlibResolvedPath.Rejected(TdlibPathRejection.TRAVERSAL)
        val rawFile = try {
            File(rawPath)
        } catch (_: Exception) {
            return TdlibResolvedPath.Rejected(TdlibPathRejection.TRAVERSAL)
        }
        if (!rawFile.isAbsolute) return TdlibResolvedPath.Rejected(TdlibPathRejection.NOT_ABSOLUTE)
        if (rawPath.split(File.separatorChar).any { it == ".." || it == "." }) {
            return TdlibResolvedPath.Rejected(TdlibPathRejection.TRAVERSAL)
        }
        val rawNormalized = try {
            rawFile.toPath().normalize()
        } catch (_: Exception) {
            return TdlibResolvedPath.Rejected(TdlibPathRejection.TRAVERSAL)
        }
        val canonicalCandidate = try {
            rawFile.canonicalFile.toPath()
        } catch (_: IOException) {
            return TdlibResolvedPath.Rejected(TdlibPathRejection.MISSING)
        }

        val root = roots.firstOrNull { candidateRoot ->
            rawNormalized != candidateRoot.configured &&
                rawNormalized.startsWith(candidateRoot.configured)
        } ?: run {
            val canonicalInsideApprovedRoot = roots.any { candidateRoot ->
                canonicalCandidate != candidateRoot.canonical &&
                    canonicalCandidate.startsWith(candidateRoot.canonical)
            }
            return TdlibResolvedPath.Rejected(
                if (canonicalInsideApprovedRoot) TdlibPathRejection.SYMLINK
                else TdlibPathRejection.OUTSIDE_APP_STORAGE,
            )
        }

        // Reject every symbolic link component below the approved root before trusting the
        // canonical containment check, so a link inside storage can never redirect reads.
        val relative = root.configured.relativize(rawNormalized)
        var current = root.configured.toFile()
        for (segment in relative) {
            current = File(current, segment.toString())
            if (Files.isSymbolicLink(current.toPath())) {
                return TdlibResolvedPath.Rejected(TdlibPathRejection.SYMLINK)
            }
        }
        if (canonicalCandidate == root.canonical || !canonicalCandidate.startsWith(root.canonical)) {
            return TdlibResolvedPath.Rejected(TdlibPathRejection.OUTSIDE_APP_STORAGE)
        }
        val candidatePath = current.toPath()
        if (!Files.exists(candidatePath, LinkOption.NOFOLLOW_LINKS)) {
            return TdlibResolvedPath.Rejected(TdlibPathRejection.MISSING)
        }
        if (Files.isSymbolicLink(candidatePath)) {
            return TdlibResolvedPath.Rejected(TdlibPathRejection.SYMLINK)
        }
        if (!Files.isRegularFile(candidatePath, LinkOption.NOFOLLOW_LINKS)) {
            return TdlibResolvedPath.Rejected(TdlibPathRejection.NOT_REGULAR_FILE)
        }
        return TdlibResolvedPath.Approved(candidatePath.toFile())
    }
}

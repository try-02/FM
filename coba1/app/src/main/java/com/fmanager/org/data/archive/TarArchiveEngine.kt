package com.fmanager.org.data.archive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.MemoryLimitException
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Locale

/**
 * Engine untuk arsip TAR (.tar, .tar.gz/.tgz, .tar.bz2/.tbz2, .tar.xz/.txz)
 * serta stream kompresi file tunggal (.gz, .bz2, .xz).
 * - Seluruh proses berjalan satu lintasan streaming tanpa membuka ulang file.
 * - XZ memakai batas memori ArchiveGuard.recommendedMemoryLimitKiB().
 * - Menolak symlink dan hardlink TAR demi keamanan path tujuan.
 */
class TarArchiveEngine(
    override val format: ArchiveFormat,
    private val maxEntries: Int = ArchiveGuard.DEFAULT_MAX_ENTRIES,
    private val maxTotalBytes: Long = ArchiveGuard.DEFAULT_MAX_TOTAL_BYTES,
    private val maxMemoryLimitKiBOverride: Int? = null,
) : ArchiveEngine {

    private val isSingleStreamFormat: Boolean
        get() = format == ArchiveFormat.GZ || format == ArchiveFormat.BZ2 || format == ArchiveFormat.XZ

    override suspend fun list(
        archiveFile: File,
        password: CharArray?,
        onProgress: (doneEntries: Int) -> Unit,
    ): List<ArchiveEntry> = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()

        try {
            if (isSingleStreamFormat) {
                openCompressedInputStream(archiveFile).use {
                    // Cukup validasi header stream & batas memori XZ di awal.
                }
                val entryName = singleOutputName(archiveFile.name)
                onProgress(1)
                return@withContext listOf(
                    ArchiveEntry(
                        rawPath = entryName,
                        normalizedPath = entryName,
                        name = entryName,
                        isDir = false,
                        size = 0L,
                        compressedSize = archiveFile.length().coerceAtLeast(0L),
                        modifiedMillis = archiveFile.lastModified().coerceAtLeast(0L),
                        isEncrypted = false,
                        isSymlink = false,
                    ),
                )
            }

            openTarStream(archiveFile).use { tarIn ->
                val result = ArrayList<ArchiveEntry>()
                var count = 0
                var declaredTotal = 0L
                while (true) {
                    ctx.ensureActive()
                    val entry: TarArchiveEntry = tarIn.nextEntry ?: break
                    val raw = entry.name ?: continue
                    val norm = ArchiveGuard.normalizeEntryPath(raw)
                    if (norm.isEmpty()) continue
                    count++
                    if (count > maxEntries) {
                        throw ArchiveLimitExceededException("Archive contains over $maxEntries entries")
                    }
                    val entrySize = entry.size.coerceAtLeast(0L)
                    if (!entry.isDirectory) {
                        declaredTotal += entrySize
                        if (declaredTotal > maxTotalBytes) {
                            throw ArchiveLimitExceededException("Archive exceeds max total size ($maxTotalBytes)")
                        }
                    }
                    result.add(
                        ArchiveEntry(
                            rawPath = raw,
                            normalizedPath = norm,
                            name = norm.substringAfterLast('/'),
                            isDir = entry.isDirectory,
                            size = entrySize,
                            compressedSize = 0L,
                            modifiedMillis = entry.modTime.time.coerceAtLeast(0L),
                            isEncrypted = false,
                            isSymlink = entry.isSymbolicLink || entry.isLink,
                        ),
                    )
                    if (count % 32 == 0) {
                        onProgress(count)
                    }
                }
                onProgress(count)
                result
            }
        } catch (e: ArchiveException) {
            throw e
        } catch (e: MemoryLimitException) {
            throw ArchiveOutOfMemoryException(cause = e)
        } catch (e: OutOfMemoryError) {
            throw ArchiveOutOfMemoryException(cause = e)
        } catch (e: IOException) {
            throw ArchiveCorruptException(e.message ?: "Failed to read archive", e)
        }
    }

    override suspend fun extract(
        archiveFile: File,
        destDir: File,
        selectedPaths: Set<String>?,
        password: CharArray?,
        onProgress: (ArchiveProgress) -> Unit,
        onConflict: suspend (ArchiveConflict) -> ArchiveConflictResolution,
    ): ArchiveExtractResult = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()

        val destRoot = destDir.toPath().toAbsolutePath().normalize()
        if (Files.isSymbolicLink(destRoot)) {
            throw ArchiveSecurityException("Destination directory is a symbolic link: $destRoot")
        }
        if (!Files.isDirectory(destRoot, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(destRoot)
        }

        val diskIndex = CaseInsensitiveDiskIndex()
        val buf = ByteArray(ArchiveGuard.IO_BUFFER_SIZE)

        try {
            if (isSingleStreamFormat) {
                return@withContext extractSingleCompressed(
                    archiveFile = archiveFile,
                    destDir = destDir,
                    destRoot = destRoot,
                    selectedPaths = selectedPaths,
                    diskIndex = diskIndex,
                    buf = buf,
                    onProgress = onProgress,
                    onConflict = onConflict,
                )
            }

            var stickyAction: ConflictAction? = null
            var extractedFiles = 0
            var skipped = 0
            var inspectedCount = 0
            var writtenTotalBytes = 0L
            var lastSpaceCheckBytes = 0L

            openTarStream(archiveFile).use { tarIn ->
                while (true) {
                    ctx.ensureActive()
                    val entry: TarArchiveEntry = tarIn.nextEntry ?: break
                    val raw = entry.name ?: continue
                    val norm = ArchiveGuard.normalizeEntryPath(raw)
                    if (norm.isEmpty()) continue
                    if (selectedPaths != null && !ArchiveGuard.matchesSelection(norm, selectedPaths)) {
                        continue
                    }

                    inspectedCount++
                    val declaredEntrySize = if (entry.isDirectory) 0L else entry.size.coerceAtLeast(0L)
                    ArchiveGuard.checkInitialLimitsAndSpace(
                        destDir = destDir,
                        entryCount = inspectedCount,
                        declaredTotalBytes = declaredEntrySize,
                        maxEntries = maxEntries,
                        maxTotalBytes = maxTotalBytes,
                    )

                    val isUnsafeLink = entry.isSymbolicLink || entry.isLink
                    val plannedTarget = ArchiveGuard.resolveSafeTarget(destRoot, raw, isUnsafeLink)

                    if (entry.isDirectory) {
                        ArchiveGuard.ensureSafeParentDirs(destRoot, plannedTarget, isDirectoryTarget = true, diskIndex)
                        onProgress(
                            ArchiveProgress(
                                entryName = norm,
                                doneEntries = inspectedCount,
                                totalEntries = 0,
                                doneBytes = writtenTotalBytes,
                                totalBytes = 0L,
                            ),
                        )
                        continue
                    }

                    ArchiveGuard.ensureSafeParentDirs(destRoot, plannedTarget, isDirectoryTarget = false, diskIndex)
                    val parent = plannedTarget.parent ?: destRoot
                    val targetName = plannedTarget.fileName.toString()

                    val conflictExisting = diskIndex.findIgnoreCase(parent, targetName)
                    val finalTarget: Path = if (conflictExisting != null) {
                        val isDirConflict = Files.isDirectory(conflictExisting, LinkOption.NOFOLLOW_LINKS)
                        val chosen = stickyAction ?: run {
                            val res = onConflict(
                                ArchiveConflict(
                                    incomingPath = norm,
                                    existingName = conflictExisting.fileName.toString(),
                                    isDirectoryConflict = isDirConflict,
                                ),
                            )
                            if (res.applyToAll) stickyAction = res.action
                            res.action
                        }
                        when (chosen) {
                            ConflictAction.SKIP -> {
                                skipped++
                                continue
                            }
                            ConflictAction.RENAME -> diskIndex.uniqueTargetIgnoreCase(parent, targetName)
                            ConflictAction.OVERWRITE -> {
                                if (isDirConflict) {
                                    skipped++
                                    continue
                                }
                                Files.deleteIfExists(conflictExisting)
                                diskIndex.remove(conflictExisting)
                                plannedTarget
                            }
                        }
                    } else {
                        plannedTarget
                    }

                    var created = false
                    try {
                        Files.newOutputStream(
                            finalTarget,
                            StandardOpenOption.CREATE_NEW,
                            StandardOpenOption.WRITE,
                        ).use { out ->
                            created = true
                            while (true) {
                                ctx.ensureActive()
                                val n = tarIn.read(buf)
                                if (n < 0) break
                                if (n > 0) {
                                    writtenTotalBytes += n
                                    if (writtenTotalBytes > maxTotalBytes) {
                                        throw ArchiveLimitExceededException(
                                            "Decompressed bytes exceed safe limit ($maxTotalBytes)",
                                        )
                                    }
                                    out.write(buf, 0, n)
                                    if (writtenTotalBytes - lastSpaceCheckBytes >= ArchiveGuard.SPACE_CHECK_INTERVAL_BYTES) {
                                        lastSpaceCheckBytes = writtenTotalBytes
                                        ArchiveGuard.checkRemainingSpace(destDir)
                                    }
                                    onProgress(
                                        ArchiveProgress(
                                            entryName = norm,
                                            doneEntries = inspectedCount,
                                            totalEntries = 0,
                                            doneBytes = writtenTotalBytes,
                                            totalBytes = 0L,
                                        ),
                                    )
                                }
                            }
                        }
                        diskIndex.recordCreated(finalTarget)
                        extractedFiles++
                        onProgress(
                            ArchiveProgress(
                                entryName = norm,
                                doneEntries = inspectedCount,
                                totalEntries = 0,
                                doneBytes = writtenTotalBytes,
                                totalBytes = 0L,
                            ),
                        )
                    } catch (t: Throwable) {
                        if (created) {
                            try {
                                Files.deleteIfExists(finalTarget)
                            } catch (cleanup: IOException) {
                                t.addSuppressed(cleanup)
                            }
                        }
                        throw t
                    }
                }
            }

            ArchiveExtractResult(
                extractedFiles = extractedFiles,
                skippedCount = skipped,
                destinationDir = destDir,
            )
        } catch (e: ArchiveException) {
            throw e
        } catch (e: MemoryLimitException) {
            throw ArchiveOutOfMemoryException(cause = e)
        } catch (e: OutOfMemoryError) {
            throw ArchiveOutOfMemoryException(cause = e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw ArchiveCorruptException(e.message ?: "TAR extraction failed", e)
        }
    }

    private suspend fun extractSingleCompressed(
        archiveFile: File,
        destDir: File,
        destRoot: Path,
        selectedPaths: Set<String>?,
        diskIndex: CaseInsensitiveDiskIndex,
        buf: ByteArray,
        onProgress: (ArchiveProgress) -> Unit,
        onConflict: suspend (ArchiveConflict) -> ArchiveConflictResolution,
    ): ArchiveExtractResult {
        val ctx = currentCoroutineContext()
        val outName = singleOutputName(archiveFile.name)
        if (selectedPaths != null && !ArchiveGuard.matchesSelection(outName, selectedPaths)) {
            return ArchiveExtractResult(extractedFiles = 0, skippedCount = 0, destinationDir = destDir)
        }

        val plannedTarget = ArchiveGuard.resolveSafeTarget(destRoot, outName, isSymlink = false)
        ArchiveGuard.ensureSafeParentDirs(destRoot, plannedTarget, isDirectoryTarget = false, diskIndex)
        val parent = plannedTarget.parent ?: destRoot
        val targetName = plannedTarget.fileName.toString()

        val conflictExisting = diskIndex.findIgnoreCase(parent, targetName)
        val finalTarget = if (conflictExisting != null) {
            val isDirConflict = Files.isDirectory(conflictExisting, LinkOption.NOFOLLOW_LINKS)
            val res = onConflict(
                ArchiveConflict(
                    incomingPath = outName,
                    existingName = conflictExisting.fileName.toString(),
                    isDirectoryConflict = isDirConflict,
                ),
            )
            when (res.action) {
                ConflictAction.SKIP -> {
                    return ArchiveExtractResult(extractedFiles = 0, skippedCount = 1, destinationDir = destDir)
                }
                ConflictAction.RENAME -> diskIndex.uniqueTargetIgnoreCase(parent, targetName)
                ConflictAction.OVERWRITE -> {
                    if (isDirConflict) {
                        return ArchiveExtractResult(extractedFiles = 0, skippedCount = 1, destinationDir = destDir)
                    }
                    Files.deleteIfExists(conflictExisting)
                    diskIndex.remove(conflictExisting)
                    plannedTarget
                }
            }
        } else {
            plannedTarget
        }

        ArchiveGuard.checkRemainingSpace(destDir)
        var writtenBytes = 0L
        var lastSpaceCheckBytes = 0L
        var created = false

        try {
            openCompressedInputStream(archiveFile).use { compIn ->
                Files.newOutputStream(
                    finalTarget,
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE,
                ).use { out ->
                    created = true
                    while (true) {
                        ctx.ensureActive()
                        val n = compIn.read(buf)
                        if (n < 0) break
                        if (n > 0) {
                            writtenBytes += n
                            if (writtenBytes > maxTotalBytes) {
                                throw ArchiveLimitExceededException(
                                    "Decompressed bytes exceed safe limit ($maxTotalBytes)",
                                )
                            }
                            out.write(buf, 0, n)
                            if (writtenBytes - lastSpaceCheckBytes >= ArchiveGuard.SPACE_CHECK_INTERVAL_BYTES) {
                                lastSpaceCheckBytes = writtenBytes
                                ArchiveGuard.checkRemainingSpace(destDir)
                            }
                            onProgress(
                                ArchiveProgress(
                                    entryName = outName,
                                    doneEntries = 1,
                                    totalEntries = 1,
                                    doneBytes = writtenBytes,
                                    totalBytes = 0L,
                                ),
                            )
                        }
                    }
                }
            }
            diskIndex.recordCreated(finalTarget)
            return ArchiveExtractResult(extractedFiles = 1, skippedCount = 0, destinationDir = destDir)
        } catch (t: Throwable) {
            if (created) {
                try {
                    Files.deleteIfExists(finalTarget)
                } catch (cleanup: IOException) {
                    t.addSuppressed(cleanup)
                }
            }
            throw t
        }
    }

    private fun openTarStream(file: File): TarArchiveInputStream {
        val rawIn = BufferedInputStream(Files.newInputStream(file.toPath()), ArchiveGuard.IO_BUFFER_SIZE)
        val unwrapped: InputStream = try {
            when (format) {
                ArchiveFormat.TAR -> rawIn
                ArchiveFormat.TAR_GZ -> GzipCompressorInputStream.builder()
                    .setInputStream(rawIn)
                    .setDecompressConcatenated(true)
                    .get()
                ArchiveFormat.TAR_BZ2 -> BZip2CompressorInputStream(rawIn, true)
                ArchiveFormat.TAR_XZ -> XZCompressorInputStream.builder()
                    .setInputStream(rawIn)
                    .setDecompressConcatenated(true)
                    .setMemoryLimitKiB(maxMemoryLimitKiBOverride ?: ArchiveGuard.recommendedMemoryLimitKiB())
                    .get()
                else -> throw ArchiveUnsupportedFormatException(format)
            }
        } catch (t: Throwable) {
            try {
                rawIn.close()
            } catch (cleanup: IOException) {
                t.addSuppressed(cleanup)
            }
            throw t
        }
        return TarArchiveInputStream(unwrapped)
    }

    private fun openCompressedInputStream(file: File): InputStream {
        val rawIn = BufferedInputStream(Files.newInputStream(file.toPath()), ArchiveGuard.IO_BUFFER_SIZE)
        return try {
            when (format) {
                ArchiveFormat.GZ -> GzipCompressorInputStream.builder()
                    .setInputStream(rawIn)
                    .setDecompressConcatenated(true)
                    .get()
                ArchiveFormat.BZ2 -> BZip2CompressorInputStream(rawIn, true)
                ArchiveFormat.XZ -> XZCompressorInputStream.builder()
                    .setInputStream(rawIn)
                    .setDecompressConcatenated(true)
                    .setMemoryLimitKiB(maxMemoryLimitKiBOverride ?: ArchiveGuard.recommendedMemoryLimitKiB())
                    .get()
                else -> throw ArchiveUnsupportedFormatException(format)
            }
        } catch (t: Throwable) {
            try {
                rawIn.close()
            } catch (cleanup: IOException) {
                t.addSuppressed(cleanup)
            }
            throw t
        }
    }

    private fun singleOutputName(fileName: String): String {
        val lower = fileName.lowercase(Locale.ROOT)
        val ext = when (format) {
            ArchiveFormat.GZ -> ".gz"
            ArchiveFormat.BZ2 -> ".bz2"
            ArchiveFormat.XZ -> ".xz"
            else -> ""
        }
        val stripped = if (ext.isNotEmpty() && lower.endsWith(ext) && fileName.length > ext.length) {
            fileName.dropLast(ext.length)
        } else {
            "${fileName}_extracted"
        }
        val norm = ArchiveGuard.normalizeEntryPath(stripped)
        return if (norm.isEmpty() || norm == "." || norm == "..") "extracted_file" else norm
    }
}
package com.fmanager.org.data.archive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.FileHeader
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.zip.DataFormatException

/**
 * Engine arsip ZIP berbasis zip4j 2.12.0.
 * - Membaca header langsung dari Central Directory.
 * - Mengekstrak langsung ke File tujuan melalui ArchiveGuard (anti-Zip-Slip, anti-symlink,
 *   cek ruang kosong, batas zip bomb, konflik case-insensitive, dan pembersihan file parsial).
 */
class ZipArchiveEngine(
    private val maxEntries: Int = ArchiveGuard.DEFAULT_MAX_ENTRIES,
    private val maxTotalBytes: Long = ArchiveGuard.DEFAULT_MAX_TOTAL_BYTES,
) : ArchiveEngine {

    override val format: ArchiveFormat = ArchiveFormat.ZIP

    override suspend fun list(
        archiveFile: File,
        password: CharArray?,
        onProgress: (doneEntries: Int) -> Unit,
    ): List<ArchiveEntry> = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        try {
            ZipFile(archiveFile).use { zip ->
                val headers = zip.fileHeaders
                if (headers.size > maxEntries) {
                    throw ArchiveLimitExceededException("Archive contains ${headers.size} entries (max $maxEntries)")
                }
                val result = ArrayList<ArchiveEntry>(headers.size)
                var count = 0
                for (header in headers) {
                    ctx.ensureActive()
                    val raw = header.fileName ?: continue
                    val norm = ArchiveGuard.normalizeEntryPath(raw)
                    if (norm.isEmpty()) continue
                    val name = norm.substringAfterLast('/')
                    result.add(
                        ArchiveEntry(
                            rawPath = raw,
                            normalizedPath = norm,
                            name = name,
                            isDir = header.isDirectory,
                            size = header.uncompressedSize.coerceAtLeast(0L),
                            compressedSize = header.compressedSize.coerceAtLeast(0L),
                            modifiedMillis = header.lastModifiedTimeEpoch.coerceAtLeast(0L),
                            isEncrypted = header.isEncrypted,
                            isSymlink = isZipSymlink(header),
                        ),
                    )
                    count++
                    if (count % 256 == 0) onProgress(count)
                }
                onProgress(count)
                result
            }
        } catch (e: ZipException) {
            throw ArchiveCorruptException(e.message ?: "Failed to read ZIP", e)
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
        val diskIndex = CaseInsensitiveDiskIndex()
        var stickyAction: ConflictAction? = null
        var extractedFiles = 0
        var skipped = 0
        var writtenTotalBytes = 0L
        var lastSpaceCheckBytes = 0L
        val buf = ByteArray(ArchiveGuard.IO_BUFFER_SIZE)

        try {
            ZipFile(archiveFile).use { zip ->
                val allHeaders = zip.fileHeaders
                val targets = if (selectedPaths == null) {
                    allHeaders
                } else {
                    allHeaders.filter { h ->
                        val norm = ArchiveGuard.normalizeEntryPath(h.fileName ?: "")
                        norm.isNotEmpty() && ArchiveGuard.matchesSelection(norm, selectedPaths)
                    }
                }

                val declaredTotal = targets.sumOf {
                    if (it.isDirectory) 0L else it.uncompressedSize.coerceAtLeast(0L)
                }
                ArchiveGuard.checkInitialLimitsAndSpace(
                    destDir = destDir,
                    entryCount = targets.size,
                    declaredTotalBytes = declaredTotal,
                    maxEntries = maxEntries,
                    maxTotalBytes = maxTotalBytes,
                )

                val needsPassword = targets.any { !it.isDirectory && it.isEncrypted }
                if (needsPassword) {
                    if (password == null || password.isEmpty()) {
                        throw ArchivePasswordRequiredException()
                    }
                    zip.setPassword(password.copyOf())
                }

                if (Files.isSymbolicLink(destRoot)) {
                    throw ArchiveSecurityException("Destination directory is a symbolic link: $destRoot")
                }
                if (!Files.isDirectory(destRoot, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(destRoot)
                }

                val totalEntries = targets.size
                for ((idx, header) in targets.withIndex()) {
                    ctx.ensureActive()
                    val raw = header.fileName ?: continue
                    val norm = ArchiveGuard.normalizeEntryPath(raw)
                    if (norm.isEmpty()) continue

                    val isSymlink = isZipSymlink(header)
                    val plannedTarget = ArchiveGuard.resolveSafeTarget(destRoot, raw, isSymlink)

                    if (header.isDirectory) {
                        ArchiveGuard.ensureSafeParentDirs(destRoot, plannedTarget, isDirectoryTarget = true, diskIndex)
                        onProgress(
                            ArchiveProgress(
                                entryName = norm,
                                doneEntries = idx + 1,
                                totalEntries = totalEntries,
                                doneBytes = writtenTotalBytes,
                                totalBytes = declaredTotal,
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
                            ConflictAction.RENAME -> {
                                diskIndex.uniqueTargetIgnoreCase(parent, targetName)
                            }
                            ConflictAction.OVERWRITE -> {
                                if (isDirConflict) {
                                    // Jangan timpa direktori yang ada dengan file biasa secara diam-diam.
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
                        zip.getInputStream(header).use { input ->
                            Files.newOutputStream(
                                finalTarget,
                                StandardOpenOption.CREATE_NEW,
                                StandardOpenOption.WRITE,
                            ).use { out ->
                                created = true
                                while (true) {
                                    ctx.ensureActive()
                                    val n = input.read(buf)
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
                                                doneEntries = idx + 1,
                                                totalEntries = totalEntries,
                                                doneBytes = writtenTotalBytes,
                                                totalBytes = declaredTotal,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                        diskIndex.recordCreated(finalTarget)
                        extractedFiles++
                        onProgress(
                            ArchiveProgress(
                                entryName = norm,
                                doneEntries = idx + 1,
                                totalEntries = totalEntries,
                                doneBytes = writtenTotalBytes,
                                totalBytes = declaredTotal,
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
                        if (t is ZipException) {
                            throw mapZipException(t, header.isEncrypted)
                        }
                        if (header.isEncrypted && isEncryptedStreamError(t)) {
                            throw ArchiveWrongPasswordException(cause = t)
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
        } catch (e: ZipException) {
            throw mapZipException(e, wasEncrypted = password != null)
        }
    }

    private fun isZipSymlink(header: FileHeader): Boolean {
        val ext = header.externalFileAttributes ?: return false
        if (ext.size < 4) return false
        val unixMode = ((ext[3].toInt() and 0xFF) shl 8) or (ext[2].toInt() and 0xFF)
        return (unixMode and 0xF000) == 0xA000
    }

    private fun mapZipException(e: ZipException, wasEncrypted: Boolean): ArchiveException {
        if (e.type == ZipException.Type.WRONG_PASSWORD) {
            return ArchiveWrongPasswordException(cause = e)
        }
        val msg = e.message.orEmpty()
        if (wasEncrypted && (
                msg.contains("wrong password", ignoreCase = true) ||
                    msg.contains("empty or null password", ignoreCase = true) ||
                    msg.contains("CRC", ignoreCase = true) ||
                    e.cause is DataFormatException
                )
        ) {
            return ArchiveWrongPasswordException(cause = e)
        }
        return ArchiveCorruptException(e.message ?: "ZIP error", e)
    }

    private fun isEncryptedStreamError(t: Throwable): Boolean =
        t is DataFormatException ||
            t.cause is DataFormatException ||
            (t is IOException && t.message?.contains("CRC", ignoreCase = true) == true)
}
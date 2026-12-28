package com.fmanager.org.data.archive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.MemoryLimitException
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.ArchiveException as CommonsArchiveException
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * Engine arsip 7z berbasis Apache Commons Compress 1.28.0 + XZ 1.13.
 * - Membatasi memori dekoder lewat SevenZFile.builder().setMaxMemoryLimitKiB(...).
 * - Mengekstrak entri arsip solid dalam satu lintasan sekuensial (nextEntry + read).
 * - Memetakan kegagalan dekripsi 7z saat memakai password ke ArchiveWrongPasswordException(mayBeCorrupt = true).
 */
class SevenZArchiveEngine(
    private val maxEntries: Int = ArchiveGuard.DEFAULT_MAX_ENTRIES,
    private val maxTotalBytes: Long = ArchiveGuard.DEFAULT_MAX_TOTAL_BYTES,
    private val maxMemoryLimitKiBOverride: Int? = null,
) : ArchiveEngine {

    override val format: ArchiveFormat = ArchiveFormat.SEVEN_Z

    override suspend fun list(
        archiveFile: File,
        password: CharArray?,
        onProgress: (doneEntries: Int) -> Unit,
    ): List<ArchiveEntry> = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val hasPassword = password != null && password.isNotEmpty()
        try {
            openSevenZ(archiveFile, password).use { sevenZ ->
                val result = ArrayList<ArchiveEntry>()
                var count = 0
                for (entry in sevenZ.entries) {
                    ctx.ensureActive()
                    val raw = entry.name ?: continue
                    val norm = ArchiveGuard.normalizeEntryPath(raw)
                    if (norm.isEmpty()) continue
                    count++
                    if (count > maxEntries) {
                        throw ArchiveLimitExceededException("Archive contains over $maxEntries entries")
                    }
                    result.add(
                        ArchiveEntry(
                            rawPath = raw,
                            normalizedPath = norm,
                            name = norm.substringAfterLast('/'),
                            isDir = entry.isDirectory,
                            size = entry.size.coerceAtLeast(0L),
                            compressedSize = 0L,
                            modifiedMillis = if (entry.hasLastModifiedDate) entry.lastModifiedDate.time else 0L,
                            isEncrypted = isEntryEncrypted(entry),
                            isSymlink = isSevenZSymlink(entry),
                        ),
                    )
                    if (count % 128 == 0) onProgress(count)
                }
                onProgress(count)
                result
            }
        } catch (e: ArchiveException) {
            throw e
        } catch (e: OutOfMemoryError) {
            throw ArchiveOutOfMemoryException(cause = e)
        } catch (t: Throwable) {
            throw mapSevenZThrowable(t, hadPassword = hasPassword)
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

        val hasPassword = password != null && password.isNotEmpty()
        val destRoot = destDir.toPath().toAbsolutePath().normalize()
        val diskIndex = CaseInsensitiveDiskIndex()
        var stickyAction: ConflictAction? = null
        var extractedFiles = 0
        var skipped = 0
        var writtenTotalBytes = 0L
        var lastSpaceCheckBytes = 0L
        val buf = ByteArray(ArchiveGuard.IO_BUFFER_SIZE)

        try {
            openSevenZ(archiveFile, password).use { sevenZ ->
                // Iterasi header metadata saja (tanpa dekompresi blok) untuk validasi batas, ruang, & password.
                val allMeta = sevenZ.entries.toList()
                val targets = if (selectedPaths == null) {
                    allMeta
                } else {
                    allMeta.filter { e ->
                        val norm = ArchiveGuard.normalizeEntryPath(e.name ?: "")
                        norm.isNotEmpty() && ArchiveGuard.matchesSelection(norm, selectedPaths)
                    }
                }
                val declaredTotal = targets.sumOf {
                    if (it.isDirectory) 0L else it.size.coerceAtLeast(0L)
                }
                ArchiveGuard.checkInitialLimitsAndSpace(
                    destDir = destDir,
                    entryCount = targets.size,
                    declaredTotalBytes = declaredTotal,
                    maxEntries = maxEntries,
                    maxTotalBytes = maxTotalBytes,
                )

                val needsPassword = targets.any { !it.isDirectory && isEntryEncrypted(it) }
                if (needsPassword && !hasPassword) {
                    throw ArchivePasswordRequiredException()
                }

                if (Files.isSymbolicLink(destRoot)) {
                    throw ArchiveSecurityException("Destination directory is a symbolic link: $destRoot")
                }
                if (!Files.isDirectory(destRoot, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(destRoot)
                }

                val totalTargets = targets.size
                var processedTargets = 0

                // Satu lintasan sekuensial pada arsip solid: SevenZFile melewati blok entri yang tidak dipilih.
                while (processedTargets < totalTargets) {
                    ctx.ensureActive()
                    val entry = sevenZ.nextEntry ?: break
                    val raw = entry.name ?: continue
                    val norm = ArchiveGuard.normalizeEntryPath(raw)
                    if (norm.isEmpty()) continue
                    if (selectedPaths != null && !ArchiveGuard.matchesSelection(norm, selectedPaths)) {
                        continue
                    }

                    processedTargets++
                    val plannedTarget = ArchiveGuard.resolveSafeTarget(destRoot, raw, isSevenZSymlink(entry))

                    if (entry.isDirectory) {
                        ArchiveGuard.ensureSafeParentDirs(destRoot, plannedTarget, isDirectoryTarget = true, diskIndex)
                        onProgress(
                            ArchiveProgress(
                                entryName = norm,
                                doneEntries = processedTargets,
                                totalEntries = totalTargets,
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
                                val n = sevenZ.read(buf, 0, buf.size)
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
                                            doneEntries = processedTargets,
                                            totalEntries = totalTargets,
                                            doneBytes = writtenTotalBytes,
                                            totalBytes = declaredTotal,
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
                                doneEntries = processedTargets,
                                totalEntries = totalTargets,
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
                        if (t is ArchiveException || t is CancellationException) throw t
                        if (t is OutOfMemoryError) throw ArchiveOutOfMemoryException(cause = t)
                        throw mapSevenZThrowable(t, hadPassword = hasPassword || isEntryEncrypted(entry))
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
        } catch (e: OutOfMemoryError) {
            throw ArchiveOutOfMemoryException(cause = e)
        } catch (t: Throwable) {
            throw mapSevenZThrowable(t, hadPassword = hasPassword)
        }
    }

    private fun openSevenZ(file: File, password: CharArray?): SevenZFile {
        val memKiB = maxMemoryLimitKiBOverride ?: ArchiveGuard.recommendedMemoryLimitKiB()
        val builder = SevenZFile.builder()
            .setFile(file)
            .setMaxMemoryLimitKiB(memKiB)
        if (password != null && password.isNotEmpty()) {
            builder.setPassword(password.copyOf())
        }
        return builder.get()
    }

    private fun isEntryEncrypted(entry: SevenZArchiveEntry): Boolean =
        entry.contentMethods?.any { it.method == SevenZMethod.AES256SHA256 } == true

    private fun isSevenZSymlink(entry: SevenZArchiveEntry): Boolean {
        if (!entry.hasWindowsAttributes) return false
        val attr = entry.windowsAttributes
        val unixType = (attr ushr 16) and 0xF000
        val isUnixSymlink = unixType == 0xA000
        val isWindowsReparsePoint = (attr and 0x0400) != 0
        return isUnixSymlink || isWindowsReparsePoint
    }

    private fun mapSevenZThrowable(t: Throwable, hadPassword: Boolean): Throwable {
        if (t is ArchiveException || t is CancellationException) return t
        if (t is PasswordRequiredException || t.cause is PasswordRequiredException) {
            return ArchivePasswordRequiredException(cause = t)
        }
        if (t is MemoryLimitException || t.cause is MemoryLimitException || t is OutOfMemoryError) {
            return ArchiveOutOfMemoryException(cause = t)
        }
        if (hadPassword && (t is IOException || t is CommonsArchiveException)) {
            return ArchiveWrongPasswordException(mayBeCorrupt = true, cause = t)
        }
        return ArchiveCorruptException(t.message ?: "7z archive error", t)
    }
}
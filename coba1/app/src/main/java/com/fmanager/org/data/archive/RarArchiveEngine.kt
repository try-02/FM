package com.fmanager.org.data.archive

import com.github.junrar.Archive
import com.github.junrar.exception.BadRarArchiveException
import com.github.junrar.exception.CorruptHeaderException
import com.github.junrar.exception.CrcErrorException
import com.github.junrar.exception.InitDeciphererFailedException
import com.github.junrar.exception.RarException
import com.github.junrar.exception.UnsupportedRarEncryptedException
import com.github.junrar.exception.WrongPasswordException
import com.github.junrar.rarfile.FileHeader
import com.github.junrar.rarfile.rar5.Rar5RedirType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.coroutines.CoroutineContext

/**
 * Engine arsip RAR berbasis junrar 8.1.2 (khusus baca & ekstrak sesuai lisensi UnRAR).
 * - Memakai Archive.extractFile() dalam urutan header untuk menjaga state solid tanpa buka ulang.
 * - Membungkus OutputStream agar mendukung pembatalan, batas ukuran zip bomb, progres, & cek ruang.
 * - Menangani OutOfMemoryError (Wajib #5) dan memetakan kesalahan password / header terenkripsi.
 */
class RarArchiveEngine(
    private val maxEntries: Int = ArchiveGuard.DEFAULT_MAX_ENTRIES,
    private val maxTotalBytes: Long = ArchiveGuard.DEFAULT_MAX_TOTAL_BYTES,
) : ArchiveEngine {

    override val format: ArchiveFormat = ArchiveFormat.RAR

    override suspend fun list(
        archiveFile: File,
        password: CharArray?,
        onProgress: (doneEntries: Int) -> Unit,
    ): List<ArchiveEntry> = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val hasPassword = password != null && password.isNotEmpty()

        try {
            openArchive(archiveFile, password).use { archive ->
                val encryptedHeaders = try {
                    archive.isEncrypted
                } catch (_: RarException) {
                    false
                }
                if (encryptedHeaders && !hasPassword) {
                    throw ArchivePasswordRequiredException()
                }
                val headers = archive.fileHeaders
                if (headers.isEmpty() && archive.hasBrokenHeaders()) {
                    if (hasPassword) {
                        throw ArchiveWrongPasswordException(mayBeCorrupt = true)
                    }
                    throw ArchiveCorruptException("Broken RAR headers")
                }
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
                    result.add(
                        ArchiveEntry(
                            rawPath = raw,
                            normalizedPath = norm,
                            name = norm.substringAfterLast('/'),
                            isDir = header.isDirectory,
                            size = header.fullUnpackSize.coerceAtLeast(0L),
                            compressedSize = header.fullPackSize.coerceAtLeast(0L),
                            modifiedMillis = header.mTime?.time?.coerceAtLeast(0L) ?: 0L,
                            isEncrypted = header.isEncrypted,
                            isSymlink = isRarLink(header),
                        ),
                    )
                    count++
                    if (count % 128 == 0) onProgress(count)
                }
                onProgress(count)
                result
            }
        } catch (t: Throwable) {
            throw mapRarThrowable(t, hadPassword = hasPassword, ctx = ctx)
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

        try {
            openArchive(archiveFile, password).use { archive ->
                val allHeaders = archive.fileHeaders
                val targets = if (selectedPaths == null) {
                    allHeaders
                } else {
                    allHeaders.filter { h ->
                        val norm = ArchiveGuard.normalizeEntryPath(h.fileName ?: "")
                        norm.isNotEmpty() && ArchiveGuard.matchesSelection(norm, selectedPaths)
                    }
                }

                val declaredTotal = targets.sumOf {
                    if (it.isDirectory) 0L else it.fullUnpackSize.coerceAtLeast(0L)
                }
                ArchiveGuard.checkInitialLimitsAndSpace(
                    destDir = destDir,
                    entryCount = targets.size,
                    declaredTotalBytes = declaredTotal,
                    maxEntries = maxEntries,
                    maxTotalBytes = maxTotalBytes,
                )

                val needsPassword = targets.any { !it.isDirectory && it.isEncrypted }
                if (needsPassword && !hasPassword) {
                    throw ArchivePasswordRequiredException()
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

                    val plannedTarget = ArchiveGuard.resolveSafeTarget(destRoot, raw, isRarLink(header))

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
                        ).use { rawOut ->
                            created = true
                            val guarded = GuardedRarOutputStream(
                                out = rawOut,
                                ctx = ctx,
                                destDir = destDir,
                                maxTotalBytes = maxTotalBytes,
                                entryName = norm,
                                doneEntries = idx + 1,
                                totalEntries = totalEntries,
                                totalDeclaredBytes = declaredTotal,
                                startTotalBytes = writtenTotalBytes,
                                onProgress = onProgress,
                            )
                            archive.extractFile(header, guarded)
                            writtenTotalBytes = guarded.writtenTotalBytes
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
                        throw mapRarThrowable(t, hadPassword = hasPassword || header.isEncrypted, ctx = ctx)
                    }
                }
            }

            ArchiveExtractResult(
                extractedFiles = extractedFiles,
                skippedCount = skipped,
                destinationDir = destDir,
            )
        } catch (t: Throwable) {
            throw mapRarThrowable(t, hadPassword = hasPassword, ctx = ctx)
        }
    }

    private fun openArchive(file: File, password: CharArray?): Archive =
        if (password != null && password.isNotEmpty()) {
            Archive(file, String(password))
        } else {
            Archive(file)
        }

    internal fun isRarLink(header: FileHeader): Boolean {
        val redir = header.redirection
        return redir != null && redir.type != null && redir.type != Rar5RedirType.NONE
    }

    internal fun mapRarThrowable(
        t: Throwable,
        hadPassword: Boolean,
        ctx: CoroutineContext,
    ): Throwable {
        ctx.ensureActive()
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 12) {
            when (cur) {
                is CancellationException -> return cur
                is ArchiveException -> return cur
                is OutOfMemoryError -> return ArchiveOutOfMemoryException(cause = t)
            }
            cur = cur.cause
            depth++
        }

        cur = t
        depth = 0
        while (cur != null && depth < 12) {
            val isPasswordOrCryptoError = cur is WrongPasswordException ||
                cur is UnsupportedRarEncryptedException ||
                cur is InitDeciphererFailedException
            if (isPasswordOrCryptoError) {
                return if (hadPassword) {
                    ArchiveWrongPasswordException(mayBeCorrupt = true, cause = t)
                } else {
                    ArchivePasswordRequiredException(cause = t)
                }
            }
            if (hadPassword && (cur is CrcErrorException || cur is CorruptHeaderException || cur is BadRarArchiveException)) {
                return ArchiveWrongPasswordException(mayBeCorrupt = true, cause = t)
            }
            val msg = cur.message.orEmpty()
            if (msg.contains("dictionary", ignoreCase = true) && msg.contains("size", ignoreCase = true)) {
                return ArchiveOutOfMemoryException(cause = t)
            }
            cur = cur.cause
            depth++
        }
        return ArchiveCorruptException(t.message ?: "RAR archive error", t)
    }

    private class GuardedRarOutputStream(
        private val out: OutputStream,
        private val ctx: CoroutineContext,
        private val destDir: File,
        private val maxTotalBytes: Long,
        private val entryName: String,
        private val doneEntries: Int,
        private val totalEntries: Int,
        private val totalDeclaredBytes: Long,
        startTotalBytes: Long,
        private val onProgress: (ArchiveProgress) -> Unit,
    ) : OutputStream() {
        var writtenTotalBytes: Long = startTotalBytes
            private set
        private var lastSpaceCheckBytes: Long = startTotalBytes

        override fun write(b: Int) {
            ctx.ensureActive()
            writtenTotalBytes++
            if (writtenTotalBytes > maxTotalBytes) {
                throw ArchiveLimitExceededException("Decompressed bytes exceed safe limit ($maxTotalBytes)")
            }
            out.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            ctx.ensureActive()
            if (len <= 0) return
            writtenTotalBytes += len
            if (writtenTotalBytes > maxTotalBytes) {
                throw ArchiveLimitExceededException("Decompressed bytes exceed safe limit ($maxTotalBytes)")
            }
            out.write(b, off, len)
            if (writtenTotalBytes - lastSpaceCheckBytes >= ArchiveGuard.SPACE_CHECK_INTERVAL_BYTES) {
                lastSpaceCheckBytes = writtenTotalBytes
                ArchiveGuard.checkRemainingSpace(destDir)
            }
            onProgress(
                ArchiveProgress(
                    entryName = entryName,
                    doneEntries = doneEntries,
                    totalEntries = totalEntries,
                    doneBytes = writtenTotalBytes,
                    totalBytes = totalDeclaredBytes,
                ),
            )
        }

        override fun flush() = out.flush()
    }
}
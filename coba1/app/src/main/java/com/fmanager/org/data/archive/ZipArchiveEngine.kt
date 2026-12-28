package com.fmanager.org.data.archive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.SyncFailedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.zip.DataFormatException

/**
 * Engine arsip ZIP berbasis zip4j 2.12.0.
 * Mendukung list, ekstrak aman, serta pembaruan entri atomik via file sementara (.tmp).
 */
class ZipArchiveEngine(
    private val maxEntries: Int = ArchiveGuard.DEFAULT_MAX_ENTRIES,
    private val maxTotalBytes: Long = ArchiveGuard.DEFAULT_MAX_TOTAL_BYTES,
) : ArchiveEngine {

    override val format: ArchiveFormat = ArchiveFormat.ZIP

    override val supportsWrite: Boolean = true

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

    override suspend fun updateEntry(
        archiveFile: File,
        normalizedEntryPath: String,
        updatedFile: File,
        password: CharArray?,
        onProgress: (ArchiveProgress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()

        val parentDir = archiveFile.parentFile ?: throw IOException("No parent directory for archive")
        val targetNorm = ArchiveGuard.normalizeEntryPath(normalizedEntryPath)
        val totalNeeded = archiveFile.length().coerceAtLeast(0L) + updatedFile.length().coerceAtLeast(0L)
        ArchiveGuard.checkInitialLimitsAndSpace(
            destDir = parentDir,
            entryCount = 1,
            declaredTotalBytes = totalNeeded,
            maxEntries = maxEntries,
            maxTotalBytes = maxTotalBytes,
        )

        val origMeta = try {
            ZipFile(archiveFile).use { zip ->
                val header = zip.fileHeaders.firstOrNull {
                    ArchiveGuard.normalizeEntryPath(it.fileName ?: "") == targetNorm
                }
                if (header != null) {
                    if (isZipSymlink(header)) {
                        throw ArchiveSecurityException("Cannot update symbolic link entry: $targetNorm")
                    }
                    OrigZipMeta(
                        isEncrypted = header.isEncrypted,
                        encryptionMethod = header.encryptionMethod,
                        aesKeyStrength = header.aesExtraDataRecord?.aesKeyStrength,
                        compressionMethod = header.compressionMethod,
                        entryName = header.fileName?.replace('\\', '/') ?: targetNorm,
                    )
                } else {
                    OrigZipMeta(
                        isEncrypted = false,
                        encryptionMethod = null,
                        aesKeyStrength = null,
                        compressionMethod = CompressionMethod.DEFLATE,
                        entryName = targetNorm,
                    )
                }
            }
        } catch (e: ArchiveException) {
            throw e
        } catch (e: ZipException) {
            throw ArchiveCorruptException(e.message ?: "Failed to inspect ZIP", e)
        }

        if (origMeta.isEncrypted && (password == null || password.isEmpty())) {
            throw ArchivePasswordRequiredException()
        }

        val tmp = Files.createTempFile(parentDir.toPath(), ".fmanager_upd_", ".tmp")
        val buf = ByteArray(ArchiveGuard.IO_BUFFER_SIZE)
        try {
            var copied = 0L
            val archiveLen = archiveFile.length().coerceAtLeast(0L)
            Files.newInputStream(archiveFile.toPath()).use { input ->
                FileOutputStream(tmp.toFile()).use { out ->
                    while (true) {
                        ctx.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        copied += n
                        onProgress(ArchiveProgress(targetNorm, 0, 1, copied, archiveLen))
                    }
                    out.flush()
                    try {
                        out.fd.sync()
                    } catch (_: SyncFailedException) {
                        // Abaikan jika filesystem tidak mendukung fsync eksplisit.
                    }
                }
            }

            ctx.ensureActive()
            val pwCopy = if (origMeta.isEncrypted) password?.copyOf() else null
            try {
                ZipFile(tmp.toFile(), pwCopy).use { zip ->
                    val params = ZipParameters().apply {
                        fileNameInZip = origMeta.entryName
                        isOverrideExistingFilesInZip = true
                        compressionMethod = if (origMeta.compressionMethod == CompressionMethod.STORE) {
                            CompressionMethod.STORE
                        } else {
                            CompressionMethod.DEFLATE
                        }
                        if (origMeta.isEncrypted) {
                            isEncryptFiles = true
                            encryptionMethod = if (origMeta.encryptionMethod == EncryptionMethod.ZIP_STANDARD) {
                                EncryptionMethod.ZIP_STANDARD
                            } else {
                                EncryptionMethod.AES
                            }
                            if (encryptionMethod == EncryptionMethod.AES) {
                                aesKeyStrength = origMeta.aesKeyStrength ?: AesKeyStrength.KEY_STRENGTH_256
                            }
                        }
                    }
                    zip.addFile(updatedFile, params)
                }
            } finally {
                pwCopy?.fill('\u0000')
            }

            ctx.ensureActive()
            ArchiveGuard.replaceFileAtomically(tmp, archiveFile.toPath())
            onProgress(ArchiveProgress(targetNorm, 1, 1, archiveLen, archiveLen))
        } catch (t: Throwable) {
            try {
                Files.deleteIfExists(tmp)
            } catch (cleanup: IOException) {
                t.addSuppressed(cleanup)
            }
            if (t is ArchiveException || t is CancellationException) throw t
            if (t is ZipException) throw mapZipException(t, origMeta.isEncrypted)
            throw ArchiveCorruptException(t.message ?: "Failed to update ZIP archive", t)
        }
    }

    private data class OrigZipMeta(
        val isEncrypted: Boolean,
        val encryptionMethod: EncryptionMethod?,
        val aesKeyStrength: AesKeyStrength?,
        val compressionMethod: CompressionMethod?,
        val entryName: String,
    )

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
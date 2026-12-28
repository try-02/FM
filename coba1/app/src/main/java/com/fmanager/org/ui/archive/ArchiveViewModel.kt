package com.fmanager.org.ui.archive
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fmanager.org.R
import com.fmanager.org.data.TextFileRepository
import com.fmanager.org.data.archive.ArchiveConflict
import com.fmanager.org.data.archive.ArchiveConflictResolution
import com.fmanager.org.data.archive.ArchiveEditOrigin
import com.fmanager.org.data.archive.ArchiveEntry
import com.fmanager.org.data.archive.ArchiveFormat
import com.fmanager.org.data.archive.ArchiveGuard
import com.fmanager.org.data.archive.ArchiveInsufficientSpaceException
import com.fmanager.org.data.archive.ArchiveLimitExceededException
import com.fmanager.org.data.archive.ArchiveOutOfMemoryException
import com.fmanager.org.data.archive.ArchivePasswordRequiredException
import com.fmanager.org.data.archive.ArchiveProgress
import com.fmanager.org.data.archive.ArchiveRegistry
import com.fmanager.org.data.archive.ArchiveSecurityException
import com.fmanager.org.data.archive.ArchiveTreeHelper
import com.fmanager.org.data.archive.ArchiveUnsupportedFormatException
import com.fmanager.org.data.archive.ArchiveWrongPasswordException
import com.fmanager.org.data.archive.ConflictAction
import com.fmanager.org.util.formatDate
import com.fmanager.org.util.formatSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import java.util.UUID
enum class PreviewTarget { AUTO_OPEN, EDIT_TEXT, HEX, EXTERNAL_APP }
data class ArchiveUiItem(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val isEncrypted: Boolean,
    val isSymlink: Boolean,
    val sizeText: String,
    val dateText: String,
)
sealed interface ArchivePrompt {
    data class ExtractDestination(
        val archiveName: String,
        val parentDir: String,
        val subfolderName: String,
        val selectedPaths: Set<String>?,
    ) : ArchivePrompt
    data class PasswordPrompt(
        val wrongPassword: Boolean,
        val mayBeCorrupt: Boolean,
    ) : ArchivePrompt
    data class ConflictPrompt(
        val conflict: ArchiveConflict,
    ) : ArchivePrompt
}
sealed interface ArchiveEvent {
    data class Snack(
        @param:StringRes val textRes: Int,
        val arg1: String? = null,
        val arg2: String? = null,
        val detail: String? = null,
    ) : ArchiveEvent
    data class Extracted(val count: Int) : ArchiveEvent
    data class PreviewReady(
        val file: File,
        val target: PreviewTarget,
        val origin: ArchiveEditOrigin? = null,
    ) : ArchiveEvent
}
private sealed interface PendingArchiveAction {
    data object ListEntries : PendingArchiveAction
    data class Extract(val destDir: File, val selectedPaths: Set<String>?) : PendingArchiveAction
    data class Preview(val entryPath: String, val fileName: String, val target: PreviewTarget) : PendingArchiveAction
}
data class ArchiveUi(
    val archiveFile: File? = null,
    val format: ArchiveFormat? = null,
    val currentFolder: String = "",
    val items: List<ArchiveUiItem> = emptyList(),
    val loading: Boolean = false,
    val loadingEntriesCount: Int = 0,
    val readError: Boolean = false,
    val errorTextRes: Int? = null,
    val errorDetail: String? = null,
    val previewLoading: Boolean = false,
    val selected: Set<String> = emptySet(),
    val prompt: ArchivePrompt? = null,
)
class ArchiveViewModel(
    private val previewDir: File,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val _ui = MutableStateFlow(ArchiveUi())
    val ui: StateFlow<ArchiveUi> = _ui.asStateFlow()
    private val _opProgress = MutableStateFlow<ArchiveProgress?>(null)
    val opProgress: StateFlow<ArchiveProgress?> = _opProgress.asStateFlow()
    private val _opActive = MutableStateFlow(false)
    val opActive: StateFlow<Boolean> = _opActive.asStateFlow()
    private val _events = Channel<ArchiveEvent>(capacity = Channel.BUFFERED)
    val events: Flow<ArchiveEvent> = _events.receiveAsFlow()
    private var allEntries: List<ArchiveEntry> = emptyList()
    private var cachedPassword: CharArray? = null
    private var pendingAction: PendingArchiveAction? = null
    private var conflictDeferred: CompletableDeferred<ArchiveConflictResolution>? = null
    private var listJob: Job? = null
    private var opJob: Job? = null
    private var previewJob: Job? = null
    private var lastLocale: Locale = Locale.getDefault()
    init {
        val savedPath = savedStateHandle.get<String>(KEY_ARCHIVE_PATH)
        if (!savedPath.isNullOrEmpty()) {
            val allowApk = savedStateHandle.get<Boolean>(KEY_ALLOW_APK) ?: false
            val savedFolder = savedStateHandle.get<String>(KEY_CURRENT_FOLDER) ?: ""
            openArchive(File(savedPath), allowApk = allowApk, initialFolder = savedFolder)
        }
    }
    fun openArchive(
        file: File,
        allowApk: Boolean = false,
        initialFolder: String = "",
    ) {
        listJob?.cancel()
        opJob?.cancel()
        previewJob?.cancel()
        cancelPendingConflict()
        setCachedPassword(null)
        pendingAction = null
        allEntries = emptyList()
        val format = ArchiveFormat.detect(file.name, allowApk = allowApk)
        savedStateHandle[KEY_ARCHIVE_PATH] = file.absolutePath
        savedStateHandle[KEY_ALLOW_APK] = allowApk
        savedStateHandle[KEY_CURRENT_FOLDER] = initialFolder
        _ui.value = ArchiveUi(
            archiveFile = file,
            format = format,
            currentFolder = initialFolder,
            loading = true,
        )
        if (format == null || ArchiveRegistry.engineFor(format) == null) {
            _ui.update {
                it.copy(
                    loading = false,
                    readError = true,
                    errorTextRes = R.string.archive_error_unsupported,
                )
            }
            return
        }
        loadEntries(file, format, initialFolder)
    }
    fun openArchiveAndExtract(file: File, allowApk: Boolean = false) {
        openArchive(file, allowApk = allowApk, initialFolder = "")
        val parent = file.parentFile?.absolutePath ?: return
        val base = archiveBaseName(file.name)
        _ui.update {
            it.copy(
                prompt = ArchivePrompt.ExtractDestination(
                    archiveName = file.name,
                    parentDir = parent,
                    subfolderName = base,
                    selectedPaths = null,
                ),
            )
        }
    }
    fun retry() {
        val file = _ui.value.archiveFile ?: return
        val fmt = _ui.value.format ?: return
        loadEntries(file, fmt, _ui.value.currentFolder)
    }
    fun refreshIfLocaleChanged(locale: Locale) {
        if (lastLocale == locale) return
        lastLocale = locale
        if (allEntries.isNotEmpty()) {
            rebuildDisplayFolder(_ui.value.currentFolder)
        }
    }
    private fun loadEntries(file: File, format: ArchiveFormat, folder: String) {
        val engine = ArchiveRegistry.engineFor(format) ?: return
        listJob?.cancel()
        _ui.update {
            it.copy(
                loading = true,
                loadingEntriesCount = 0,
                readError = false,
                errorTextRes = null,
                errorDetail = null,
            )
        }
        listJob = viewModelScope.launch {
            try {
                var lastEmit = 0L
                val entries = engine.list(file, cachedPassword) { count ->
                    val now = SystemClock.elapsedRealtime()
                    if (lastEmit == 0L || now - lastEmit >= 120L) {
                        lastEmit = now
                        _ui.update { it.copy(loadingEntriesCount = count) }
                    }
                }
                allEntries = entries
                val display = buildDisplayItems(entries, folder, lastLocale)
                _ui.update {
                    it.copy(
                        loading = false,
                        readError = false,
                        items = display,
                        selected = emptySet(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: ArchivePasswordRequiredException) {
                pendingAction = PendingArchiveAction.ListEntries
                _ui.update {
                    it.copy(
                        loading = false,
                        prompt = ArchivePrompt.PasswordPrompt(wrongPassword = false, mayBeCorrupt = false),
                    )
                }
            } catch (e: ArchiveWrongPasswordException) {
                setCachedPassword(null)
                pendingAction = PendingArchiveAction.ListEntries
                _ui.update {
                    it.copy(
                        loading = false,
                        prompt = ArchivePrompt.PasswordPrompt(wrongPassword = true, mayBeCorrupt = e.mayBeCorrupt),
                    )
                }
            } catch (e: Throwable) {
                _ui.update {
                    it.copy(
                        loading = false,
                        readError = true,
                        errorTextRes = mapErrorStringRes(e),
                        errorDetail = formatErrorDetail(e),
                    )
                }
            }
        }
    }
    fun enterFolder(folderPath: String) {
        savedStateHandle[KEY_CURRENT_FOLDER] = folderPath
        rebuildDisplayFolder(folderPath)
    }
    fun goUp(): Boolean {
        val cur = _ui.value.currentFolder
        if (cur.isEmpty()) return false
        val parent = cur.substringBeforeLast('/', "")
        enterFolder(parent)
        return true
    }
    private fun rebuildDisplayFolder(folder: String) {
        val locale = lastLocale
        val entries = allEntries
        viewModelScope.launch {
            val display = buildDisplayItems(entries, folder, locale)
            _ui.update {
                it.copy(
                    currentFolder = folder,
                    items = display,
                    selected = emptySet(),
                )
            }
        }
    }
    private suspend fun buildDisplayItems(
        entries: List<ArchiveEntry>,
        folder: String,
        locale: Locale,
    ): List<ArchiveUiItem> = withContext(Dispatchers.Default) {
        val rawList = ArchiveTreeHelper.listFolder(entries, folder)
        rawList.map { item ->
            val sizeText = if (item.isDir) {
                ""
            } else if (item.compressedSize > 0L && item.size > 0L) {
                "${formatSize(item.size, locale)} (${formatSize(item.compressedSize, locale)})"
            } else {
                formatSize(item.size, locale)
            }
            val dateText = if (item.modifiedMillis > 0L) formatDate(item.modifiedMillis, locale) else ""
            ArchiveUiItem(
                name = item.name,
                path = item.path,
                isDir = item.isDir,
                isEncrypted = item.isEncrypted,
                isSymlink = item.isSymlink,
                sizeText = sizeText,
                dateText = dateText,
            )
        }
    }
    fun toggleSelect(item: ArchiveUiItem) {
        _ui.update { s ->
            val set = s.selected.toMutableSet()
            if (!set.add(item.path)) set.remove(item.path)
            s.copy(selected = set)
        }
    }
    fun selectAll() {
        _ui.update { s -> s.copy(selected = s.items.map { it.path }.toSet()) }
    }
    fun clearSelection() {
        _ui.update { it.copy(selected = emptySet()) }
    }
    fun requestExtractAll() {
        requestExtractDialog(selectedPaths = null)
    }
    fun requestExtractSelected() {
        val sel = _ui.value.selected
        if (sel.isEmpty()) return
        requestExtractDialog(selectedPaths = sel.toSet())
    }
    private fun requestExtractDialog(selectedPaths: Set<String>?) {
        if (_opActive.value) return
        val file = _ui.value.archiveFile ?: return
        val parent = file.parentFile?.absolutePath ?: return
        val base = archiveBaseName(file.name)
        _ui.update {
            it.copy(
                prompt = ArchivePrompt.ExtractDestination(
                    archiveName = file.name,
                    parentDir = parent,
                    subfolderName = base,
                    selectedPaths = selectedPaths,
                ),
            )
        }
    }
    fun confirmExtract(destPath: String, selectedPaths: Set<String>?) {
        dismissPrompt()
        val trimmed = destPath.trim()
        if (trimmed.isEmpty()) return
        _ui.update { it.copy(selected = emptySet()) }
        runExtract(File(trimmed), selectedPaths)
    }
    private fun runExtract(destDir: File, selectedPaths: Set<String>?) {
        if (opJob?.isActive == true) return
        val file = _ui.value.archiveFile ?: return
        val fmt = _ui.value.format ?: return
        val engine = ArchiveRegistry.engineFor(fmt) ?: return
        opJob = viewModelScope.launch {
            _opActive.value = true
            _opProgress.value = ArchiveProgress("", 0, 0, 0L, 0L)
            var lastEmit = 0L
            try {
                val result = engine.extract(
                    archiveFile = file,
                    destDir = destDir,
                    selectedPaths = selectedPaths,
                    password = cachedPassword,
                    onProgress = { p ->
                        val now = SystemClock.elapsedRealtime()
                        if (lastEmit == 0L || now - lastEmit >= 100L || p.doneEntries == p.totalEntries) {
                            lastEmit = now
                            _opProgress.value = p
                        }
                    },
                    onConflict = { conflict ->
                        val deferred = CompletableDeferred<ArchiveConflictResolution>()
                        conflictDeferred = deferred
                        _ui.update { it.copy(prompt = ArchivePrompt.ConflictPrompt(conflict)) }
                        try {
                            deferred.await()
                        } finally {
                            if (conflictDeferred === deferred) conflictDeferred = null
                        }
                    },
                )
                _events.trySend(ArchiveEvent.Extracted(result.extractedFiles))
            } catch (e: CancellationException) {
                _events.trySend(ArchiveEvent.Snack(R.string.snack_canceled))
                throw e
            } catch (_: ArchivePasswordRequiredException) {
                pendingAction = PendingArchiveAction.Extract(destDir, selectedPaths)
                _ui.update {
                    it.copy(
                        prompt = ArchivePrompt.PasswordPrompt(wrongPassword = false, mayBeCorrupt = false),
                    )
                }
            } catch (e: ArchiveWrongPasswordException) {
                setCachedPassword(null)
                pendingAction = PendingArchiveAction.Extract(destDir, selectedPaths)
                _ui.update {
                    it.copy(
                        prompt = ArchivePrompt.PasswordPrompt(wrongPassword = true, mayBeCorrupt = e.mayBeCorrupt),
                    )
                }
            } catch (e: ArchiveInsufficientSpaceException) {
                _events.trySend(
                    ArchiveEvent.Snack(
                        R.string.archive_error_space,
                        formatSize(e.neededBytes, lastLocale),
                        formatSize(e.availableBytes, lastLocale),
                    ),
                )
            } catch (e: Throwable) {
                _events.trySend(ArchiveEvent.Snack(mapErrorStringRes(e), detail = formatErrorDetail(e)))
            } finally {
                cancelPendingConflict()
                _opActive.value = false
                _opProgress.value = null
            }
        }
    }
    fun updateArchiveEntry(
        origin: ArchiveEditOrigin,
        tempFile: File,
        onStarted: () -> Unit,
        onSuccess: () -> Unit,
        onFailure: () -> Unit,
    ) {
        val engine = ArchiveRegistry.engineFor(origin.format)
        if (engine == null || !engine.supportsWrite || opJob?.isActive == true) {
            onFailure()
            return
        }
        onStarted()
        opJob = viewModelScope.launch {
            val ok = executeUpdateArchiveEntry(
                origin = origin,
                tempFile = tempFile,
                refreshCurrentArchive = true,
            )
            if (ok) {
                onSuccess()
            } else {
                onFailure()
            }
        }
    }
    suspend fun updateArchiveEntryForExit(
        origin: ArchiveEditOrigin,
        tempFile: File,
    ): Boolean {
        val engine = ArchiveRegistry.engineFor(origin.format)
        if (engine == null || !engine.supportsWrite || opJob?.isActive == true) {
            return false
        }
        val result = CompletableDeferred<Boolean>()
        val job = viewModelScope.launch {
            val ok = try {
                executeUpdateArchiveEntry(
                    origin = origin,
                    tempFile = tempFile,
                    refreshCurrentArchive = false,
                )
            } catch (e: CancellationException) {
                result.cancel(e)
                throw e
            }
            result.complete(ok)
        }
        opJob = job
        return try {
            result.await()
        } catch (e: CancellationException) {
            job.cancel(e)
            throw e
        }
    }
    private suspend fun executeUpdateArchiveEntry(
        origin: ArchiveEditOrigin,
        tempFile: File,
        refreshCurrentArchive: Boolean,
    ): Boolean {
        val engine = ArchiveRegistry.engineFor(origin.format) ?: return false
        if (!engine.supportsWrite) return false
        _opActive.value = true
        _opProgress.value = ArchiveProgress(origin.normalizedEntryPath, 0, 1, 0L, 0L)
        var lastEmit = 0L
        return try {
            val pw = if (_ui.value.archiveFile?.absolutePath == origin.archiveFile.absolutePath) {
                cachedPassword
            } else {
                null
            }
            engine.updateEntry(
                archiveFile = origin.archiveFile,
                normalizedEntryPath = origin.normalizedEntryPath,
                updatedFile = tempFile,
                password = pw,
                onProgress = { p ->
                    val now = SystemClock.elapsedRealtime()
                    if (lastEmit == 0L || now - lastEmit >= 100L || p.doneEntries == p.totalEntries) {
                        lastEmit = now
                        _opProgress.value = p
                    }
                },
            )
            if (refreshCurrentArchive &&
                _ui.value.archiveFile?.absolutePath == origin.archiveFile.absolutePath
            ) {
                loadEntries(origin.archiveFile, origin.format, _ui.value.currentFolder)
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        } finally {
            _opActive.value = false
            _opProgress.value = null
        }
    }
    fun cancelOperation() {
        cancelPendingConflict()
        opJob?.cancel()
    }
    fun previewItem(item: ArchiveUiItem, target: PreviewTarget = PreviewTarget.AUTO_OPEN) {
        if (item.isDir || previewJob?.isActive == true) return
        val file = _ui.value.archiveFile ?: return
        val fmt = _ui.value.format ?: return
        val engine = ArchiveRegistry.engineFor(fmt) ?: return
        val resolvedTarget = if (target == PreviewTarget.AUTO_OPEN) {
            if (TextFileRepository.isKnownTextFile(item.name)) PreviewTarget.EDIT_TEXT
            else PreviewTarget.EXTERNAL_APP
        } else {
            target
        }
        val origin = ArchiveEditOrigin(
            archiveFile = file,
            format = fmt,
            normalizedEntryPath = ArchiveGuard.normalizeEntryPath(item.path),
            isApk = file.name.lowercase(Locale.ROOT).endsWith(".apk"),
            canWriteBack = engine.supportsWrite,
        )
        previewJob = viewModelScope.launch {
            _ui.update { it.copy(previewLoading = true) }
            try {
                val sessionDir = withContext(Dispatchers.IO) {
                    prunePreviewCache(previewDir)
                    val dir = File(previewDir, UUID.randomUUID().toString())
                    if (!dir.isDirectory && !dir.mkdirs()) {
                        throw IOException("Cannot create preview directory")
                    }
                    dir
                }
                engine.extract(
                    archiveFile = file,
                    destDir = sessionDir,
                    selectedPaths = setOf(item.path),
                    password = cachedPassword,
                    onProgress = {},
                    onConflict = { ArchiveConflictResolution(ConflictAction.OVERWRITE) },
                )
                val extractedFile = File(sessionDir, item.path)
                val exists = withContext(Dispatchers.IO) { extractedFile.isFile }
                _ui.update { it.copy(previewLoading = false) }
                if (exists) {
                    _events.trySend(ArchiveEvent.PreviewReady(extractedFile, resolvedTarget, origin))
                } else {
                    _events.trySend(ArchiveEvent.Snack(R.string.archive_error_corrupt, detail = item.path))
                }
            } catch (e: CancellationException) {
                _ui.update { it.copy(previewLoading = false) }
                throw e
            } catch (_: ArchivePasswordRequiredException) {
                _ui.update { it.copy(previewLoading = false) }
                pendingAction = PendingArchiveAction.Preview(item.path, item.name, resolvedTarget)
                _ui.update {
                    it.copy(
                        prompt = ArchivePrompt.PasswordPrompt(wrongPassword = false, mayBeCorrupt = false),
                    )
                }
            } catch (e: ArchiveWrongPasswordException) {
                setCachedPassword(null)
                _ui.update { it.copy(previewLoading = false) }
                pendingAction = PendingArchiveAction.Preview(item.path, item.name, resolvedTarget)
                _ui.update {
                    it.copy(
                        prompt = ArchivePrompt.PasswordPrompt(wrongPassword = true, mayBeCorrupt = e.mayBeCorrupt),
                    )
                }
            } catch (e: Throwable) {
                _ui.update { it.copy(previewLoading = false) }
                _events.trySend(ArchiveEvent.Snack(mapErrorStringRes(e), detail = formatErrorDetail(e)))
            }
        }
    }
    fun submitPassword(password: String) {
        if (password.isEmpty()) return
        setCachedPassword(password.toCharArray())
        val action = pendingAction
        pendingAction = null
        dismissPrompt()
        when (action) {
            PendingArchiveAction.ListEntries -> {
                val file = _ui.value.archiveFile ?: return
                val fmt = _ui.value.format ?: return
                loadEntries(file, fmt, _ui.value.currentFolder)
            }
            is PendingArchiveAction.Extract -> {
                runExtract(action.destDir, action.selectedPaths)
            }
            is PendingArchiveAction.Preview -> {
                val item = ArchiveUiItem(
                    name = action.fileName,
                    path = action.entryPath,
                    isDir = false,
                    isEncrypted = true,
                    isSymlink = false,
                    sizeText = "",
                    dateText = "",
                )
                previewItem(item, action.target)
            }
            null -> Unit
        }
    }
    fun resolveConflict(action: ConflictAction, applyToAll: Boolean) {
        _ui.update { s -> if (s.prompt is ArchivePrompt.ConflictPrompt) s.copy(prompt = null) else s }
        conflictDeferred?.complete(ArchiveConflictResolution(action, applyToAll))
        conflictDeferred = null
    }
    fun dismissPrompt() {
        cancelPendingConflict()
        pendingAction = null
        _ui.update { it.copy(prompt = null) }
    }
    private fun cancelPendingConflict() {
        conflictDeferred?.cancel()
        conflictDeferred = null
    }
    private fun mapErrorStringRes(t: Throwable): Int = when (t) {
        is ArchiveSecurityException -> R.string.archive_error_security
        is ArchiveLimitExceededException -> R.string.archive_error_limit
        is ArchiveOutOfMemoryException -> R.string.archive_error_memory
        is OutOfMemoryError -> R.string.archive_error_memory
        is ArchiveUnsupportedFormatException -> R.string.archive_error_unsupported
        else -> R.string.archive_error_corrupt
    }
    private fun formatErrorDetail(t: Throwable): String {
        val root = t.cause ?: t
        val type = root::class.java.simpleName.ifEmpty { "Error" }
        val msg = root.message?.trim()?.take(120).orEmpty()
        return if (msg.isNotEmpty()) "$type: $msg" else type
    }
    private fun setCachedPassword(pw: CharArray?) {
        cachedPassword?.fill('\u0000')
        cachedPassword = pw?.copyOf()
    }
    private fun prunePreviewCache(dir: File) {
        val children = dir.listFiles()?.toList().orEmpty()
        if (children.size <= 6) return
        val sorted = children.sortedBy { it.lastModified() }
        for (old in sorted.dropLast(4)) {
            deleteQuietly(old)
        }
    }
    private fun deleteQuietly(root: File) {
        try {
            root.walkBottomUp().forEach { entry ->
                try {
                    Files.deleteIfExists(entry.toPath())
                } catch (_: IOException) {
                }
            }
        } catch (_: IOException) {
        }
    }
    private fun archiveBaseName(fileName: String): String {
        val lower = fileName.lowercase(Locale.ROOT)
        val multiExts = listOf(".tar.gz", ".tar.bz2", ".tar.xz")
        for (ext in multiExts) {
            if (lower.endsWith(ext)) {
                return fileName.dropLast(ext.length).ifEmpty { "extracted" }
            }
        }
        val dot = fileName.lastIndexOf('.')
        return if (dot > 0) fileName.substring(0, dot) else "${fileName}_extracted"
    }
    override fun onCleared() {
        listJob?.cancel()
        opJob?.cancel()
        previewJob?.cancel()
        cancelPendingConflict()
        setCachedPassword(null)
        val dir = previewDir
        Dispatchers.IO.asExecutor().execute {
            deleteQuietly(dir)
        }
    }
    private companion object {
        const val KEY_ARCHIVE_PATH = "archive_path"
        const val KEY_ALLOW_APK = "archive_allow_apk"
        const val KEY_CURRENT_FOLDER = "archive_current_folder"
    }
}
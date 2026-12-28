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
sealed interface ArchiveUpdateResult {
    data object Success : ArchiveUpdateResult
    data class PasswordRequired(
        val wrongPassword: Boolean,
        val mayBeCorrupt: Boolean,
    ) : ArchiveUpdateResult
    data object Failed : ArchiveUpdateResult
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
    private val activeArchivePathsProvider: () -> Set<String> = { emptySet() },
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
    private val passwordCache = object : LinkedHashMap<String, CharArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CharArray>?): Boolean {
            val remove = size > MAX_PASSWORD_CACHE
            if (remove) {
                eldest?.value?.fill('\u0000')
            }
            return remove
        }
    }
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
        openArchiveInternal(
            file = file,
            allowApk = allowApk,
            initialFolder = initialFolder,
            autoLoadEntries = true,
        )
    }
    fun openArchiveAndExtract(file: File, allowApk: Boolean = false) {
        openArchiveInternal(
            file = file,
            allowApk = allowApk,
            initialFolder = "",
            autoLoadEntries = false,
        )
        if (_ui.value.readError) return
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
    private fun openArchiveInternal(
        file: File,
        allowApk: Boolean,
        initialFolder: String,
        autoLoadEntries: Boolean,
    ) {
        listJob?.cancel()
        opJob?.cancel()
        previewJob?.cancel()
        cancelPendingConflict()
        pendingAction = null
        allEntries = emptyList()
        val format = ArchiveFormat.detect(file.name, allowApk = allowApk)
        savedStateHandle[KEY_ARCHIVE_PATH] = file.absolutePath
        savedStateHandle[KEY_ALLOW_APK] = allowApk
        savedStateHandle[KEY_CURRENT_FOLDER] = initialFolder
        if (format == null || ArchiveRegistry.engineFor(format) == null) {
            _ui.value = ArchiveUi(
                archiveFile = file,
                format = format,
                currentFolder = initialFolder,
                loading = false,
                readError = true,
                errorTextRes = R.string.archive_error_unsupported,
            )
            return
        }
        _ui.value = ArchiveUi(
            archiveFile = file,
            format = format,
            currentFolder = initialFolder,
            loading = autoLoadEntries,
        )
        if (autoLoadEntries) {
            loadEntries(file, format, initialFolder)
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
            val pwCopy = passwordFor(file)?.copyOf()
            try {
                var lastEmit = 0L
                val entries = engine.list(file, pwCopy) { count ->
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
                putPassword(file, null)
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
            } finally {
                pwCopy?.fill('\u0000')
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
        cancelPendingConflict()
        pendingAction = null
        _ui.update { it.copy(prompt = null, selected = emptySet()) }
        val trimmed = destPath.trim()
        if (trimmed.isEmpty()) {
            loadEntriesIfIdleAndEmpty()
            return
        }
        runExtract(File(trimmed), selectedPaths)
    }
    private fun runExtract(destDir: File, selectedPaths: Set<String>?) {
        if (opJob?.isActive == true) return
        val file = _ui.value.archiveFile ?: return
        val fmt = _ui.value.format ?: return
        val engine = ArchiveRegistry.engineFor(fmt) ?: return
        listJob?.cancel()
        opJob = viewModelScope.launch {
            _opActive.value = true
            _opProgress.value = ArchiveProgress("", 0, 0, 0L, 0L)
            var lastEmit = 0L
            val pwCopy = passwordFor(file)?.copyOf()
            var needsPasswordPrompt = false
            try {
                val result = engine.extract(
                    archiveFile = file,
                    destDir = destDir,
                    selectedPaths = selectedPaths,
                    password = pwCopy,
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
                needsPasswordPrompt = true
                pendingAction = PendingArchiveAction.Extract(destDir, selectedPaths)
                _ui.update {
                    it.copy(
                        prompt = ArchivePrompt.PasswordPrompt(wrongPassword = false, mayBeCorrupt = false),
                    )
                }
            } catch (e: ArchiveWrongPasswordException) {
                needsPasswordPrompt = true
                putPassword(file, null)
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
                pwCopy?.fill('\u0000')
                cancelPendingConflict()
                _opActive.value = false
                _opProgress.value = null
                if (!needsPasswordPrompt) {
                    loadEntriesIfIdleAndEmpty()
                }
            }
        }
    }
    fun updateArchiveEntry(
        origin: ArchiveEditOrigin,
        tempFile: File,
        passwordOverride: CharArray? = null,
        onStarted: () -> Unit,
        onSuccess: () -> Unit,
        onPasswordRequired: (wrongPassword: Boolean, mayBeCorrupt: Boolean) -> Unit,
        onBusy: () -> Unit = {},
        onFailure: () -> Unit,
    ) {
        val pwCopy = passwordOverride?.copyOf()
        passwordOverride?.fill('\u0000')
        val engine = ArchiveRegistry.engineFor(origin.format)
        if (engine == null || !engine.supportsWrite) {
            pwCopy?.fill('\u0000')
            onFailure()
            return
        }
        if (opJob?.isActive == true) {
            pwCopy?.fill('\u0000')
            onBusy()
            return
        }
        onStarted()
        opJob = viewModelScope.launch {
            val res = try {
                executeUpdateArchiveEntry(
                    origin = origin,
                    tempFile = tempFile,
                    passwordOverride = pwCopy,
                    refreshCurrentArchive = true,
                )
            } finally {
                pwCopy?.fill('\u0000')
            }
            when (res) {
                ArchiveUpdateResult.Success -> onSuccess()
                is ArchiveUpdateResult.PasswordRequired ->
                    onPasswordRequired(res.wrongPassword, res.mayBeCorrupt)
                ArchiveUpdateResult.Failed -> onFailure()
            }
        }
    }
    suspend fun updateArchiveEntryForExit(
        origin: ArchiveEditOrigin,
        tempFile: File,
        passwordOverride: CharArray? = null,
    ): ArchiveUpdateResult {
        val pwCopy = passwordOverride?.copyOf()
        passwordOverride?.fill('\u0000')
        val engine = ArchiveRegistry.engineFor(origin.format)
        if (engine == null || !engine.supportsWrite || opJob?.isActive == true) {
            pwCopy?.fill('\u0000')
            return ArchiveUpdateResult.Failed
        }
        val result = CompletableDeferred<ArchiveUpdateResult>()
        val job = viewModelScope.launch {
            val res = try {
                executeUpdateArchiveEntry(
                    origin = origin,
                    tempFile = tempFile,
                    passwordOverride = pwCopy,
                    refreshCurrentArchive = false,
                )
            } catch (e: CancellationException) {
                result.cancel(e)
                throw e
            } finally {
                pwCopy?.fill('\u0000')
            }
            result.complete(res)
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
        passwordOverride: CharArray?,
        refreshCurrentArchive: Boolean,
    ): ArchiveUpdateResult {
        val engine = ArchiveRegistry.engineFor(origin.format) ?: return ArchiveUpdateResult.Failed
        if (!engine.supportsWrite) return ArchiveUpdateResult.Failed
        _opActive.value = true
        _opProgress.value = ArchiveProgress(origin.normalizedEntryPath, 0, 1, 0L, 0L)
        var lastEmit = 0L
        val pwCopy = if (passwordOverride != null && passwordOverride.isNotEmpty()) {
            putPassword(origin.archiveFile, passwordOverride)
            passwordOverride.copyOf()
        } else {
            passwordFor(origin.archiveFile)?.copyOf()
        }
        return try {
            engine.updateEntry(
                archiveFile = origin.archiveFile,
                normalizedEntryPath = origin.normalizedEntryPath,
                updatedFile = tempFile,
                password = pwCopy,
                onProgress = { p ->
                    val now = SystemClock.elapsedRealtime()
                    if (lastEmit == 0L || now - lastEmit >= 100L || p.doneEntries == p.totalEntries) {
                        lastEmit = now
                        _opProgress.value = p
                    }
                },
            )
            if (refreshCurrentArchive &&
                _ui.value.archiveFile?.let { archiveKey(it) } == archiveKey(origin.archiveFile)
            ) {
                loadEntries(origin.archiveFile, origin.format, _ui.value.currentFolder)
            }
            ArchiveUpdateResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (_: ArchivePasswordRequiredException) {
            ArchiveUpdateResult.PasswordRequired(wrongPassword = false, mayBeCorrupt = false)
        } catch (e: ArchiveWrongPasswordException) {
            putPassword(origin.archiveFile, null)
            ArchiveUpdateResult.PasswordRequired(wrongPassword = true, mayBeCorrupt = e.mayBeCorrupt)
        } catch (_: Throwable) {
            ArchiveUpdateResult.Failed
        } finally {
            pwCopy?.fill('\u0000')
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
        val protectedNames = protectedPreviewDirNames(previewDir, activeArchivePathsProvider())
        previewJob = viewModelScope.launch {
            _ui.update { it.copy(previewLoading = true) }
            val pwCopy = passwordFor(file)?.copyOf()
            try {
                val sessionDir = withContext(Dispatchers.IO) {
                    prunePreviewCache(previewDir, protectedNames)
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
                    password = pwCopy,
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
                putPassword(file, null)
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
            } finally {
                pwCopy?.fill('\u0000')
            }
        }
    }
    fun submitPassword(password: String) {
        if (password.isEmpty()) return
        val file = _ui.value.archiveFile ?: return
        val pwChars = password.toCharArray()
        putPassword(file, pwChars)
        pwChars.fill('\u0000')
        val action = pendingAction
        pendingAction = null
        cancelPendingConflict()
        _ui.update { it.copy(prompt = null) }
        when (action) {
            PendingArchiveAction.ListEntries -> {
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
            null -> loadEntriesIfIdleAndEmpty()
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
        loadEntriesIfIdleAndEmpty()
    }
    private fun loadEntriesIfIdleAndEmpty() {
        val s = _ui.value
        val file = s.archiveFile ?: return
        val fmt = s.format ?: return
        if (allEntries.isEmpty() && !s.loading && !s.readError && s.prompt == null && listJob?.isActive != true && !_opActive.value) {
            loadEntries(file, fmt, s.currentFolder)
        }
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
    private fun archiveKey(file: File): String =
        try {
            file.toPath().toAbsolutePath().normalize().toString()
        } catch (_: Exception) {
            file.absolutePath
        }
    private fun passwordFor(file: File): CharArray? =
        passwordCache[archiveKey(file)]
    private fun putPassword(file: File, pw: CharArray?) {
        val key = archiveKey(file)
        if (pw == null || pw.isEmpty()) {
            passwordCache.remove(key)?.fill('\u0000')
        } else {
            val copy = pw.copyOf()
            passwordCache.put(key, copy)?.fill('\u0000')
        }
    }
    private fun clearAllPasswords() {
        for (pw in passwordCache.values) {
            pw.fill('\u0000')
        }
        passwordCache.clear()
    }
    private fun protectedPreviewDirNames(dir: File, activePaths: Set<String>): Set<String> {
        if (activePaths.isEmpty()) return emptySet()
        val dirNorm = try {
            dir.toPath().toAbsolutePath().normalize()
        } catch (_: Exception) {
            return emptySet()
        }
        val names = HashSet<String>()
        for (pathStr in activePaths) {
            val p = try {
                File(pathStr).toPath().toAbsolutePath().normalize()
            } catch (_: Exception) {
                continue
            }
            if (p.startsWith(dirNorm) && p.nameCount > dirNorm.nameCount) {
                names.add(p.getName(dirNorm.nameCount).toString())
            }
        }
        return names
    }
    private fun prunePreviewCache(dir: File, protectedNames: Set<String>) {
        val children = dir.listFiles()?.toList().orEmpty()
        val removable = if (protectedNames.isEmpty()) {
            children
        } else {
            children.filter { it.name !in protectedNames }
        }
        if (removable.size <= 6) return
        val sorted = removable.sortedBy { it.lastModified() }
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
        clearAllPasswords()
        val dir = previewDir
        Dispatchers.IO.asExecutor().execute {
            deleteQuietly(dir)
        }
    }
    private companion object {
        const val KEY_ARCHIVE_PATH = "archive_path"
        const val KEY_ALLOW_APK = "archive_allow_apk"
        const val KEY_CURRENT_FOLDER = "archive_current_folder"
        const val MAX_PASSWORD_CACHE = 16
    }
}
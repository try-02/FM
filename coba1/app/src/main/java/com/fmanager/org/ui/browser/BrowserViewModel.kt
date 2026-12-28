package com.fmanager.org.ui.browser

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fmanager.org.R
import com.fmanager.org.data.FileItem
import com.fmanager.org.data.FileOps
import com.fmanager.org.data.FileRepository
import com.fmanager.org.data.Prefs
import com.fmanager.org.data.StorageVolumeInfo
import com.fmanager.org.data.StorageVolumeLogic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Locale

/** Pesan singkat untuk snackbar. Teks diambil dari resource agar ikut bahasa perangkat. */
enum class Msg(val textRes: Int, val isPlural: Boolean = false) {
    TRASHED(R.plurals.snack_trashed, isPlural = true),
    DELETED(R.plurals.snack_deleted, isPlural = true),
    PASTED(R.string.snack_pasted),
    RENAMED(R.string.snack_renamed),
    FOLDER_CREATED(R.string.snack_folder_created),
    CANCELED(R.string.snack_canceled),
    FAILED(R.string.snack_failed),
    SELF_COPY(R.string.snack_self_copy),
    NAME_EXISTS(R.string.snack_name_exists),
    INVALID_NAME(R.string.snack_invalid_name),
    BUSY(R.string.snack_busy),
    STORAGE_REMOVED(R.string.storage_removed_fallback),
    STORAGE_INACCESSIBLE(R.string.storage_inaccessible),
}

data class Snack(val msg: Msg, val count: Int = 0, val undo: (() -> Unit)? = null)

data class Clipboard(val files: List<File>, val move: Boolean)

data class OpProgress(@param:StringRes val title: Int, val done: Long, val total: Long)

enum class DialogType { NONE, DELETE, RENAME, NEW_FOLDER }

data class BrowserUi(
    val current: File = FileRepository.storageRoot,
    val volumes: List<StorageVolumeInfo> = emptyList(),
    val items: List<FileItem> = emptyList(),
    val loading: Boolean = false,
    val readError: Boolean = false,
    val selected: Set<String> = emptySet(),
    val clipboard: Clipboard? = null,
    val dialog: DialogType = DialogType.NONE,
    val dialogTarget: File? = null,
)

class BrowserViewModel(
    private val prefs: Prefs,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val initialDir: File = savedStateHandle.get<String>(KEY_CURRENT_PATH)
        ?.takeIf { it.isNotEmpty() }
        ?.let { File(it) }
        ?: FileRepository.storageRoot

    private val _ui = MutableStateFlow(BrowserUi(current = initialDir))
    val ui: StateFlow<BrowserUi> = _ui.asStateFlow()

    // Dipisah dari BrowserUi agar pembaruan progres tidak merekomposisi seluruh BrowserScreen.
    private val _op = MutableStateFlow<OpProgress?>(null)
    val op: StateFlow<OpProgress?> = _op.asStateFlow()

    private val _opActive = MutableStateFlow(false)
    val opActive: StateFlow<Boolean> = _opActive.asStateFlow()

    // Channel menyimpan pesan jika BrowserScreen sementara tidak aktif (mis. sedang di Settings).
    private val _snack = Channel<Snack>(capacity = Channel.BUFFERED)
    val snack: Flow<Snack> = _snack.receiveAsFlow()

    private var loadJob: Job? = null
    private var opJob: Job? = null
    private var lastLocale: Locale = Locale.getDefault()

    private val rootPath: String get() = FileRepository.storageRoot.absolutePath

    init {
        // Muat ulang otomatis saat pengaturan "tampilkan file tersembunyi" berubah.
        viewModelScope.launch {
            prefs.showHidden.collect { load(_ui.value.current) }
        }
    }

    // ---------- Volume & Navigasi ----------

    fun onVolumesUpdated(volumes: List<StorageVolumeInfo>) {
        _ui.update { it.copy(volumes = volumes) }
        if (volumes.isEmpty()) return

        val curPath = _ui.value.current.absolutePath
        val trashPath = FileRepository.trashDir.absolutePath
        val insidePrimary = StorageVolumeLogic.findActiveVolume(
            curPath,
            volumes.filter { it.isPrimary },
        ) != null || curPath.startsWith(trashPath)

        if (!insidePrimary) {
            val active = StorageVolumeLogic.findActiveVolume(curPath, volumes)
            if (active == null || !active.accessible) {
                load(FileRepository.storageRoot)
                _snack.trySend(Snack(Msg.STORAGE_REMOVED))
            }
        }
    }

    fun openVolume(volume: StorageVolumeInfo) {
        if (!volume.accessible || volume.path.isEmpty()) {
            _snack.trySend(Snack(Msg.STORAGE_INACCESSIBLE))
            return
        }
        load(volume.dir)
    }

    fun refreshIfLocaleChanged(locale: Locale) {
        if (lastLocale == locale) return
        lastLocale = locale
        load(_ui.value.current)
    }

    fun load(dir: File = _ui.value.current) {
        loadJob?.cancel()
        savedStateHandle[KEY_CURRENT_PATH] = dir.absolutePath
        _ui.update { s ->
            s.copy(
                current = dir,
                loading = true,
                readError = false,
                selected = if (dir == s.current) s.selected else emptySet(),
            )
        }
        val locale = lastLocale
        loadJob = viewModelScope.launch {
            try {
                val items = FileRepository.list(dir, prefs.showHidden.value, locale)
                _ui.update { it.copy(items = items, loading = false) }
            } catch (e: IOException) {
                _ui.update { it.copy(items = emptyList(), loading = false, readError = true) }
            } catch (e: SecurityException) {
                _ui.update { it.copy(items = emptyList(), loading = false, readError = true) }
            }
        }
    }

    /** Naik satu folder di dalam volume aktif. Mengembalikan false jika sudah di akar volume. */
    fun goUp(): Boolean {
        val cur = _ui.value.current
        val activeRoot = StorageVolumeLogic.findActiveVolume(cur.absolutePath, _ui.value.volumes)?.path
            ?.takeIf { it.isNotEmpty() }
            ?: rootPath
        if (!StorageVolumeLogic.canGoUpWithinVolume(cur.absolutePath, activeRoot)) {
            return false
        }
        cur.parentFile?.let { load(it) }
        return true
    }

    // ---------- Seleksi ----------

    fun toggleSelect(item: FileItem) {
        _ui.update { s ->
            val set = s.selected.toMutableSet()
            if (!set.add(item.path)) set.remove(item.path)
            s.copy(selected = set)
        }
    }

    fun selectAll() = _ui.update { s -> s.copy(selected = s.items.map { it.path }.toSet()) }

    fun clearSelection() = _ui.update { it.copy(selected = emptySet()) }

    private fun selectedFiles(): List<File> = _ui.value.selected.map { File(it) }

    // ---------- Salin, pindah, tempel ----------

    fun copySelection(move: Boolean) {
        val files = selectedFiles()
        if (files.isEmpty()) return
        _ui.update { it.copy(clipboard = Clipboard(files, move), selected = emptySet()) }
    }

    fun clearClipboard() = _ui.update { it.copy(clipboard = null) }

    fun paste() {
        if (isBusy()) return
        val cb = _ui.value.clipboard ?: return
        val dstDir = _ui.value.current
        var processed = 0
        runOp(
            title = if (cb.move) R.string.op_moving else R.string.op_copying,
            sources = cb.files,
            validate = {
                // Validasi di thread IO agar tidak memblokir main thread.
                val dstCanon = dstDir.canonicalPath
                val invalid = cb.files.any { src ->
                    if (!Files.isDirectory(src.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                        false
                    } else {
                        val srcCanon = src.canonicalPath
                        dstCanon == srcCanon || dstCanon.startsWith(srcCanon + File.separator)
                    }
                }
                if (invalid) Msg.SELF_COPY else null
            },
            onAccepted = {
                _ui.update { s -> if (s.clipboard === cb) s.copy(clipboard = null) else s }
            },
            work = { report ->
                for (src in cb.files) {
                    if (cb.move && src.parentFile?.absolutePath == dstDir.absolutePath) continue
                    val dst = FileOps.uniqueTarget(dstDir, src.name)
                    if (cb.move) FileOps.move(src, dst, report) else FileOps.copyTree(src, dst, report)
                    processed++
                }
            },
            onDone = {
                if (processed > 0) {
                    _snack.trySend(Snack(Msg.PASTED))
                }
            },
        )
    }

    // ---------- Hapus ----------

    fun deleteSelected(permanent: Boolean) {
        if (isBusy()) return
        val files = selectedFiles()
        if (files.isEmpty()) return
        val trashPath = FileRepository.trashDir.toPath().toAbsolutePath().normalize()
        if (!permanent && files.any { it.toPath().toAbsolutePath().normalize().startsWith(trashPath) }) {
            setDialog(DialogType.NONE)
            _snack.trySend(Snack(Msg.FAILED))
            return
        }
        setDialog(DialogType.NONE)
        clearSelection()
        if (permanent) {
            runOp(
                title = R.string.op_deleting,
                sources = files,
                work = { report ->
                    for (f in files) {
                        FileOps.deleteTree(f, report)
                    }
                },
                onDone = { _snack.trySend(Snack(Msg.DELETED, files.size)) },
            )
        } else {
            val trash = FileRepository.trashDir
            val moved = mutableListOf<Pair<File, File>>() // (asal, lokasi di sampah)
            runOp(
                title = R.string.op_trashing,
                sources = files,
                work = { report ->
                    if (!trash.isDirectory && !trash.mkdirs()) {
                        throw IOException("Cannot create trash directory")
                    }
                    for (f in files) {
                        val dst = FileOps.uniqueTarget(trash, buildTrashName(f.name))
                        FileOps.move(f, dst, report)
                        moved += f to dst
                    }
                },
                onDone = {
                    val pairs = moved.toList()
                    _snack.trySend(Snack(Msg.TRASHED, pairs.size, undo = { restoreFromTrash(pairs) }))
                },
                onCanceled = {
                    if (moved.isNotEmpty()) {
                        val pairs = moved.toList()
                        _snack.trySend(Snack(Msg.TRASHED, pairs.size, undo = { restoreFromTrash(pairs) }))
                    } else {
                        _snack.trySend(Snack(Msg.CANCELED))
                    }
                },
            )
        }
    }

    private fun restoreFromTrash(pairs: List<Pair<File, File>>) {
        var restored = 0
        runOp(
            title = R.string.op_moving,
            sources = pairs.map { it.second },
            work = { report ->
                for ((original, trashed) in pairs) {
                    if (!trashed.exists()) continue
                    val parent = original.parentFile ?: continue
                    if (!parent.isDirectory && !parent.mkdirs()) {
                        throw IOException("Cannot recreate parent directory: $parent")
                    }
                    FileOps.move(trashed, FileOps.uniqueTarget(parent, original.name), report)
                    restored++
                }
            },
            onDone = {
                if (restored > 0) {
                    _snack.trySend(Snack(Msg.PASTED))
                }
            },
        )
    }

    // ---------- Ganti nama & folder baru ----------

    fun rename(target: File, newName: String) {
        setDialog(DialogType.NONE)
        if (isBusy()) return
        val name = newName.trim()
        val parent = target.parentFile ?: return
        if (name.isEmpty() || name == target.name) return
        if (!isValidEntryName(name)) {
            _snack.trySend(Snack(Msg.INVALID_NAME))
            return
        }
        val dir = _ui.value.current
        opJob = viewModelScope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    val dst = File(parent, name)
                    val dstPath = dst.toPath()
                    if (Files.exists(dstPath, LinkOption.NOFOLLOW_LINKS)) {
                        val targetPath = target.toPath()
                        val sameFile = !Files.isSymbolicLink(dstPath) &&
                            !Files.isSymbolicLink(targetPath) &&
                            try {
                                Files.isSameFile(targetPath, dstPath)
                            } catch (_: IOException) {
                                false
                            }
                        if (!sameFile) {
                            return@withContext Msg.NAME_EXISTS
                        }
                    }
                    if (target.renameTo(dst)) Msg.RENAMED else Msg.FAILED
                }
                _snack.trySend(Snack(outcome))
                if (outcome == Msg.RENAMED && _ui.value.current == dir) {
                    clearSelection()
                    load(dir)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _snack.trySend(Snack(Msg.FAILED))
            } catch (_: SecurityException) {
                _snack.trySend(Snack(Msg.FAILED))
            }
        }
    }

    fun createFolder(name: String) {
        setDialog(DialogType.NONE)
        if (isBusy()) return
        val folderName = name.trim()
        if (folderName.isEmpty()) return
        if (!isValidEntryName(folderName)) {
            _snack.trySend(Snack(Msg.INVALID_NAME))
            return
        }
        val dir = _ui.value.current
        opJob = viewModelScope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    val target = File(dir, folderName)
                    try {
                        Files.createDirectory(target.toPath())
                        Msg.FOLDER_CREATED
                    } catch (_: FileAlreadyExistsException) {
                        Msg.NAME_EXISTS
                    }
                }
                _snack.trySend(Snack(outcome))
                if (outcome == Msg.FOLDER_CREATED && _ui.value.current == dir) {
                    load(dir)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _snack.trySend(Snack(Msg.FAILED))
            } catch (_: SecurityException) {
                _snack.trySend(Snack(Msg.FAILED))
            }
        }
    }

    // ---------- Dialog & operasi latar ----------

    fun setDialog(type: DialogType, target: File? = null) =
        _ui.update { it.copy(dialog = type, dialogTarget = target) }

    fun cancelOperation() {
        opJob?.cancel()
    }

    private fun isBusy(): Boolean {
        if (opJob?.isActive == true) {
            _snack.trySend(Snack(Msg.BUSY))
            return true
        }
        return false
    }

    private fun isValidEntryName(name: String): Boolean =
        name.isNotEmpty() &&
            name != "." &&
            name != ".." &&
            '/' !in name &&
            '\u0000' !in name

    private fun buildTrashName(originalName: String): String {
        val prefix = "${System.currentTimeMillis()}_"
        val maxBytes = 240
        val candidate = prefix + originalName
        if (candidate.toByteArray(Charsets.UTF_8).size <= maxBytes) return candidate

        val prefixBytes = prefix.toByteArray(Charsets.UTF_8).size
        val dot = originalName.lastIndexOf('.').takeIf { it > 0 } ?: originalName.length
        val base = originalName.substring(0, dot)
        val ext = originalName.substring(dot)
        val extBytes = ext.toByteArray(Charsets.UTF_8).size
        val allowedBaseBytes = maxBytes - prefixBytes - extBytes
        return if (allowedBaseBytes >= 16) {
            prefix + truncateUtf8(base, allowedBaseBytes) + ext
        } else {
            prefix + truncateUtf8(originalName, (maxBytes - prefixBytes).coerceAtLeast(1))
        }
    }

    private fun truncateUtf8(text: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        val sb = StringBuilder()
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val chCount = Character.charCount(cp)
            val cpBytes = text.substring(i, i + chCount).toByteArray(Charsets.UTF_8).size
            if (bytes + cpBytes > maxBytes) break
            sb.appendCodePoint(cp)
            bytes += cpBytes
            i += chCount
        }
        return sb.toString()
    }

    private fun runOp(
        @StringRes title: Int,
        sources: List<File>,
        validate: (suspend () -> Msg?)? = null,
        onAccepted: (() -> Unit)? = null,
        work: suspend ((Long) -> Unit) -> Unit,
        onDone: () -> Unit,
        onCanceled: (() -> Unit)? = null,
    ) {
        if (isBusy()) return
        opJob = viewModelScope.launch {
            var accepted = false
            try {
                if (validate != null) {
                    val errorMsg = withContext(Dispatchers.IO) { validate() }
                    if (errorMsg != null) {
                        _snack.trySend(Snack(errorMsg))
                        return@launch
                    }
                }
                accepted = true
                onAccepted?.invoke()
                val total = withContext(Dispatchers.IO) { sources.sumOf { FileOps.sizeOf(it) } }
                _opActive.value = true
                _op.value = OpProgress(title, 0L, total)
                var done = 0L
                var lastEmit = 0L
                withContext(Dispatchers.IO) {
                    work { n ->
                        done += n
                        val now = SystemClock.elapsedRealtime()
                        if (lastEmit == 0L || now - lastEmit >= 100) {
                            lastEmit = now
                            val snapshot = done
                            _op.update { it?.copy(done = snapshot) }
                        }
                    }
                }
                onDone()
            } catch (e: CancellationException) {
                if (onCanceled != null) {
                    onCanceled()
                } else {
                    _snack.trySend(Snack(Msg.CANCELED))
                }
                throw e
            } catch (e: Exception) {
                _snack.trySend(Snack(Msg.FAILED))
            } finally {
                _op.value = null
                _opActive.value = false
                if (accepted) {
                    load(_ui.value.current)
                }
            }
        }
    }

    private companion object {
        const val KEY_CURRENT_PATH = "current_path"
    }
}
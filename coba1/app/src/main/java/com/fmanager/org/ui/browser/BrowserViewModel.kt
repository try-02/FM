package com.fmanager.org.ui.browser

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fmanager.org.R
import com.fmanager.org.data.FileItem
import com.fmanager.org.data.FileOps
import com.fmanager.org.data.FileRepository
import com.fmanager.org.data.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Pesan singkat untuk snackbar. Teks diambil dari resource agar ikut bahasa perangkat. */
enum class Msg(@param:StringRes val textRes: Int) {
    TRASHED(R.string.snack_trashed),
    DELETED(R.string.snack_deleted),
    PASTED(R.string.snack_pasted),
    RENAMED(R.string.snack_renamed),
    FOLDER_CREATED(R.string.snack_folder_created),
    CANCELED(R.string.snack_canceled),
    FAILED(R.string.snack_failed),
    SELF_COPY(R.string.snack_self_copy),
    NAME_EXISTS(R.string.snack_name_exists),
    BUSY(R.string.snack_busy),
}

data class Snack(val msg: Msg, val count: Int = 0, val undo: (() -> Unit)? = null)

data class Clipboard(val files: List<File>, val move: Boolean)

data class OpProgress(@param:StringRes val title: Int, val done: Long, val total: Long)

enum class DialogType { NONE, DELETE, RENAME, NEW_FOLDER }

data class BrowserUi(
    val current: File = FileRepository.storageRoot,
    val items: List<FileItem> = emptyList(),
    val loading: Boolean = false,
    val readError: Boolean = false,
    val selected: Set<String> = emptySet(),
    val clipboard: Clipboard? = null,
    val op: OpProgress? = null,
    val dialog: DialogType = DialogType.NONE,
    val dialogTarget: File? = null,
)

class BrowserViewModel(private val prefs: Prefs) : ViewModel() {

    private val _ui = MutableStateFlow(BrowserUi())
    val ui: StateFlow<BrowserUi> = _ui.asStateFlow()

    private val _snack = MutableSharedFlow<Snack>(extraBufferCapacity = 8)
    val snack: SharedFlow<Snack> = _snack.asSharedFlow()

    private var loadJob: Job? = null
    private var opJob: Job? = null

    private val rootPath: String get() = FileRepository.storageRoot.absolutePath

    init {
        // Muat ulang otomatis saat pengaturan "tampilkan file tersembunyi" berubah.
        viewModelScope.launch {
            prefs.showHidden.collect { load(_ui.value.current) }
        }
    }

    // ---------- Navigasi ----------

    fun load(dir: File = _ui.value.current) {
        loadJob?.cancel()
        _ui.update { s ->
            s.copy(
                current = dir,
                loading = true,
                readError = false,
                selected = if (dir == s.current) s.selected else emptySet(),
            )
        }
        loadJob = viewModelScope.launch {
            try {
                val items = FileRepository.list(dir, prefs.showHidden.value)
                _ui.update { it.copy(items = items, loading = false) }
            } catch (e: IOException) {
                _ui.update { it.copy(items = emptyList(), loading = false, readError = true) }
            }
        }
    }

    /** Naik satu folder. Mengembalikan false jika sudah di akar. */
    fun goUp(): Boolean {
        val cur = _ui.value.current
        if (cur.absolutePath == rootPath) return false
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
        val cb = _ui.value.clipboard ?: return
        val dstDir = _ui.value.current
        val dstCanon = dstDir.canonicalPath
        // Cegah menyalin folder ke dalam dirinya sendiri (akan berulang tanpa henti)
        val invalid = cb.files.any { src ->
            src.isDirectory && (dstCanon == src.canonicalPath || dstCanon.startsWith(src.canonicalPath + File.separator))
        }
        if (invalid) {
            _snack.tryEmit(Snack(Msg.SELF_COPY))
            return
        }
        _ui.update { it.copy(clipboard = null) }
        runOp(
            title = if (cb.move) R.string.op_moving else R.string.op_copying,
            sources = cb.files,
            work = { report ->
                for (src in cb.files) {
                    if (cb.move && src.parentFile?.absolutePath == dstDir.absolutePath) continue
                    val dst = FileOps.uniqueTarget(dstDir, src.name)
                    if (cb.move) FileOps.move(src, dst, report) else FileOps.copyTree(src, dst, report)
                }
            },
            onDone = { _snack.tryEmit(Snack(Msg.PASTED)) },
        )
    }

    // ---------- Hapus ----------

    fun deleteSelected(permanent: Boolean) {
        val files = selectedFiles()
        if (files.isEmpty()) return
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
                onDone = { _snack.tryEmit(Snack(Msg.DELETED, files.size)) },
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
                        val dst = FileOps.uniqueTarget(trash, "${System.currentTimeMillis()}_${f.name}")
                        FileOps.move(f, dst, report)
                        moved += f to dst
                    }
                },
                onDone = {
                    val pairs = moved.toList()
                    _snack.tryEmit(Snack(Msg.TRASHED, pairs.size, undo = { restoreFromTrash(pairs) }))
                },
            )
        }
    }

    private fun restoreFromTrash(pairs: List<Pair<File, File>>) {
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
                }
            },
            onDone = { _snack.tryEmit(Snack(Msg.PASTED)) },
        )
    }

    // ---------- Ganti nama & folder baru ----------

    fun rename(target: File, newName: String) {
        setDialog(DialogType.NONE)
        val name = newName.trim()
        val parent = target.parentFile ?: return
        if (name.isEmpty() || name == target.name) return
        val dst = File(parent, name)
        if (dst.exists()) {
            _snack.tryEmit(Snack(Msg.NAME_EXISTS))
            return
        }
        clearSelection()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { target.renameTo(dst) }
            if (ok) {
                _snack.tryEmit(Snack(Msg.RENAMED))
                load(_ui.value.current)
            } else {
                _snack.tryEmit(Snack(Msg.FAILED))
            }
        }
    }

    fun createFolder(name: String) {
        setDialog(DialogType.NONE)
        val folderName = name.trim()
        if (folderName.isEmpty()) return
        val dir = _ui.value.current
        val target = File(dir, folderName)
        if (target.exists()) {
            _snack.tryEmit(Snack(Msg.NAME_EXISTS))
            return
        }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { target.mkdir() }
            if (ok) {
                _snack.tryEmit(Snack(Msg.FOLDER_CREATED))
                load(dir)
            } else {
                _snack.tryEmit(Snack(Msg.FAILED))
            }
        }
    }

    // ---------- Dialog & operasi latar ----------

    fun setDialog(type: DialogType, target: File? = null) =
        _ui.update { it.copy(dialog = type, dialogTarget = target) }

    fun cancelOperation() {
        opJob?.cancel()
    }

    /**
     * Menjalankan pekerjaan file di thread IO dengan progres yang dibatasi (maks. 10 kali per detik)
     * agar UI tidak dibanjiri pembaruan saat menyalin file besar.
     */
    private fun runOp(
        @StringRes title: Int,
        sources: List<File>,
        work: suspend ((Long) -> Unit) -> Unit,
        onDone: () -> Unit,
    ) {
        if (opJob?.isActive == true) {
            _snack.tryEmit(Snack(Msg.BUSY))
            return
        }
        opJob = viewModelScope.launch {
            try {
                val total = withContext(Dispatchers.IO) { sources.sumOf { FileOps.sizeOf(it) } }
                _ui.update { it.copy(op = OpProgress(title, 0L, total)) }
                var done = 0L
                var lastEmit = 0L
                withContext(Dispatchers.IO) {
                    work { n ->
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 100) {
                            lastEmit = now
                            val snapshot = done
                            _ui.update { s -> s.copy(op = s.op?.copy(done = snapshot)) }
                        }
                    }
                }
                onDone()
            } catch (e: CancellationException) {
                _snack.tryEmit(Snack(Msg.CANCELED))
                throw e
            } catch (e: Exception) {
                _snack.tryEmit(Snack(Msg.FAILED))
            } finally {
                _ui.update { it.copy(op = null) }
                load(_ui.value.current)
            }
        }
    }
}
package com.fmanager.org.ui.browser

import android.os.SystemClock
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
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Locale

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
    INVALID_NAME(R.string.snack_invalid_name),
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
    val dialog: DialogType = DialogType.NONE,
    val dialogTarget: File? = null,
)

class BrowserViewModel(private val prefs: Prefs) : ViewModel() {

    private val _ui = MutableStateFlow(BrowserUi())
    val ui: StateFlow<BrowserUi> = _ui.asStateFlow()

    // Dipisah dari BrowserUi agar pembaruan progres tidak merekomposisi seluruh BrowserScreen.
    private val _op = MutableStateFlow<OpProgress?>(null)
    val op: StateFlow<OpProgress?> = _op.asStateFlow()

    private val _opActive = MutableStateFlow(false)
    val opActive: StateFlow<Boolean> = _opActive.asStateFlow()

    private val _snack = MutableSharedFlow<Snack>(extraBufferCapacity = 8)
    val snack: SharedFlow<Snack> = _snack.asSharedFlow()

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

    // ---------- Navigasi ----------

    fun refreshIfLocaleChanged(locale: Locale) {
        if (lastLocale == locale) return
        lastLocale = locale
        load(_ui.value.current)
    }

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
        if (isBusy()) return
        val cb = _ui.value.clipboard ?: return
        val dstDir = _ui.value.current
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
                }
            },
            onDone = { _snack.tryEmit(Snack(Msg.PASTED)) },
        )
    }

    // ---------- Hapus ----------

    fun deleteSelected(permanent: Boolean) {
        if (isBusy()) return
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
        if (isBusy()) return
        val name = newName.trim()
        val parent = target.parentFile ?: return
        if (name.isEmpty() || name == target.name) return
        if (!isValidEntryName(name)) {
            _snack.tryEmit(Snack(Msg.INVALID_NAME))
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
                _snack.tryEmit(Snack(outcome))
                if (outcome == Msg.RENAMED && _ui.value.current == dir) {
                    clearSelection()
                    load(dir)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _snack.tryEmit(Snack(Msg.FAILED))
            } catch (_: SecurityException) {
                _snack.tryEmit(Snack(Msg.FAILED))
            }
        }
    }

    fun createFolder(name: String) {
        setDialog(DialogType.NONE)
        if (isBusy()) return
        val folderName = name.trim()
        if (folderName.isEmpty()) return
        if (!isValidEntryName(folderName)) {
            _snack.tryEmit(Snack(Msg.INVALID_NAME))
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
                _snack.tryEmit(Snack(outcome))
                if (outcome == Msg.FOLDER_CREATED && _ui.value.current == dir) {
                    load(dir)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _snack.tryEmit(Snack(Msg.FAILED))
            } catch (_: SecurityException) {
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

    private fun isBusy(): Boolean {
        if (opJob?.isActive == true) {
            _snack.tryEmit(Snack(Msg.BUSY))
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

    /**
     * Menjalankan pekerjaan file di thread IO dengan progres yang dibatasi (maks. 10 kali per detik)
     * agar UI tidak dibanjiri pembaruan saat menyalin file besar.
     */
    private fun runOp(
        @StringRes title: Int,
        sources: List<File>,
        validate: (suspend () -> Msg?)? = null,
        onAccepted: (() -> Unit)? = null,
        work: suspend ((Long) -> Unit) -> Unit,
        onDone: () -> Unit,
    ) {
        if (isBusy()) return
        opJob = viewModelScope.launch {
            var accepted = false
            try {
                if (validate != null) {
                    val errorMsg = withContext(Dispatchers.IO) { validate() }
                    if (errorMsg != null) {
                        _snack.tryEmit(Snack(errorMsg))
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
                _snack.tryEmit(Snack(Msg.CANCELED))
                throw e
            } catch (e: Exception) {
                _snack.tryEmit(Snack(Msg.FAILED))
            } finally {
                _op.value = null
                _opActive.value = false
                if (accepted) {
                    load(_ui.value.current)
                }
            }
        }
    }
}
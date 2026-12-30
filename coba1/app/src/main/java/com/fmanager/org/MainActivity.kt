package com.fmanager.org

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fmanager.org.data.AppContainer
import com.fmanager.org.data.StorageVolumeRepository
import com.fmanager.org.data.TextFileRepository
import com.fmanager.org.data.ThemeMode
import com.fmanager.org.diag.Diagnostics
import com.fmanager.org.ui.archive.ArchivePasswordDialog
import com.fmanager.org.ui.archive.ArchiveScreen
import com.fmanager.org.ui.archive.ArchiveUpdateResult
import com.fmanager.org.ui.archive.ArchiveViewModel
import com.fmanager.org.ui.browser.BrowserScreen
import com.fmanager.org.ui.browser.BrowserViewModel
import com.fmanager.org.ui.diag.LogViewerDialog
import com.fmanager.org.ui.editor.EditorPrompt
import com.fmanager.org.ui.editor.EditorScreen
import com.fmanager.org.ui.editor.EditorViewModel
import com.fmanager.org.ui.hex.HexScreen
import com.fmanager.org.ui.hex.HexViewModel
import com.fmanager.org.ui.permission.PermissionGate
import com.fmanager.org.ui.search.SearchScreen
import com.fmanager.org.ui.search.SearchViewModel
import com.fmanager.org.ui.settings.SettingsScreen
import com.fmanager.org.ui.theme.FileManagerTheme
import com.fmanager.org.util.formatSize
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private val container by lazy { (application as FileManagerApp).container }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val prefs = container.prefs
            val theme by prefs.theme.collectAsStateWithLifecycle()
            val dynamic by prefs.dynamicColor.collectAsStateWithLifecycle()
            val amoled by prefs.amoled.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val dark = when (theme) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            DisposableEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            FileManagerTheme(themeMode = theme, dynamicColor = dynamic, amoled = amoled) {
                AppRoot(container)
            }
        }
    }
}

private enum class Screen { BROWSER, SEARCH, EDITOR, HEX, ARCHIVE, SETTINGS }

@Composable
private fun AppRoot(container: AppContainer) {
    val prefs = container.prefs
    var screen by rememberSaveable { mutableStateOf(Screen.BROWSER) }
    val context = LocalContext.current
    val appContext = context.applicationContext
    val activity = remember(context) { context.findActivity() }
    val resources by rememberUpdatedState(LocalResources.current)
    val locale = LocalLocale.current.platformLocale
    val scope = rememberCoroutineScope()
    var crashDismissed by rememberSaveable { mutableStateOf(false) }
    var pendingCrash by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(crashDismissed) {
        if (!crashDismissed) {
            pendingCrash = Diagnostics.readCrashLog(appContext)
        }
    }

    PermissionGate {
        val storageRepo = remember(appContext) { StorageVolumeRepository(appContext) }
        val browserVm: BrowserViewModel = viewModel(
            factory = viewModelFactory {
                initializer { BrowserViewModel(prefs, createSavedStateHandle()) }
            },
        )
        val searchVm: SearchViewModel = viewModel(
            factory = viewModelFactory {
                initializer { SearchViewModel(prefs, createSavedStateHandle()) }
            },
        )
        val editorVm: EditorViewModel = viewModel(
            factory = viewModelFactory {
                initializer { EditorViewModel(container.sessionStore) }
            },
        )
        val hexVm: HexViewModel = viewModel(
            factory = viewModelFactory {
                initializer { HexViewModel(prefs, createSavedStateHandle()) }
            },
        )
        val archiveVm: ArchiveViewModel = viewModel(
            factory = viewModelFactory {
                initializer {
                    ArchiveViewModel(
                        previewDir = File(appContext.cacheDir, "archive_preview"),
                        savedStateHandle = createSavedStateHandle(),
                        activeArchivePathsProvider = { editorVm.activeArchivePreviewPaths() },
                    )
                }
            },
        )

        LaunchedEffect(storageRepo, locale) {
            storageRepo.observeVolumes(locale).collect { vols ->
                browserVm.onVolumesUpdated(vols)
            }
        }

        val editorUi by editorVm.ui.collectAsStateWithLifecycle()
        val resumeSummary by editorVm.resumeSummary.collectAsStateWithLifecycle()
        val editorSnackbar = remember { SnackbarHostState() }

        LaunchedEffect(Unit) {
            editorVm.snack.collect { msg ->
                val text = if (msg.isPlural) {
                    resources.getQuantityString(msg.textRes, msg.count, msg.count)
                } else {
                    resources.getString(msg.textRes)
                }
                if (screen == Screen.EDITOR) {
                    editorSnackbar.showSnackbar(
                        message = text,
                        duration = SnackbarDuration.Short,
                    )
                } else {
                    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
                }
            }
        }
        
        LaunchedEffect(Unit) {
            editorVm.navigateBackToBrowser.collect {
                if (screen == Screen.EDITOR) {
                    screen = Screen.BROWSER
                }
            }
        }

        BackHandler(enabled = editorUi.saving && screen == Screen.BROWSER) {
        }
        BackHandler(enabled = !editorUi.saving && screen == Screen.BROWSER && editorUi.tabs.isNotEmpty()) {
            editorVm.requestExitApp { activity?.finish() }
        }

        when (screen) {
            Screen.BROWSER -> BrowserScreen(
                vm = browserVm,
                editorTabs = editorUi.tabs,
                activeEditorTabIndex = editorUi.activeTabIndex,
                resumeSummary = resumeSummary,
                onOpenSearch = { currentDir ->
                    searchVm.prepareForFolder(currentDir)
                    screen = Screen.SEARCH
                },
                onOpenEditor = { screen = Screen.EDITOR },
                onOpenEditorTab = { index ->
                    editorVm.selectTab(index)
                    screen = Screen.EDITOR
                },
                onOpenFileInEditor = { file ->
                    editorVm.openFile(file) { screen = Screen.EDITOR }
                },
                onOpenFileInHex = { file ->
                    hexVm.openFile(file)
                    screen = Screen.HEX
                },
                onOpenFileInArchive = { file, allowApk ->
                    archiveVm.openArchive(file, allowApk = allowApk)
                    screen = Screen.ARCHIVE
                },
                onExtractArchive = { file, allowApk ->
                    archiveVm.openArchiveAndExtract(file, allowApk = allowApk)
                    screen = Screen.ARCHIVE
                },
                onOpenSettings = { screen = Screen.SETTINGS },
                onRequestExit = { editorVm.requestExitApp { activity?.finish() } },
            )
            Screen.SEARCH -> SearchScreen(
                vm = searchVm,
                onOpenFolder = { dir ->
                    browserVm.load(dir)
                    screen = Screen.BROWSER
                },
                onOpenFileInEditor = { file ->
                    editorVm.openFile(file) { screen = Screen.EDITOR }
                },
                onOpenFileInHex = { file ->
                    hexVm.openFile(file)
                    screen = Screen.HEX
                },
                onOpenFileInArchive = { file, allowApk ->
                    archiveVm.openArchive(file, allowApk = allowApk)
                    screen = Screen.ARCHIVE
                },
                onBack = { screen = Screen.BROWSER },
            )
            Screen.EDITOR -> EditorScreen(
                vm = editorVm,
                snackbarHostState = editorSnackbar,
                onBackToBrowser = { screen = Screen.BROWSER },
            )
            Screen.HEX -> HexScreen(
                vm = hexVm,
                onBack = { screen = Screen.BROWSER },
            )
            Screen.ARCHIVE -> ArchiveScreen(
                vm = archiveVm,
                onOpenPreviewText = { previewFile, origin ->
                    editorVm.openFile(previewFile, archiveOrigin = origin) { screen = Screen.EDITOR }
                },
                onOpenPreviewHex = { previewFile ->
                    hexVm.openFile(previewFile)
                    screen = Screen.HEX
                },
                onExtractionCompleted = { browserVm.load() },
                onBack = { screen = Screen.BROWSER },
            )
            Screen.SETTINGS -> SettingsScreen(
                prefs = prefs,
                onBack = { screen = Screen.BROWSER },
            )
        }

        val runExitSave: () -> Unit = {
            editorVm.confirmExitSaveAndClose(
                onUpdateArchive = { origin, tempFile ->
                    val res = archiveVm.updateArchiveEntryForExit(origin, tempFile)
                    if (res == ArchiveUpdateResult.Success) browserVm.load()
                    res
                },
                onExitApproved = { activity?.finish() },
            )
        }

        editorUi.prompt?.let { prompt ->
            EditorPromptDialog(
                prompt = prompt,
                onOpenBinaryReadOnly = { file, forcePaged ->
                    editorVm.openBinaryReadOnly(file, forcePaged) { screen = Screen.EDITOR }
                },
                onOpenInHex = { file ->
                    editorVm.dismissPrompt()
                    hexVm.openFile(file)
                    screen = Screen.HEX
                },
                onCloseTabSave = { tabId, returnToBrowser ->
                    editorVm.confirmCloseTabSave(tabId, returnToBrowser)
                },
                onCloseTabDiscard = { tabId, returnToBrowser ->
                    editorVm.confirmCloseTabDiscard(tabId, returnToBrowser)
                },
                onConfirmArchiveUpdate = { req ->
                    archiveVm.updateArchiveEntry(
                        origin = req.origin,
                        tempFile = req.tempFile,
                        onStarted = editorVm::markArchiveUpdateStarted,
                        onSuccess = {
                            editorVm.markArchiveUpdateSuccess(req.tabId, req.closeAfter, req.returnToBrowser)
                            browserVm.load()
                        },
                        onPasswordRequired = { wrong, corrupt ->
                            editorVm.markArchiveUpdatePasswordRequired(
                                tabId = req.tabId,
                                entryName = req.entryName,
                                tempFile = req.tempFile,
                                origin = req.origin,
                                closeAfter = req.closeAfter,
                                exitAfter = false,
                                wrongPassword = wrong,
                                mayBeCorrupt = corrupt,
                                returnToBrowser = req.returnToBrowser,
                            )
                        },
                        onBusy = editorVm::markArchiveUpdateBusy,
                        onFailure = editorVm::markArchiveUpdateFailed,
                    )
                },
                onConfirmArchiveUpdatePassword = { req, password ->
                    val pwChars = password.toCharArray()
                    archiveVm.updateArchiveEntry(
                        origin = req.origin,
                        tempFile = req.tempFile,
                        passwordOverride = pwChars,
                        onStarted = editorVm::markArchiveUpdateStarted,
                        onSuccess = {
                            editorVm.markArchiveUpdateSuccess(req.tabId, req.closeAfter, req.returnToBrowser)
                            browserVm.load()
                            if (req.exitAfter) {
                                runExitSave()
                            }
                        },
                        onPasswordRequired = { wrong, corrupt ->
                            editorVm.markArchiveUpdatePasswordRequired(
                                tabId = req.tabId,
                                entryName = req.entryName,
                                tempFile = req.tempFile,
                                origin = req.origin,
                                closeAfter = req.closeAfter,
                                exitAfter = req.exitAfter,
                                wrongPassword = wrong,
                                mayBeCorrupt = corrupt,
                            )
                        },
                        onBusy = editorVm::markArchiveUpdateBusy,
                        onFailure = editorVm::markArchiveUpdateFailed,
                    )
                },
                onConfirmArchiveTempOnly = editorVm::confirmArchiveTempOnly,
                onExitSaveAndClose = runExitSave,
                onExitDiscardAndClose = {
                    editorVm.confirmExitDiscardAndClose { activity?.finish() }
                },
                onDismiss = editorVm::dismissPrompt,
            )
        }

        editorUi.savingStatusRes?.let { statusRes ->
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(statusRes)) },
                text = { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) },
                confirmButton = {},
            )
        }
    }

    pendingCrash?.let { trace ->
        LogViewerDialog(
            title = stringResource(R.string.diag_crash_title),
            content = trace,
            onDismiss = {
                crashDismissed = true
                pendingCrash = null
            },
            onClear = {
                crashDismissed = true
                pendingCrash = null
                scope.launch { Diagnostics.clearCrashLog(appContext) }
            },
        )
    }
}

@Composable
private fun EditorPromptDialog(
    prompt: EditorPrompt,
    onOpenBinaryReadOnly: (File, Boolean) -> Unit,
    onOpenInHex: (File) -> Unit,
    onCloseTabSave: (String, Boolean) -> Unit,
    onCloseTabDiscard: (String, Boolean) -> Unit,
    onConfirmArchiveUpdate: (EditorPrompt.UpdateArchiveConfirm) -> Unit,
    onConfirmArchiveUpdatePassword: (EditorPrompt.ArchiveUpdatePasswordConfirm, String) -> Unit,
    onConfirmArchiveTempOnly: (String, Boolean, Boolean) -> Unit,
    onExitSaveAndClose: () -> Unit,
    onExitDiscardAndClose: () -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    when (prompt) {
        is EditorPrompt.BinaryFileConfirm -> {
            val sizeLabel = remember(prompt.sizeBytes, locale) {
                formatSize(prompt.sizeBytes, locale)
            }
            val allowFull = prompt.sizeBytes <= TextFileRepository.HARD_FULL_EDITOR_LIMIT_BYTES
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.editor_binary_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(
                                R.string.editor_binary_text,
                                prompt.file.name,
                                sizeLabel,
                            ),
                        )
                        Spacer(Modifier.height(4.dp))
                        TextButton(
                            onClick = { onOpenInHex(prompt.file) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.action_open_hex),
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Start,
                            )
                        }
                        if (allowFull) {
                            TextButton(
                                onClick = { onOpenBinaryReadOnly(prompt.file, false) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(R.string.editor_open_readonly),
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = TextAlign.Start,
                                )
                            }
                        }
                        TextButton(
                            onClick = { onOpenBinaryReadOnly(prompt.file, true) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.editor_open_paged),
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Start,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
        is EditorPrompt.CloseTabConfirm -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.editor_unsaved_title)) },
            text = {
                Text(stringResource(R.string.editor_unsaved_tab_text, prompt.fileName))
            },
            confirmButton = {
                TextButton(onClick = { onCloseTabSave(prompt.tabId, prompt.returnToBrowser) }) {
                    Text(stringResource(R.string.editor_save_and_close))
                }
            },
            dismissButton = {
                RowDismissButtons(
                    cancelLabel = stringResource(R.string.action_cancel),
                    discardLabel = stringResource(R.string.editor_discard_and_close),
                    onCancel = onDismiss,
                    onDiscard = { onCloseTabDiscard(prompt.tabId, prompt.returnToBrowser) },
                )
            },
        )
        is EditorPrompt.UpdateArchiveConfirm -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.archive_update_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(
                            R.string.archive_update_text,
                            prompt.entryName,
                            prompt.origin.archiveFile.name,
                        ),
                    )
                    if (prompt.origin.isApk) {
                        Text(
                            text = stringResource(R.string.archive_update_apk_warning),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = { onConfirmArchiveUpdate(prompt) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.archive_update_confirm),
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start,
                        )
                    }
                    TextButton(
                        onClick = { onConfirmArchiveTempOnly(prompt.tabId, prompt.closeAfter, prompt.returnToBrowser) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.archive_update_skip),
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
        is EditorPrompt.ArchiveUpdatePasswordConfirm -> ArchivePasswordDialog(
            wrongPassword = prompt.wrongPassword,
            mayBeCorrupt = prompt.mayBeCorrupt,
            onConfirm = { pw -> onConfirmArchiveUpdatePassword(prompt, pw) },
            onDismiss = onDismiss,
        )
        is EditorPrompt.ExitAppConfirm -> {
            val hasDirty = prompt.dirtyNames.isNotEmpty()
            AlertDialog(
                onDismissRequest = onDismiss,
                title = {
                    Text(
                        stringResource(
                            if (hasDirty) R.string.exit_unsaved_title else R.string.exit_session_title,
                        ),
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (hasDirty) {
                                stringResource(
                                    R.string.exit_unsaved_text,
                                    prompt.dirtyNames.joinToString(", "),
                                )
                            } else {
                                pluralStringResource(
                                    R.plurals.exit_session_text,
                                    prompt.openCount,
                                    prompt.openCount,
                                )
                            },
                        )
                        if (prompt.dirtyArchiveNames.isNotEmpty()) {
                            Text(
                                text = stringResource(
                                    R.string.exit_archive_update_note,
                                    prompt.dirtyArchiveNames.joinToString(", "),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (prompt.hasDirtyApk) {
                            Text(
                                text = stringResource(R.string.archive_update_apk_warning),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        TextButton(
                            onClick = onExitSaveAndClose,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(
                                    if (hasDirty) R.string.exit_save_all_and_exit
                                    else R.string.exit_save_session,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Start,
                            )
                        }
                        TextButton(
                            onClick = onExitDiscardAndClose,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.exit_without_saving),
                                color = if (hasDirty) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Start,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun RowDismissButtons(
    cancelLabel: String,
    discardLabel: String,
    onCancel: () -> Unit,
    onDiscard: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = onCancel) { Text(cancelLabel) }
        TextButton(onClick = onDiscard) {
            Text(discardLabel, color = MaterialTheme.colorScheme.error)
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
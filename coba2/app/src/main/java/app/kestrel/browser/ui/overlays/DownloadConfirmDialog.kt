package app.kestrel.browser.ui.overlays

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.kestrel.browser.R
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.engine.contract.DownloadRequest
import app.kestrel.browser.ui.theme.KestrelThemeDefaults
import java.util.Locale

/**
 * Konfirmasi eksplisit sebelum unduhan (NO auto-download).
 * Menampilkan host sumber, nama file hasil sanitasi, MIME aman, dan ukuran jujur.
 * Peringatan file berbahaya & Mode Privat selalu memakai ikon + teks (bukan warna saja).
 */
@Composable
fun DownloadConfirmDialog(
    request: DownloadRequest,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val semantic = KestrelThemeDefaults.semanticColors
    val sizeLabel = formatDownloadSize(request.contentLength)
        .ifEmpty { stringResource(R.string.download_size_unknown) }
    val isPrivate = request.sessionType == SessionType.PRIVATE
    val needsSafPicker = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                painter = painterResource(R.drawable.ic_download),
                contentDescription = null,
            )
        },
        title = { Text(text = stringResource(R.string.download_confirm_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.download_confirm_file_name, request.fileName),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.download_confirm_source, request.sourceHost),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.download_confirm_mime, request.mimeType),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.download_confirm_size, sizeLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (request.isPotentiallyDangerous) {
                    Surface(
                        color = semantic.dangerContainer,
                        contentColor = semantic.onDangerContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_gpp_bad),
                                contentDescription = null,
                                tint = semantic.danger,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = stringResource(R.string.download_confirm_danger_title),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = stringResource(
                                        R.string.download_confirm_danger_desc,
                                        request.fileName,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
                if (isPrivate) {
                    Surface(
                        color = semantic.warningContainer,
                        contentColor = semantic.onWarningContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_incognito),
                                contentDescription = null,
                                tint = semantic.warning,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringResource(R.string.download_confirm_private_warning),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                if (request.isInsecureHttp) {
                    Surface(
                        color = semantic.warningContainer,
                        contentColor = semantic.onWarningContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_warning),
                                contentDescription = null,
                                tint = semantic.warning,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringResource(R.string.download_confirm_http_warning),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(
                        if (needsSafPicker) {
                            R.string.download_confirm_saf_note
                        } else {
                            R.string.download_confirm_mediastore_note
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(text = stringResource(R.string.download_confirm_action_download))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(text = stringResource(R.string.download_confirm_action_cancel))
            }
        },
    )
}

/** Format ukuran jujur; mengembalikan string kosong bila ukuran tidak diketahui (<= 0). */
internal fun formatDownloadSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.getDefault(), "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.getDefault(), "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.getDefault(), "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}
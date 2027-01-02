package app.kestrel.browser.data.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import app.kestrel.browser.core.dispatchers.AppDispatchers
import app.kestrel.browser.core.download.DownloadRedirectDecision
import app.kestrel.browser.core.download.DownloadSanitizer
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.url.UrlClassifier
import app.kestrel.browser.core.url.UrlSanitizer
import app.kestrel.browser.engine.contract.DownloadRequest
import app.kestrel.browser.security.PolicyEngine
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DownloadStatus {
    RUNNING,
    SUCCESS,
    FAILED,
    CANCELLED,
}

enum class DownloadFailureReason {
    UNSUPPORTED_LINK,
    INSECURE_HTTP,
    REDIRECT_BLOCKED,
    NETWORK,
    TOO_LARGE,
    STORAGE,
}

/** Daftar unduhan 100% RAM-only. Tidak pernah ditulis ke Room 3, DataStore, atau log release. */
data class ActiveDownloadItem(
    val id: String,
    val fileName: String,
    val displayHost: String,
    val mimeType: String,
    val isPrivate: Boolean,
    val totalBytes: Long,
    val receivedBytes: Long,
    val status: DownloadStatus,
    val failureReason: DownloadFailureReason? = null,
)

data class DownloadTerminalEvent(
    val id: String,
    val status: DownloadStatus,
    val failureReason: DownloadFailureReason?,
)

/**
 * Download manager ter-hardening tanpa izin OS baru dan tanpa dependency jaringan pihak ketiga.
 *
 * - API 29+: MediaStore.Downloads dengan IS_PENDING = 1 -> 0; gagal/batal -> baris dihapus.
 * - API 26–28: menulis ke Uri hasil SAF `ACTION_CREATE_DOCUMENT`; gagal/batal -> dokumen dihapus.
 * - Redirect manual maksimal 5 hop, tolak downgrade HTTPS -> HTTP dan lompatan publik -> lokal.
 * - Cookie hanya dikirim bila origin tidak berubah, diambil dari profil sesi yang benar.
 * - Streaming 16 KB di AppDispatchers.io, pembatalan kooperatif, batas 2 GB.
 */
class BrowserDownloadManager(
    applicationContext: Context,
    private val dispatchers: AppDispatchers,
    private val scope: CoroutineScope,
    private val policyEngine: PolicyEngine,
    private val cookieHeaderProvider: (SessionType, Boolean, String) -> String?,
    private val gpcHeaderProvider: (SessionType, String) -> Boolean,
) {
    private val appContext: Context = applicationContext.applicationContext
    private val resolver get() = appContext.contentResolver

    private val _items = MutableStateFlow<List<ActiveDownloadItem>>(emptyList())
    val items: StateFlow<List<ActiveDownloadItem>> = _items.asStateFlow()

    private val _terminalEvents = MutableSharedFlow<DownloadTerminalEvent>(extraBufferCapacity = 8)
    val terminalEvents: SharedFlow<DownloadTerminalEvent> = _terminalEvents.asSharedFlow()

    private val jobs = ConcurrentHashMap<String, Job>()

    fun startDownload(request: DownloadRequest, targetSafUri: Uri? = null) {
        val id = UUID.randomUUID().toString()
        val cleanUrl = DownloadSanitizer.sanitizeDownloadUrl(request.url)
        val initialItem = ActiveDownloadItem(
            id = id,
            fileName = request.fileName,
            displayHost = request.sourceHost,
            mimeType = request.mimeType,
            isPrivate = request.sessionType == SessionType.PRIVATE,
            totalBytes = request.contentLength,
            receivedBytes = 0L,
            status = if (cleanUrl == null) DownloadStatus.FAILED else DownloadStatus.RUNNING,
            failureReason = if (cleanUrl == null) DownloadFailureReason.UNSUPPORTED_LINK else null,
        )
        _items.update { current -> current + initialItem }
        if (cleanUrl == null) {
            emitTerminal(id, DownloadStatus.FAILED, DownloadFailureReason.UNSUPPORTED_LINK)
            return
        }
        val job = scope.launch(dispatchers.io, CoroutineStart.LAZY) {
            runDownload(id, request, cleanUrl, targetSafUri)
        }
        jobs[id] = job
        job.start()
    }

    fun cancelDownload(id: String) {
        val job = jobs[id]
        if (job != null) {
            job.cancel()
            return
        }
        val current = _items.value.firstOrNull { it.id == id } ?: return
        if (current.status == DownloadStatus.RUNNING) {
            updateItem(id) { it.copy(status = DownloadStatus.CANCELLED) }
            emitTerminal(id, DownloadStatus.CANCELLED, null)
        }
    }

    fun clearCompleted() {
        _items.update { current -> current.filter { it.status == DownloadStatus.RUNNING } }
    }

    private suspend fun runDownload(
        id: String,
        request: DownloadRequest,
        initialUrl: String,
        targetSafUri: Uri?,
    ) {
        var output: DownloadOutput? = null
        var connection: HttpURLConnection? = null
        try {
            val initialInfo = UrlClassifier.parseUrlInfo(initialUrl)
                ?: throw DownloadException(DownloadFailureReason.UNSUPPORTED_LINK)
            // Cleartext hanya bila kebijakan sesi mengizinkan ATAU pengguna mengonfirmasi eksplisit
            // di DownloadConfirmDialog (request.isInsecureHttp). PolicyEngine tidak dimutasi.
            val allowCleartext = initialInfo.scheme == "https" ||
                request.isInsecureHttp ||
                policyEngine.isHttpAllowedForSession(
                    request.sessionType,
                    UrlSanitizer.toHostPortKey(initialInfo),
                )
            if (!allowCleartext) throw DownloadException(DownloadFailureReason.INSECURE_HTTP)

            // ProfileStore beranotasi @UiThread: lookup cookie wajib di main thread.
            // Bila tab privat sudah ditutup/di-burn, getProfile() mengembalikan null (tidak pernah
            // membuat ulang profil kestrel_private) -> unduhan lanjut tanpa header Cookie.
            var activeCookieHeader = withContext(dispatchers.mainImmediate) {
                cookieHeaderProvider(
                    request.sessionType,
                    request.isPrivateProfileIsolated,
                    initialUrl,
                )
            }?.takeIf { it.isNotBlank() }

            var currentUrl = initialUrl
            var redirects = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val active = openConnection(currentUrl, request, activeCookieHeader)
                connection = active
                val code = active.responseCode
                if (code in REDIRECT_CODES) {
                    val location = active.getHeaderField("Location")
                    active.disconnect()
                    connection = null
                    redirects += 1
                    if (redirects > DownloadSanitizer.MAX_REDIRECTS) {
                        throw DownloadException(DownloadFailureReason.REDIRECT_BLOCKED)
                    }
                    val decision = DownloadSanitizer.evaluateRedirect(currentUrl, location)
                    val next = (decision as? DownloadRedirectDecision.Allow)?.url
                        ?: throw DownloadException(DownloadFailureReason.REDIRECT_BLOCKED)
                    val nextInfo = UrlClassifier.parseUrlInfo(next)
                        ?: throw DownloadException(DownloadFailureReason.REDIRECT_BLOCKED)
                    if (nextInfo.scheme == "http" && !allowCleartext) {
                        throw DownloadException(DownloadFailureReason.INSECURE_HTTP)
                    }
                    if (activeCookieHeader != null &&
                        DownloadSanitizer.shouldDropCredentialsOnRedirect(currentUrl, next)
                    ) {
                        // Permanen untuk sisa rantai redirect: rantai A -> B -> A tidak boleh
                        // mengirim ulang cookie situs A setelah sempat berpindah ke B.
                        activeCookieHeader = null
                    }
                    currentUrl = next
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw DownloadException(DownloadFailureReason.NETWORK)
                }
                break
            }

            val finalConnection = connection ?: throw DownloadException(DownloadFailureReason.NETWORK)
            val declaredLength = finalConnection.contentLengthLong
            if (declaredLength > MAX_DOWNLOAD_BYTES) {
                throw DownloadException(DownloadFailureReason.TOO_LARGE)
            }
            val totalBytes = when {
                declaredLength > 0L -> declaredLength
                request.contentLength > 0L -> request.contentLength
                else -> -1L
            }
            val target = openOutput(request, targetSafUri)
            output = target
            updateItem(id) { it.copy(totalBytes = totalBytes) }

            val written = writeToUri(id, finalConnection.inputStream, target.stream, totalBytes)
            target.stream.close()
            publishPending(target)
            updateItem(id) {
                it.copy(
                    status = DownloadStatus.SUCCESS,
                    receivedBytes = written,
                    totalBytes = if (totalBytes > 0L) totalBytes else written,
                    failureReason = null,
                )
            }
            emitTerminal(id, DownloadStatus.SUCCESS, null)
        } catch (cancellation: CancellationException) {
            withContext(NonCancellable) { discardOutput(output) }
            updateItem(id) { it.copy(status = DownloadStatus.CANCELLED) }
            emitTerminal(id, DownloadStatus.CANCELLED, null)
            throw cancellation
        } catch (throwable: Throwable) {
            withContext(NonCancellable) { discardOutput(output) }
            val reason = if (throwable is DownloadException) throwable.reason else mapFailure(throwable)
            KestrelLog.w(TAG, throwable) { "Download failed" }
            updateItem(id) { it.copy(status = DownloadStatus.FAILED, failureReason = reason) }
            emitTerminal(id, DownloadStatus.FAILED, reason)
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Throwable) {
                // Disconnect best-effort; tidak boleh menutupi kegagalan utama.
            }
            jobs.remove(id)
        }
    }

    private fun openConnection(
        url: String,
        request: DownloadRequest,
        cookieHeader: String?,
    ): HttpURLConnection {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.requestMethod = "GET"
        connection.useCaches = false
        request.userAgent?.takeIf { it.isNotBlank() }?.let {
            connection.setRequestProperty("User-Agent", it)
        }
        if (gpcHeaderProvider(request.sessionType, url)) {
            connection.setRequestProperty("Sec-GPC", "1")
        }
        if (cookieHeader != null &&
            cookieOrigin != null &&
            UrlSanitizer.extractOriginKey(url) == cookieOrigin
        ) {
            connection.setRequestProperty("Cookie", cookieHeader)
        }if (cookieHeader != null) {
            connection.setRequestProperty("Cookie", cookieHeader)
        }
        connection.connect()
        return connection
    }

    private suspend fun writeToUri(
        id: String,
        input: InputStream,
        out: OutputStream,
        totalBytes: Long,
    ): Long {
        val buffer = ByteArray(BUFFER_SIZE_BYTES)
        var received = 0L
        var lastPublished = 0L
        input.use { stream ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                received += read.toLong()
                if (received > MAX_DOWNLOAD_BYTES) {
                    throw DownloadException(DownloadFailureReason.TOO_LARGE)
                }
                out.write(buffer, 0, read)
                if (received - lastPublished >= PROGRESS_PUBLISH_BYTES) {
                    lastPublished = received
                    val published = received
                    updateItem(id) { it.copy(receivedBytes = published) }
                }
            }
        }
        out.flush()
        if (totalBytes > 0L && received < totalBytes) {
            throw DownloadException(DownloadFailureReason.NETWORK)
        }
        return received
    }

    private fun openOutput(request: DownloadRequest, targetSafUri: Uri?): DownloadOutput {
        if (targetSafUri != null) {
            val stream = try {
                resolver.openOutputStream(targetSafUri, "w")
            } catch (throwable: Throwable) {
                KestrelLog.w(TAG, throwable) { "Failed opening SAF output stream" }
                null
            } ?: throw DownloadException(DownloadFailureReason.STORAGE)
            return DownloadOutput(uri = targetSafUri, stream = stream, isMediaStorePending = false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return openMediaStoreOutput(request)
        }
        throw DownloadException(DownloadFailureReason.STORAGE)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun openMediaStoreOutput(request: DownloadRequest): DownloadOutput {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, request.fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, request.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (throwable: Throwable) {
            KestrelLog.w(TAG, throwable) { "Failed inserting pending MediaStore download" }
            null
        } ?: throw DownloadException(DownloadFailureReason.STORAGE)
        val stream = try {
            resolver.openOutputStream(uri, "w")
        } catch (throwable: Throwable) {
            KestrelLog.w(TAG, throwable) { "Failed opening MediaStore output stream" }
            null
        }
        if (stream == null) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Throwable) {
                // Baris pending akan dibersihkan sistem; tidak ada data yang terpublikasi.
            }
            throw DownloadException(DownloadFailureReason.STORAGE)
        }
        return DownloadOutput(uri = uri, stream = stream, isMediaStorePending = true)
    }

    private fun publishPending(output: DownloadOutput) {
        if (!output.isMediaStorePending) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        clearPendingFlag(output.uri)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun clearPendingFlag(uri: Uri) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        resolver.update(uri, values, null, null)
    }

    private fun discardOutput(output: DownloadOutput?) {
        if (output == null) return
        try {
            output.stream.close()
        } catch (_: Throwable) {
            // Stream mungkin sudah tertutup.
        }
        try {
            if (output.isMediaStorePending) {
                resolver.delete(output.uri, null, null)
            } else {
                val deleted = try {
                    DocumentsContract.deleteDocument(resolver, output.uri)
                } catch (_: Throwable) {
                    false
                }
                if (!deleted) {
                    resolver.delete(output.uri, null, null)
                }
            }
        } catch (throwable: Throwable) {
            KestrelLog.w(TAG, throwable) { "Failed discarding partial download" }
        }
    }

    private fun mapFailure(throwable: Throwable): DownloadFailureReason {
        return when (throwable) {
            is FileNotFoundException -> DownloadFailureReason.STORAGE
            is SecurityException -> DownloadFailureReason.STORAGE
            is IOException -> DownloadFailureReason.NETWORK
            else -> DownloadFailureReason.NETWORK
        }
    }

    private fun updateItem(id: String, transform: (ActiveDownloadItem) -> ActiveDownloadItem) {
        _items.update { current ->
            current.map { item -> if (item.id == id) transform(item) else item }
        }
    }

    private fun emitTerminal(id: String, status: DownloadStatus, reason: DownloadFailureReason?) {
        _terminalEvents.tryEmit(DownloadTerminalEvent(id = id, status = status, failureReason = reason))
    }

    private class DownloadOutput(
        val uri: Uri,
        val stream: OutputStream,
        val isMediaStorePending: Boolean,
    )

    private class DownloadException(val reason: DownloadFailureReason) : IOException("Download aborted")

    private companion object {
        const val TAG = "BrowserDownloadManager"
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val BUFFER_SIZE_BYTES = 16 * 1024
        const val PROGRESS_PUBLISH_BYTES = 256L * 1024L
        const val MAX_DOWNLOAD_BYTES = 2L * 1024L * 1024L * 1024L
    }
}
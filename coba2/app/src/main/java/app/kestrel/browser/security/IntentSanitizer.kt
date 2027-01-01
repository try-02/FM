package app.kestrel.browser.security

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.url.UrlSanitizer
import java.net.URISyntaxException

/**
 * Sanitasi ketat untuk ACTION_VIEW Intent masuk dan peluncuran URI aplikasi eksternal keluar.
 * Mencegah intent redirection, injection selector/component, kebocoran grant URI permission,
 * dan bypass skema berbahaya (file://, content://, javascript:, data:, blob:).
 */
object IntentSanitizer {

    private const val TAG = "IntentSanitizer"
    private const val EXTRA_BROWSER_FALLBACK_URL = "browser_fallback_url"

    private const val DANGEROUS_GRANT_FLAGS =
        Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION

    enum class ExternalIntentRejectReason {
        BLOCKED_SCHEME,
        INVALID_URI,
        SELF_TARGET_OR_NO_HANDLER,
    }

    sealed interface SafeExternalIntentResult {
        data class Launchable(
            val intent: Intent,
            val targetAppLabel: String?,
        ) : SafeExternalIntentResult

        data class FallbackWebUrl(val url: String) : SafeExternalIntentResult

        data class Rejected(val reason: ExternalIntentRejectReason) : SafeExternalIntentResult
    }

    /**
     * Mengekstrak dan memvalidasi URL eksternal masuk (hanya ACTION_VIEW dengan http:// atau https://).
     */
    fun extractIncomingUrl(intent: Intent?): String? {
        if (intent == null || intent.action != Intent.ACTION_VIEW) return null
        val rawData = try {
            intent.dataString
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to read incoming intent dataString safely" }
            null
        }
        return UrlSanitizer.sanitizeIncomingExternalUrl(rawData)
    }

    fun buildSafeExternalIntent(
        context: Context,
        rawUri: String,
        allowedScheme: String,
    ): SafeExternalIntentResult {
        if (rawUri.isBlank() ||
            rawUri.length > UrlSanitizer.MAX_URL_LENGTH ||
            UrlSanitizer.containsUnsafeControlOrBiDiChars(rawUri)
        ) {
            return SafeExternalIntentResult.Rejected(ExternalIntentRejectReason.INVALID_URI)
        }

        val trimmed = rawUri.trim { it == ' ' }
        val colonIndex = trimmed.indexOf(':')
        if (colonIndex <= 0) {
            return SafeExternalIntentResult.Rejected(ExternalIntentRejectReason.INVALID_URI)
        }

        val scheme = trimmed.substring(0, colonIndex).lowercase()
        if (scheme != allowedScheme.trim().lowercase()) {
            return SafeExternalIntentResult.Rejected(ExternalIntentRejectReason.INVALID_URI)
        }

        if (UrlSanitizer.isBlockedWebScheme(scheme) ||
            scheme == "about" ||
            scheme == "http" ||
            scheme == "https"
        ) {
            return SafeExternalIntentResult.Rejected(ExternalIntentRejectReason.BLOCKED_SCHEME)
        }

        if (scheme == "intent") {
            return buildSanitizedIntentSchemeResult(context, trimmed)
        }

        val parsedAndroidUri = try {
            Uri.parse(trimmed)
        } catch (_: Throwable) {
            return SafeExternalIntentResult.Rejected(ExternalIntentRejectReason.INVALID_URI)
        }

        val launchIntent = Intent(Intent.ACTION_VIEW, parsedAndroidUri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }

        val resolved = resolveNonSelfActivity(context, launchIntent)
            ?: return SafeExternalIntentResult.Rejected(ExternalIntentRejectReason.SELF_TARGET_OR_NO_HANDLER)

        return SafeExternalIntentResult.Launchable(
            intent = launchIntent,
            targetAppLabel = loadResolveLabel(context, resolved),
        )
    }

    fun resolveExternalAppLabel(context: Context, intent: Intent): String? {
        val resolved = resolveActivityCompat(context.packageManager, intent) ?: return null
        return loadResolveLabel(context, resolved)
    }

    private fun buildSanitizedIntentSchemeResult(
        context: Context,
        rawIntentUri: String,
    ): SafeExternalIntentResult {
        val parsedIntent = try {
            Intent.parseUri(rawIntentUri, Intent.URI_INTENT_SCHEME)
        } catch (_: URISyntaxException) {
            return SafeExternalIntentResult.Rejected(ExternalIntentRejectReason.INVALID_URI)
        }

        val rawFallbackUrl = try {
            parsedIntent.getStringExtra(EXTRA_BROWSER_FALLBACK_URL)
        } catch (_: Throwable) {
            null
        }

        val embeddedData = try {
            parsedIntent.dataString
        } catch (_: Throwable) {
            null
        }
        if (embeddedData != null) {
            val embeddedColon = embeddedData.indexOf(':')
            if (embeddedColon > 0) {
                val embeddedScheme = embeddedData.substring(0, embeddedColon).lowercase()
                if (UrlSanitizer.isBlockedWebScheme(embeddedScheme) || embeddedScheme == "about") {
                    return SafeExternalIntentResult.Rejected(ExternalIntentRejectReason.BLOCKED_SCHEME)
                }
            }
        }

        // Sanitasi ketat agar Intent tidak dapat menarget komponen internal, membawa selector,
        // menyelundupkan Parcelable/ClipData, atau menyalurkan grant URI permission.
        parsedIntent.component = null
        parsedIntent.selector = null
        parsedIntent.clipData = null
        parsedIntent.action = Intent.ACTION_VIEW
        parsedIntent.replaceExtras(null as Bundle?)
        parsedIntent.addCategory(Intent.CATEGORY_BROWSABLE)
        parsedIntent.flags = parsedIntent.flags and DANGEROUS_GRANT_FLAGS.inv()

        val resolved = resolveNonSelfActivity(context, parsedIntent)
        if (resolved != null) {
            return SafeExternalIntentResult.Launchable(
                intent = parsedIntent,
                targetAppLabel = loadResolveLabel(context, resolved),
            )
        }

        val sanitizedFallback = UrlSanitizer.sanitizeIncomingExternalUrl(rawFallbackUrl)
        if (sanitizedFallback != null) {
            return SafeExternalIntentResult.FallbackWebUrl(sanitizedFallback)
        }

        return SafeExternalIntentResult.Rejected(ExternalIntentRejectReason.SELF_TARGET_OR_NO_HANDLER)
    }

    private fun resolveNonSelfActivity(context: Context, intent: Intent): ResolveInfo? {
        val resolved = resolveActivityCompat(context.packageManager, intent) ?: return null
        val targetPackage = resolved.activityInfo?.packageName ?: return null
        if (targetPackage == context.packageName) {
            return null
        }
        return resolved
    }

    private fun resolveActivityCompat(pm: PackageManager, intent: Intent): ResolveInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "PackageManager.resolveActivity failed" }
            null
        }
    }

    private fun loadResolveLabel(context: Context, resolveInfo: ResolveInfo): String? {
        return try {
            resolveInfo.loadLabel(context.packageManager)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }
}
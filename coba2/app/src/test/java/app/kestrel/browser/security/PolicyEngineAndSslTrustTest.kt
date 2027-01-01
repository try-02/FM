package app.kestrel.browser.security

import app.kestrel.browser.core.model.BlockedSchemeReason
import app.kestrel.browser.core.model.InsecureHttpReason
import app.kestrel.browser.core.model.MalformedUrlReason
import app.kestrel.browser.core.model.NavigationPolicyDecision
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.url.UrlSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyEngineAndSslTrustTest {

    @Test
    fun sslTrustPolicy_isolatesNormalAndPrivateSessionsAndRejectsMalformedKeys() {
        val trustPolicy = SslTrustPolicy()
        assertFalse(trustPolicy.shouldBypass(SessionType.NORMAL, "example.com:443"))
        assertFalse(trustPolicy.shouldBypass(SessionType.PRIVATE, "example.com:443"))

        assertFalse(trustPolicy.grantSessionBypass(SessionType.NORMAL, ""))
        assertFalse(trustPolicy.grantSessionBypass(SessionType.NORMAL, "example.com"))
        assertFalse(trustPolicy.grantSessionBypass(SessionType.NORMAL, "https://example.com:443"))
        assertFalse(trustPolicy.grantSessionBypass(SessionType.NORMAL, "example.com:443/path"))

        assertTrue(trustPolicy.grantSessionBypass(SessionType.PRIVATE, "EXAMPLE.COM:443"))
        assertTrue(trustPolicy.shouldBypass(SessionType.PRIVATE, "example.com:443"))
        assertFalse(trustPolicy.shouldBypass(SessionType.NORMAL, "example.com:443"))

        assertTrue(trustPolicy.grantSessionBypass(SessionType.NORMAL, "[::1]:8443"))
        trustPolicy.clearSession(SessionType.PRIVATE)
        assertFalse(trustPolicy.shouldBypass(SessionType.PRIVATE, "example.com:443"))
        assertTrue(trustPolicy.shouldBypass(SessionType.NORMAL, "[::1]:8443"))

        trustPolicy.clearAll()
        assertFalse(trustPolicy.shouldBypass(SessionType.NORMAL, "[::1]:8443"))
    }

    @Test
    fun policyEngine_upgradesRemoteHttpToHttpsFirstAndConfirmsOnUpgradeFailure() {
        val engine = PolicyEngine()

        val decision = engine.evaluateTopLevelNavigation(
            sessionType = SessionType.NORMAL,
            rawUrl = "http://example.com/article?id=42",
        )
        assertEquals(
            NavigationPolicyDecision.AllowWebNavigation(
                url = "https://example.com/article?id=42",
                upgradedFromHttp = true,
                originalHttpUrl = "http://example.com/article?id=42",
            ),
            decision,
        )

        val fallback = engine.onHttpsUpgradeFailed(
            sessionType = SessionType.NORMAL,
            originalHttpUrl = "http://example.com/article?id=42",
        )
        assertEquals(
            NavigationPolicyDecision.ConfirmInsecureHttp(
                httpUrl = "http://example.com/article?id=42",
                host = "example.com",
                reason = InsecureHttpReason.HTTPS_UPGRADE_FAILED,
            ),
            fallback,
        )

        // Persetujuan HTTP pada sesi NORMAL tidak boleh bocor ke sesi PRIVATE
        assertTrue(engine.allowHttpForSession(SessionType.NORMAL, "example.com:80"))
        val normalAfterAllow = engine.evaluateTopLevelNavigation(
            sessionType = SessionType.NORMAL,
            rawUrl = "http://example.com/article?id=42",
        )
        assertEquals(
            NavigationPolicyDecision.AllowWebNavigation(
                url = "http://example.com/article?id=42",
                upgradedFromHttp = false,
            ),
            normalAfterAllow,
        )

        val privateDecision = engine.evaluateTopLevelNavigation(
            sessionType = SessionType.PRIVATE,
            rawUrl = "http://example.com/article?id=42",
        )
        assertEquals(
            NavigationPolicyDecision.AllowWebNavigation(
                url = "https://example.com/article?id=42",
                upgradedFromHttp = true,
                originalHttpUrl = "http://example.com/article?id=42",
            ),
            privateDecision,
        )
    }

    @Test
    fun policyEngine_neverSilentlyUpgradesLocalOrLoopbackHttp() {
        val strictEngine = PolicyEngine(strictLocalHttpConfirm = true)
        val localTargets = listOf(
            "http://192.168.1.1/" to "192.168.1.1",
            "http://localhost:8080/status" to "localhost",
            "http://printer.local/" to "printer.local",
            "http://[::1]:3000/" to "[::1]",
        )

        localTargets.forEach { (url, expectedHost) ->
            val decision = strictEngine.evaluateTopLevelNavigation(SessionType.NORMAL, url)
            assertEquals(
                NavigationPolicyDecision.ConfirmInsecureHttp(
                    httpUrl = url,
                    host = expectedHost,
                    reason = InsecureHttpReason.LOCAL_NETWORK_HTTP,
                ),
                decision,
            )
        }

        // Setelah dikonfirmasi untuk sesi, navigasi HTTP lokal berjalan langsung tanpa upgrade HTTPS
        assertTrue(strictEngine.allowHttpForSession(SessionType.NORMAL, "localhost:8080"))
        assertEquals(
            NavigationPolicyDecision.AllowWebNavigation(
                url = "http://localhost:8080/status",
                upgradedFromHttp = false,
            ),
            strictEngine.evaluateTopLevelNavigation(SessionType.NORMAL, "http://localhost:8080/status"),
        )

        val relaxedLocalEngine = PolicyEngine(strictLocalHttpConfirm = false)
        assertEquals(
            NavigationPolicyDecision.AllowWebNavigation(
                url = "http://192.168.1.1/",
                upgradedFromHttp = false,
            ),
            relaxedLocalEngine.evaluateTopLevelNavigation(SessionType.NORMAL, "http://192.168.1.1/"),
        )
    }

    @Test
    fun policyEngine_blocksDangerousSchemesAndPromptsExternalAppSchemes() {
        val engine = PolicyEngine()

        val dangerous = listOf(
            "javascript:alert(1)" to "javascript",
            "file:///etc/passwd" to "file",
            "content://com.android.provider/item" to "content",
            "data:text/html,<h1>x</h1>" to "data",
            "blob:https://example.com/uuid" to "blob",
            "vbscript:msgbox(1)" to "vbscript",
        )
        dangerous.forEach { (uri, scheme) ->
            assertEquals(
                NavigationPolicyDecision.BlockDangerousScheme(
                    scheme = scheme,
                    reason = BlockedSchemeReason.DANGEROUS_WEB_SCHEME,
                ),
                engine.evaluateTopLevelNavigation(SessionType.NORMAL, uri),
            )
        }

        assertEquals(
            NavigationPolicyDecision.BlockDangerousScheme(
                scheme = "about",
                reason = BlockedSchemeReason.INTERNAL_BROWSER_SCHEME,
            ),
            engine.evaluateTopLevelNavigation(SessionType.NORMAL, "about:config"),
        )

        val externalDecision = engine.evaluateTopLevelNavigation(
            SessionType.NORMAL,
            "intent://scan/#Intent;scheme=zxing;end",
        )
        assertTrue(externalDecision is NavigationPolicyDecision.PromptExternalApp)
        assertEquals("intent", (externalDecision as NavigationPolicyDecision.PromptExternalApp).scheme)

        val telDecision = engine.evaluateTopLevelNavigation(SessionType.NORMAL, "tel:12345")
        assertTrue(telDecision is NavigationPolicyDecision.PromptExternalApp)
        assertEquals("tel", (telDecision as NavigationPolicyDecision.PromptExternalApp).scheme)
    }

    @Test
    fun policyEngine_handlesInternalStartPageAboutBlankAndMalformedInputs() {
        val engine = PolicyEngine()

        assertEquals(
            NavigationPolicyDecision.OpenInternalStartPage,
            engine.evaluateTopLevelNavigation(SessionType.NORMAL, "kestrel://start"),
        )
        assertEquals(
            NavigationPolicyDecision.AllowWebNavigation(url = "about:blank", upgradedFromHttp = false),
            engine.evaluateTopLevelNavigation(SessionType.NORMAL, "about:blank"),
        )
        assertEquals(
            NavigationPolicyDecision.RejectMalformed(MalformedUrlReason.BACKSLASH_IN_AUTHORITY),
            engine.evaluateTopLevelNavigation(SessionType.NORMAL, "https://trusted.com\\@evil.com"),
        )
        assertEquals(
            NavigationPolicyDecision.RejectMalformed(MalformedUrlReason.UNSAFE_CHARACTERS),
            engine.evaluateTopLevelNavigation(SessionType.NORMAL, "https://example.com/\u202E"),
        )

        val overLimit = "https://example.com/" + "x".repeat(UrlSanitizer.MAX_URL_LENGTH)
        assertEquals(
            NavigationPolicyDecision.RejectMalformed(MalformedUrlReason.EXCEEDS_MAX_LENGTH),
            engine.evaluateTopLevelNavigation(SessionType.NORMAL, overLimit),
        )
    }

    @Test
    fun policyEngine_clearSessionWipesPrivateHttpAndSslBypassWithoutTouchingNormal() {
        val trustPolicy = SslTrustPolicy()
        val engine = PolicyEngine(sslTrustPolicy = trustPolicy)

        assertTrue(trustPolicy.grantSessionBypass(SessionType.NORMAL, "normal.example:443"))
        assertTrue(trustPolicy.grantSessionBypass(SessionType.PRIVATE, "private.example:443"))
        assertTrue(engine.allowHttpForSession(SessionType.NORMAL, "normal.example:80"))
        assertTrue(engine.allowHttpForSession(SessionType.PRIVATE, "private.example:80"))

        engine.clearSession(SessionType.PRIVATE)

        assertFalse(trustPolicy.shouldBypass(SessionType.PRIVATE, "private.example:443"))
        assertFalse(engine.isHttpAllowedForSession(SessionType.PRIVATE, "private.example:80"))
        assertTrue(trustPolicy.shouldBypass(SessionType.NORMAL, "normal.example:443"))
        assertTrue(engine.isHttpAllowedForSession(SessionType.NORMAL, "normal.example:80"))
    }

    @Test
    fun policyEngine_evaluateSubresourceScheme_allowsOnlySafeSubresourceSchemes() {
        val engine = PolicyEngine()

        assertTrue(engine.evaluateSubresourceScheme("https://cdn.example.com/app.js"))
        assertTrue(engine.evaluateSubresourceScheme("http://cdn.example.com/style.css"))
        assertTrue(engine.evaluateSubresourceScheme("data:image/png;base64,AAAA"))
        assertTrue(engine.evaluateSubresourceScheme("blob:https://example.com/550e8400"))

        assertFalse(engine.evaluateSubresourceScheme("file:///etc/passwd"))
        assertFalse(engine.evaluateSubresourceScheme("content://com.example/secret"))
        assertFalse(engine.evaluateSubresourceScheme("javascript:alert(1)"))
        assertFalse(engine.evaluateSubresourceScheme("vbscript:msgbox(1)"))
        assertFalse(engine.evaluateSubresourceScheme("intent://foo"))
        assertFalse(engine.evaluateSubresourceScheme("https://trusted.com\\@evil.com/x.js"))
        assertFalse(engine.evaluateSubresourceScheme("https://example.com/\u202Ex.js"))
    }
}
package app.kestrel.browser.core.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KestrelLogRedactionTest {

    @Test
    fun redactForLog_returnsEmpty_forNullAndBlankInputs() {
        assertEquals("", KestrelLog.redactForLog(null))
        assertEquals("", KestrelLog.redactForLog(""))
        assertEquals("", KestrelLog.redactForLog("   \n\t\r  "))
    }

    @Test
    fun redactForLog_preservesPlainTextMessages() {
        val input = "AppContainer initialized for phase 0"
        assertEquals(input, KestrelLog.redactForLog(input))
    }

    @Test
    fun redactForLog_removesQueryAndFragment_fromHttpAndHttpsUrls() {
        val standalone = "https://example.com/search?q=kestrel+browser&token=abc#results"
        val redactedStandalone = KestrelLog.redactForLog(standalone)
        assertEquals("https://example.com/search", redactedStandalone)
        assertFalse(redactedStandalone.contains("?"))
        assertFalse(redactedStandalone.contains("#"))
        assertFalse(redactedStandalone.contains("kestrel+browser"))
        assertFalse(redactedStandalone.contains("abc"))

        val embedded = "Navigation failed for http://intranet.local?code=9988#top due to timeout"
        val redactedEmbedded = KestrelLog.redactForLog(embedded)
        assertEquals("Navigation failed for http://intranet.local due to timeout", redactedEmbedded)
        assertFalse(redactedEmbedded.contains("9988"))
        assertFalse(redactedEmbedded.contains("top"))
    }

    @Test
    fun redactForLog_redactsUserInfoInAuthority_whilePreservingPathHandles() {
        val urlWithCreds = "https://alice:s3cr3tPass@sub.example.com:8443/login?next=/home#sec"
        val redactedCreds = KestrelLog.redactForLog(urlWithCreds)
        assertEquals("https://[REDACTED]@sub.example.com:8443/login", redactedCreds)
        assertFalse(redactedCreds.contains("alice"))
        assertFalse(redactedCreds.contains("s3cr3tPass"))
        assertFalse(redactedCreds.contains("next"))

        val urlWithPathHandle = "https://example.com/@kestrel?tab=posts"
        val redactedPathHandle = KestrelLog.redactForLog(urlWithPathHandle)
        assertEquals("https://example.com/@kestrel", redactedPathHandle)
    }

    @Test
    fun redactForLog_masksHeadersBearerAndSecretKeyValues() {
        val cookieHeader = "Set-Cookie: session_id=xyz987; HttpOnly; Secure"
        val redactedCookie = KestrelLog.redactForLog(cookieHeader)
        assertEquals("Set-Cookie: [REDACTED]", redactedCookie)
        assertFalse(redactedCookie.contains("xyz987"))

        val authHeader = "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig"
        val redactedAuth = KestrelLog.redactForLog(authHeader)
        assertEquals("Authorization: [REDACTED]", redactedAuth)
        assertFalse(redactedAuth.contains("eyJhbGci"))

        val standaloneBearer = "Retrying request with Bearer superSecretToken123"
        val redactedBearer = KestrelLog.redactForLog(standaloneBearer)
        assertEquals("Retrying request with Bearer [REDACTED]", redactedBearer)

        val kvSecrets = "payload token=abc123; password=\"p@ss w0rd\"; state=ok"
        val redactedKv = KestrelLog.redactForLog(kvSecrets)
        assertFalse(redactedKv.contains("abc123"))
        assertFalse(redactedKv.contains("p@ss"))
        assertTrue(redactedKv.contains("token=[REDACTED]"))
        assertTrue(redactedKv.contains("password=[REDACTED]"))
        assertTrue(redactedKv.contains("state=ok"))
    }

    @Test
    fun redactForLog_redactsDataAndBlobUris() {
        val dataUri = "Blocked data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg=="
        val redactedData = KestrelLog.redactForLog(dataUri)
        assertEquals("Blocked data:[REDACTED]", redactedData)

        val multiParamDataUri = "data:text/plain;charset=utf-8;base64,SGVsbG8="
        assertEquals("data:[REDACTED]", KestrelLog.redactForLog(multiParamDataUri))

        val emptyMimeDataUri = "data:,Hello%20World"
        assertEquals("data:[REDACTED]", KestrelLog.redactForLog(emptyMimeDataUri))

        val plainDataProse = "data: waiting for network"
        assertEquals(plainDataProse, KestrelLog.redactForLog(plainDataProse))

        val blobUri = "Blocked blob:https://example.com/550e8400-e29b-41d4-a716-446655440000"
        val redactedBlob = KestrelLog.redactForLog(blobUri)
        assertEquals("Blocked blob:[REDACTED]", redactedBlob)
    }

    @Test
    fun redactForLog_neutralizesNewlineInjection() {
        val injected = "Load error\nFakeTag: injected=true\r\nAnother"
        val redacted = KestrelLog.redactForLog(injected)
        assertFalse(redacted.contains('\n'))
        assertFalse(redacted.contains('\r'))
    }

    @Test
    fun redactForLog_truncatesExtremeLengthsSafely() {
        val longBody = "https://user:pass@example.com/path?secret=12345 " + "x".repeat(6000)
        val redacted = KestrelLog.redactForLog(longBody)
        assertTrue(redacted.length <= KestrelLog.MAX_LOG_LENGTH)
        assertTrue(redacted.endsWith("...[TRUNCATED]"))
        assertFalse(redacted.contains("pass"))
        assertFalse(redacted.contains("secret"))
    }
}
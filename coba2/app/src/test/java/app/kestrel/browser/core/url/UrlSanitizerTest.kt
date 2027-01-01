package app.kestrel.browser.core.url

import app.kestrel.browser.core.model.MalformedUrlReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlSanitizerTest {

    @Test
    fun parseHttpOrHttpsUrl_rejectsBackslashTricksAndEncodedBackslashInAuthority() {
        val tricks = listOf(
            "https://trusted.com\\@evil.com",
            "https://trusted.com%5c@evil.com",
            "https://trusted.com%5C@evil.com/path",
            "https:\\\\evil.com",
            "http:\\evil.com",
        )
        tricks.forEach { url ->
            val outcome = UrlSanitizer.parseHttpOrHttpsUrl(url)
            assertTrue("Expected Invalid for $url", outcome is UrlSanitizer.ParseOutcome.Invalid)
            assertEquals(
                MalformedUrlReason.BACKSLASH_IN_AUTHORITY,
                (outcome as UrlSanitizer.ParseOutcome.Invalid).reason,
            )
            assertNull(UrlSanitizer.sanitizeIncomingExternalUrl(url))
        }
    }

    @Test
    fun parseHttpOrHttpsUrl_rejectsControlCharsBiDiSpoofingAndOverMaxLength() {
        val unsafeUrls = listOf(
            "https://example.com/\u202Eevil.exe",
            "https://example.com/\u202Atest",
            "https://example.com/\u2066test",
            "https://example.com/\u200Etest",
            "https://example.com/\u061Ctest",
            "https://example.com/\u200Btest",
            "https://example.com/\u0000",
            "https://example.com/a\r\nb",
            "https://ex ample.com/",
        )
        unsafeUrls.forEach { url ->
            assertTrue(
                "Expected Invalid for unsafe url",
                UrlSanitizer.parseHttpOrHttpsUrl(url) is UrlSanitizer.ParseOutcome.Invalid,
            )
            assertNull(UrlSanitizer.sanitizeIncomingExternalUrl(url))
        }

        val maxAllowed = "https://example.com/" + "a".repeat(UrlSanitizer.MAX_URL_LENGTH - 20)
        assertEquals(UrlSanitizer.MAX_URL_LENGTH, maxAllowed.length)
        assertTrue(UrlSanitizer.parseHttpOrHttpsUrl(maxAllowed) is UrlSanitizer.ParseOutcome.Valid)

        val overLimit = maxAllowed + "b"
        val overOutcome = UrlSanitizer.parseHttpOrHttpsUrl(overLimit)
        assertEquals(
            MalformedUrlReason.EXCEEDS_MAX_LENGTH,
            (overOutcome as UrlSanitizer.ParseOutcome.Invalid).reason,
        )
        assertNull(UrlSanitizer.sanitizeIncomingExternalUrl(overLimit))
    }

    @Test
    fun parseHttpOrHttpsUrl_flagsUserInfoAndStripsCredentialsFromNormalizedUrl() {
        val outcome = UrlSanitizer.parseHttpOrHttpsUrl("https://google.com:pass@evil.com/path?a=1")
        assertTrue(outcome is UrlSanitizer.ParseOutcome.Valid)
        val info = (outcome as UrlSanitizer.ParseOutcome.Valid).info

        assertEquals("evil.com", info.host)
        assertEquals("evil.com", info.displayHost)
        assertEquals("https://evil.com/path?a=1", info.normalizedUrl)
        assertFalse(info.normalizedUrl.contains("google.com"))
        assertFalse(info.normalizedUrl.contains("pass"))
        assertTrue(info.warnings.hasUserInfo)
        assertTrue(info.warnings.hasMixedOrSuspiciousChars)
    }

    @Test
    fun parseHttpOrHttpsUrl_detectsPunycodeAndUnicodeHomographSpoofing() {
        val punycode = (UrlSanitizer.parseHttpOrHttpsUrl("https://xn--pple-43d.com/login")
            as UrlSanitizer.ParseOutcome.Valid).info
        assertEquals("xn--pple-43d.com", punycode.host)
        assertTrue(punycode.warnings.isPunycodeOrNonAsciiHost)
        assertTrue(punycode.warnings.hasMixedOrSuspiciousChars)

        val cyrillicHomograph = (UrlSanitizer.parseHttpOrHttpsUrl("https://аpple.com/login")
            as UrlSanitizer.ParseOutcome.Valid).info
        assertEquals("xn--pple-43d.com", cyrillicHomograph.host)
        assertTrue(cyrillicHomograph.warnings.isPunycodeOrNonAsciiHost)
        assertTrue(cyrillicHomograph.warnings.hasMixedOrSuspiciousChars)

        // Domain IDN satu skrip Latin murni tetap ditandai IDN namun tidak dianggap mixed-script
        val singleScriptIdn = (UrlSanitizer.parseHttpOrHttpsUrl("https://münchen.de/")
            as UrlSanitizer.ParseOutcome.Valid).info
        assertEquals("xn--mnchen-3ya.de", singleScriptIdn.host)
        assertTrue(singleScriptIdn.warnings.isPunycodeOrNonAsciiHost)
        assertFalse(singleScriptIdn.warnings.hasMixedOrSuspiciousChars)
    }

    @Test
    fun parseHttpOrHttpsUrl_classifiesIpv4Rfc1918LoopbackAndPublicIps() {
        val localIps = listOf(
            "http://127.0.0.1/",
            "http://10.0.0.5/",
            "http://172.16.0.1/",
            "http://172.31.255.254/",
            "http://192.168.1.1/",
            "http://169.254.10.20/",
        )
        localIps.forEach { url ->
            val info = (UrlSanitizer.parseHttpOrHttpsUrl(url) as UrlSanitizer.ParseOutcome.Valid).info
            assertTrue("Expected IP literal for $url", info.warnings.isIpLiteral)
            assertTrue("Expected local/loopback for $url", info.warnings.isLocalNetworkOrLoopback)
        }

        val publicIps = listOf(
            "https://172.32.0.1/",
            "https://172.15.255.254/",
            "https://8.8.8.8/",
            "https://1.1.1.1/",
        )
        publicIps.forEach { url ->
            val info = (UrlSanitizer.parseHttpOrHttpsUrl(url) as UrlSanitizer.ParseOutcome.Valid).info
            assertTrue("Expected IP literal for $url", info.warnings.isIpLiteral)
            assertFalse("Expected non-local for $url", info.warnings.isLocalNetworkOrLoopback)
        }

        // Tolak IPv4 oktal / integer obfuscated
        assertTrue(UrlSanitizer.parseHttpOrHttpsUrl("http://0177.0.0.1/") is UrlSanitizer.ParseOutcome.Invalid)
        assertTrue(UrlSanitizer.parseHttpOrHttpsUrl("http://2130706433/") is UrlSanitizer.ParseOutcome.Invalid)
    }

    @Test
    fun parseHttpOrHttpsUrl_validatesIpv6AndRfc4291EdgeCases() {
        val validLoopback = (UrlSanitizer.parseHttpOrHttpsUrl("http://[::1]:8080/api")
            as UrlSanitizer.ParseOutcome.Valid).info
        assertEquals("[::1]", validLoopback.host)
        assertEquals(8080, validLoopback.port)
        assertTrue(validLoopback.warnings.isIpLiteral)
        assertTrue(validLoopback.warnings.isLocalNetworkOrLoopback)

        val validUnspecified = (UrlSanitizer.parseHttpOrHttpsUrl("http://[::]/")
            as UrlSanitizer.ParseOutcome.Valid).info
        assertTrue(validUnspecified.warnings.isIpLiteral)
        assertTrue(validUnspecified.warnings.isLocalNetworkOrLoopback)

        val ipv4MappedLoopback = (UrlSanitizer.parseHttpOrHttpsUrl("http://[::ffff:127.0.0.1]/")
            as UrlSanitizer.ParseOutcome.Valid).info
        assertTrue(ipv4MappedLoopback.warnings.isIpLiteral)
        assertTrue(ipv4MappedLoopback.warnings.isLocalNetworkOrLoopback)

        val ipv6Ula = (UrlSanitizer.parseHttpOrHttpsUrl("http://[fd12:3456:789a::1]/")
            as UrlSanitizer.ParseOutcome.Valid).info
        assertTrue(ipv6Ula.warnings.isLocalNetworkOrLoopback)

        val ipv6Public = (UrlSanitizer.parseHttpOrHttpsUrl("https://[2001:db8::1]/")
            as UrlSanitizer.ParseOutcome.Valid).info
        assertTrue(ipv6Public.warnings.isIpLiteral)
        assertFalse(ipv6Public.warnings.isLocalNetworkOrLoopback)

        // RFC 4291: "::" tidak boleh muncul saat sudah ada 8 grup eksplisit (0 grup terkompresi)
        assertTrue(
            UrlSanitizer.parseHttpOrHttpsUrl("http://[1:2:3:4:5:6:7:8::]/")
                is UrlSanitizer.ParseOutcome.Invalid,
        )
        assertTrue(
            UrlSanitizer.parseHttpOrHttpsUrl("http://[1:::2]/")
                is UrlSanitizer.ParseOutcome.Invalid,
        )
        assertTrue(
            UrlSanitizer.parseHttpOrHttpsUrl("http://[1::2::3]/")
                is UrlSanitizer.ParseOutcome.Invalid,
        )
    }

    @Test
    fun sanitizeIncomingExternalUrl_allowsOnlyHttpAndHttps() {
        assertEquals(
            "https://example.com/Path?q=1",
            UrlSanitizer.sanitizeIncomingExternalUrl("HTTPS://EXAMPLE.COM.:443/Path?q=1"),
        )
        assertEquals(
            "http://example.com/index.html",
            UrlSanitizer.sanitizeIncomingExternalUrl("HTTP://Example.COM:80/index.html"),
        )

        val rejected = listOf(
            null,
            "",
            "   ",
            "file:///etc/passwd",
            "content://com.android.providers/item/1",
            "javascript:alert(1)",
            "vbscript:msgbox(1)",
            "data:text/html,<script>alert(1)</script>",
            "blob:https://example.com/123",
            "intent://scan/#Intent;scheme=zxing;end",
            "about:blank",
        )
        rejected.forEach { url ->
            assertNull("Expected null for $url", UrlSanitizer.sanitizeIncomingExternalUrl(url))
        }
    }

    @Test
    fun extractOriginAndHostPortKeys_normalizeCaseAndDefaultPorts() {
        assertEquals(
            "https://example.com",
            UrlSanitizer.extractOriginKey("HTTPS://Example.COM:443/a/b"),
        )
        assertEquals(
            "https://example.com:8443",
            UrlSanitizer.extractOriginKey("https://Example.COM:8443/a/b"),
        )
        assertEquals(
            "http://localhost",
            UrlSanitizer.extractOriginKey("http://LocalHost:80/test"),
        )
        assertEquals(
            "example.com:443",
            UrlSanitizer.extractHostPortKey("https://Example.COM/a"),
        )
        assertEquals(
            "example.com:8443",
            UrlSanitizer.extractHostPortKey("https://Example.COM:8443/a"),
        )
        assertEquals(
            "[::1]:8080",
            UrlSanitizer.extractHostPortKey("http://[::1]:8080/a"),
        )
        assertEquals(
            "[::1]:443",
            UrlSanitizer.extractHostPortKey("https://[::1]/a"),
        )
        assertNotNull(UrlSanitizer.normalizeHostPortKey("EXAMPLE.COM:443"))
        assertNull(UrlSanitizer.normalizeHostPortKey("example.com"))
    }

    @Test
    fun stripCommonTrackingParams_removesTrackersWhilePreservingFunctionalParamsAndFragment() {
        val cleaned = UrlSanitizer.stripCommonTrackingParams(
            "https://example.com/search?utm_source=news&q=kestrel&fbclid=abc&page=2&gclid=xyz&mc_cid=1&mc_eid=2&igshid=9#section-2",
        )
        assertEquals("https://example.com/search?q=kestrel&page=2#section-2", cleaned)

        val onlyTrackers = UrlSanitizer.stripCommonTrackingParams(
            "https://example.com/post?utm_medium=social&fbclid=123#top",
        )
        assertEquals("https://example.com/post#top", onlyTrackers)

        val noQuery = "https://example.com/docs#intro"
        assertEquals(noQuery, UrlSanitizer.stripCommonTrackingParams(noQuery))
    }
}
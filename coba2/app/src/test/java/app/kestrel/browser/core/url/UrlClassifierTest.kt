package app.kestrel.browser.core.url

import app.kestrel.browser.core.model.MalformedUrlReason
import app.kestrel.browser.core.model.OmniboxInputResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlClassifierTest {

    @Test
    fun classifyOmniboxInput_handlesEmptyAndAboutBlank() {
        assertEquals(OmniboxInputResult.Empty, UrlClassifier.classifyOmniboxInput(""))
        assertEquals(OmniboxInputResult.Empty, UrlClassifier.classifyOmniboxInput("   "))
        assertEquals(OmniboxInputResult.Blank, UrlClassifier.classifyOmniboxInput("about:blank"))
        assertEquals(OmniboxInputResult.Blank, UrlClassifier.classifyOmniboxInput("ABOUT:BLANK"))
    }

    @Test
    fun classifyOmniboxInput_blocksDangerousSchemesEvenWithNumericPayloads() {
        val blockedCases = listOf(
            "javascript:alert(1)" to "javascript",
            "JaVaScRiPt:alert(1)" to "javascript",
            "javascript:12345" to "javascript",
            "data:999" to "data",
            "data:text/html,<script>alert(1)</script>" to "data",
            "file:///etc/passwd" to "file",
            "content://com.android.contacts/data/1" to "content",
            "blob:https://example.com/uuid" to "blob",
            "vbscript:msgbox(1)" to "vbscript",
            "about:config" to "about",
        )

        blockedCases.forEach { (input, expectedScheme) ->
            val result = UrlClassifier.classifyOmniboxInput(input)
            assertTrue("Expected BlockedScheme for $input but got $result", result is OmniboxInputResult.BlockedScheme)
            assertEquals(expectedScheme, (result as OmniboxInputResult.BlockedScheme).scheme)
        }
    }

    @Test
    fun classifyOmniboxInput_routesKnownExternalSchemesToExternalAppUriNeverHttp() {
        val externalCases = listOf(
            "tel:12345" to "tel",
            "sms:55512" to "sms",
            "mailto:user@example.com" to "mailto",
            "geo:37.77,-122.41" to "geo",
            "intent://scan/#Intent;scheme=zxing;end" to "intent",
        )

        externalCases.forEach { (input, expectedScheme) ->
            val result = UrlClassifier.classifyOmniboxInput(input)
            assertTrue("Expected ExternalAppUri for $input but got $result", result is OmniboxInputResult.ExternalAppUri)
            val ext = result as OmniboxInputResult.ExternalAppUri
            assertEquals(expectedScheme, ext.scheme)
            assertFalse(ext.rawUri.startsWith("http://"))
        }
    }

    @Test
    fun classifyOmniboxInput_classifiesDomainsLocalHostsAndPortsAsNavigate() {
        val cases = listOf(
            "example.com" to "http://example.com/",
            "sub.domain.co.id/path?q=1" to "http://sub.domain.co.id/path?q=1",
            "localhost:8080" to "http://localhost:8080/",
            "intranet:8080" to "http://intranet:8080/",
            "127.0.0.1:3000/health" to "http://127.0.0.1:3000/health",
            "192.168.1.1" to "http://192.168.1.1/",
            "[::1]:8080" to "http://[::1]:8080/",
            "аpple.com" to "http://xn--pple-43d.com/",
        )

        cases.forEach { (input, expectedUrl) ->
            val result = UrlClassifier.classifyOmniboxInput(input)
            assertTrue("Expected Navigate for $input but got $result", result is OmniboxInputResult.Navigate)
            val nav = result as OmniboxInputResult.Navigate
            assertEquals(expectedUrl, nav.url)
            assertFalse(nav.explicitScheme)
            assertFalse(nav.explicitHttp)
        }
    }

    @Test
    fun classifyOmniboxInput_distinguishesExplicitHttpVsHttpsSchemes() {
        val httpsNav = UrlClassifier.classifyOmniboxInput("HTTPS://Example.COM/Home")
        assertEquals(
            OmniboxInputResult.Navigate(
                url = "https://example.com/Home",
                explicitScheme = true,
                explicitHttp = false,
            ),
            httpsNav,
        )

        val httpNav = UrlClassifier.classifyOmniboxInput("http://example.com/legacy")
        assertEquals(
            OmniboxInputResult.Navigate(
                url = "http://example.com/legacy",
                explicitScheme = true,
                explicitHttp = true,
            ),
            httpNav,
        )
    }

    @Test
    fun classifyOmniboxInput_routesPlainQueriesAndTimeStringsToSearchWithPercent20() {
        val queries = listOf(
            "kestrel browser" to "https://duckduckgo.com/?q=kestrel%20browser",
            "cuaca" to "https://duckduckgo.com/?q=cuaca",
            "1+1" to "https://duckduckgo.com/?q=1%2B1",
            "3.14" to "https://duckduckgo.com/?q=3.14",
            "12:30" to "https://duckduckgo.com/?q=12%3A30",
        )

        queries.forEach { (input, expectedSearchUrl) ->
            val result = UrlClassifier.classifyOmniboxInput(input)
            assertTrue("Expected Search for $input but got $result", result is OmniboxInputResult.Search)
            val search = result as OmniboxInputResult.Search
            assertEquals(expectedSearchUrl, search.searchUrl)
            assertEquals(input, search.query)
        }

        // Template pencarian non-HTTPS ditolak dan jatuh kembali ke DuckDuckGo HTTPS
        val fallbackSearch = UrlClassifier.classifyOmniboxInput(
            raw = "privacy test",
            searchTemplate = "http://insecure-search.example/?q=%s",
        ) as OmniboxInputResult.Search
        assertEquals("https://duckduckgo.com/?q=privacy%20test", fallbackSearch.searchUrl)
    }

    @Test
    fun classifyOmniboxInput_rejectsUnsafeCharactersAndBackslashTricks() {
        val unsafe = listOf(
            "https://example.com/\u202E",
            "https://example.com/\u0000",
            "kestrel\nbrowser",
        )
        unsafe.forEach { input ->
            val result = UrlClassifier.classifyOmniboxInput(input)
            assertEquals(OmniboxInputResult.Invalid(MalformedUrlReason.UNSAFE_CHARACTERS), result)
        }

        val backslashExplicit = UrlClassifier.classifyOmniboxInput("https://trusted.com\\@evil.com")
        assertEquals(
            OmniboxInputResult.Invalid(MalformedUrlReason.BACKSLASH_IN_AUTHORITY),
            backslashExplicit,
        )

        val backslashBare = UrlClassifier.classifyOmniboxInput("trusted.com\\@evil.com")
        assertEquals(
            OmniboxInputResult.Invalid(MalformedUrlReason.BACKSLASH_IN_AUTHORITY),
            backslashBare,
        )
    }
}
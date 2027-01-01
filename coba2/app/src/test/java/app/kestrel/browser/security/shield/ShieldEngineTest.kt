package app.kestrel.browser.security.shield

import app.kestrel.browser.core.model.SessionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShieldEngineTest {

    @Test
    fun domainMatcher_matchesExactAndSubdomains_withStrictDotBoundary() {
        val matcher = DomainMatcher.fromEntries(
            listOf(
                ShieldRuleEntry("doubleclick.net", ShieldRuleCategory.ADVERTISING),
                ShieldRuleEntry("google-analytics.com", ShieldRuleCategory.ANALYTICS),
            ),
        )

        val exact = matcher.findBlockMatch("google-analytics.com")
        assertEquals(
            ShieldRuleEntry("google-analytics.com", ShieldRuleCategory.ANALYTICS),
            exact,
        )

        val sub1 = matcher.findBlockMatch("SSL.Google-Analytics.COM.")
        assertEquals(
            ShieldRuleEntry("google-analytics.com", ShieldRuleCategory.ANALYTICS),
            sub1,
        )

        val sub2 = matcher.findBlockMatch("stats.g.doubleclick.net")
        assertEquals(
            ShieldRuleEntry("doubleclick.net", ShieldRuleCategory.ADVERTISING),
            sub2,
        )

        // Strict batas titik: notdoubleclick.net TIDAK boleh cocok dengan doubleclick.net
        assertNull(matcher.findBlockMatch("notdoubleclick.net"))
        assertNull(matcher.findBlockMatch("mygoogle-analytics.com"))
    }

    @Test
    fun domainMatcher_exceptionRulesOverrideBlockedParentDomains() {
        val parsed = DomainMatcher.parseFilterLines(
            sequenceOf(
                "||tracker.example^",
                "@@||safe.tracker.example^",
            ),
            defaultCategory = ShieldRuleCategory.ANALYTICS,
        )
        val matcher = parsed.toDomainMatcher()

        assertEquals(
            ShieldRuleEntry("tracker.example", ShieldRuleCategory.ANALYTICS),
            matcher.findBlockMatch("ads.tracker.example"),
        )
        assertNull(matcher.findBlockMatch("safe.tracker.example"))
        assertNull(matcher.findBlockMatch("cdn.safe.tracker.example"))
    }

    @Test
    fun domainMatcher_parseFilterLines_supportsFormatsAndIgnoresInvalidLines() {
        val lines = sequenceOf(
            "! Title: Custom Kestrel Rules",
            "# Comment header",
            "[Adblock Plus 2.0]",
            "",
            "   ",
            "0.0.0.0 hostads.example.com # inline comment",
            "127.0.0.1 loopbackads.example.net",
            "0.0.0.0 localhost",
            "127.0.0.1 192.168.1.1",
            "||easylist-tracker.org^",
            "@@||allow.easylist-tracker.org^",
            "plain.telemetry.io",
            "||com^",
            "||*.wildcard.com^",
            "||example.com/ads/banner.js",
            "||example.com^\$third-party",
            "/regex-rule.*",
            "10.0.0.1",
        )

        val parsed = DomainMatcher.parseFilterLines(lines, ShieldRuleCategory.ADVERTISING)
        val matcher = parsed.toDomainMatcher()

        assertEquals(4, matcher.ruleCount)
        assertEquals(1, matcher.exceptionCount)

        assertEquals("hostads.example.com", matcher.findBlockMatch("hostads.example.com")?.domain)
        assertEquals("loopbackads.example.net", matcher.findBlockMatch("loopbackads.example.net")?.domain)
        assertEquals("easylist-tracker.org", matcher.findBlockMatch("sub.easylist-tracker.org")?.domain)
        assertEquals("plain.telemetry.io", matcher.findBlockMatch("plain.telemetry.io")?.domain)
        assertNull(matcher.findBlockMatch("allow.easylist-tracker.org"))
        assertNull(matcher.findBlockMatch("example.com"))
        assertNull(matcher.findBlockMatch("wildcard.com"))
    }

    @Test
    fun domainMatcher_areSameSite_handlesMultiLabelCcTldsAndIps() {
        assertTrue(DomainMatcher.areSameSite("www.toko.co.id", "img.toko.co.id"))
        assertTrue(DomainMatcher.areSameSite("TOKO.CO.ID", "cdn.api.toko.co.id"))
        assertFalse(DomainMatcher.areSameSite("toko.co.id", "evil.co.id"))

        assertTrue(DomainMatcher.areSameSite("sub.example.com", "api.example.com"))
        assertFalse(DomainMatcher.areSameSite("example.com", "other.com"))

        assertTrue(DomainMatcher.areSameSite("192.168.1.1", "192.168.1.1"))
        assertFalse(DomainMatcher.areSameSite("192.168.1.1", "192.168.1.2"))
        assertFalse(DomainMatcher.areSameSite("10.0.1.1", "192.168.1.1"))
    }

    @Test
    fun shieldEngine_allowsMainFrame_andAllowsFirstPartySubresources() {
        val engine = ShieldEngine()

        // Main frame tidak pernah diblokir oleh Shield meskipun domain ada di blocklist
        val mainFrameDecision = engine.evaluateRequest(
            sessionType = SessionType.NORMAL,
            pageUrl = "https://doubleclick.net/",
            requestUrl = "https://doubleclick.net/",
            isMainFrame = true,
        )
        assertEquals(ShieldDecision.Allow, mainFrameDecision)

        // Subresource first-party pada domain tracker itu sendiri tetap Allow
        val firstPartySubresource = engine.evaluateRequest(
            sessionType = SessionType.NORMAL,
            pageUrl = "https://doubleclick.net/info",
            requestUrl = "https://static.doubleclick.net/style.css",
            isMainFrame = false,
        )
        assertEquals(ShieldDecision.Allow, firstPartySubresource)

        // Subresource third-party pada situs normal harus diblokir
        val thirdPartyTracker = engine.evaluateRequest(
            sessionType = SessionType.NORMAL,
            pageUrl = "https://example.com/article",
            requestUrl = "https://stats.g.doubleclick.net/pixel?id=123",
            isMainFrame = false,
        )
        assertEquals(
            ShieldDecision.Block("doubleclick.net", ShieldRuleCategory.ADVERTISING),
            thirdPartyTracker,
        )
    }

    @Test
    fun shieldEngine_isolatesNormalAndPrivateAllowlists() {
        val engine = ShieldEngine()
        val pageUrl = "https://example.com/page"
        val trackerUrl = "https://www.google-analytics.com/analytics.js"

        // Allowlist pada PRIVATE tidak boleh membocorkan ke NORMAL
        assertTrue(engine.setSiteAllowlisted(SessionType.PRIVATE, "Example.COM", allowed = true))
        assertTrue(engine.isSiteAllowlisted(SessionType.PRIVATE, "example.com"))
        assertFalse(engine.isSiteAllowlisted(SessionType.NORMAL, "example.com"))

        assertEquals(
            ShieldDecision.Allow,
            engine.evaluateRequest(SessionType.PRIVATE, pageUrl, trackerUrl, isMainFrame = false),
        )
        assertTrue(
            engine.evaluateRequest(SessionType.NORMAL, pageUrl, trackerUrl, isMainFrame = false)
                is ShieldDecision.Block,
        )

        // Allowlist di NORMAL tetap bertahan saat sesi PRIVATE dibersihkan
        assertTrue(engine.setSiteAllowlisted(SessionType.NORMAL, "news.example.org", allowed = true))
        engine.clearSession(SessionType.PRIVATE)

        assertFalse(engine.isSiteAllowlisted(SessionType.PRIVATE, "example.com"))
        assertTrue(engine.isSiteAllowlisted(SessionType.NORMAL, "news.example.org"))
        assertTrue(
            engine.evaluateRequest(SessionType.PRIVATE, pageUrl, trackerUrl, isMainFrame = false)
                is ShieldDecision.Block,
        )
    }

    @Test
    fun shieldEngine_globalToggleAndNonHttpOrMalformedInputsAreSafe() {
        val engine = ShieldEngine()
        val pageUrl = "https://example.com/"
        val trackerUrl = "https://static.hotjar.com/c/hotjar.js"

        assertTrue(
            engine.evaluateRequest(SessionType.NORMAL, pageUrl, trackerUrl, isMainFrame = false)
                is ShieldDecision.Block,
        )

        engine.setGlobalEnabled(false)
        assertFalse(engine.isEnabledGlobally)
        assertEquals(
            ShieldDecision.Allow,
            engine.evaluateRequest(SessionType.NORMAL, pageUrl, trackerUrl, isMainFrame = false),
        )

        engine.setGlobalEnabled(true)
        val safeNonHttpOrMalformed = listOf(
            null,
            "",
            "   ",
            "data:image/png;base64,AAAA",
            "blob:https://example.com/1234",
            "about:blank",
            "not-a-valid-url",
            "https://:8080/x",
        )
        safeNonHttpOrMalformed.forEach { badReq ->
            assertEquals(
                ShieldDecision.Allow,
                engine.evaluateRequest(SessionType.NORMAL, pageUrl, badReq, isMainFrame = false),
            )
        }
    }

    @Test
    fun builtInShieldRules_hasNoDuplicates_andDoesNotBlockEssentialCdnsOrCoreSites() {
        val domains = BuiltInShieldRules.ENTRIES.map { it.domain }
        assertEquals(domains.size, domains.toSet().size)
        assertTrue("Expected curated count 80..120, was ${domains.size}", domains.size in 80..120)

        val engine = ShieldEngine()
        val essentialThirdParties = listOf(
            "https://www.gstatic.com/images/branding/logo.png",
            "https://fonts.googleapis.com/css2?family=Inter",
            "https://cdnjs.cloudflare.com/ajax/libs/app.js",
            "https://cdn.fastly.net/bundle.js",
            "https://github.githubassets.com/assets/app.js",
            "https://scontent.xx.fbcdn.net/v/image.jpg",
            "https://d1234.cloudfront.net/media.js",
            "https://a248.e.akamaihd.net/asset.css",
            "https://www.recaptcha.net/recaptcha/api.js",
            "https://js.hcaptcha.com/1/api.js",
            "https://duckduckgo.com/assets/common.js",
            "https://upload.wikimedia.org/wikipedia/commons/thumb.png",
        )

        essentialThirdParties.forEach { url ->
            assertEquals(
                "Essential asset $url must NOT be blocked",
                ShieldDecision.Allow,
                engine.evaluateRequest(
                    sessionType = SessionType.NORMAL,
                    pageUrl = "https://example.org/",
                    requestUrl = url,
                    isMainFrame = false,
                ),
            )
        }
    }
}
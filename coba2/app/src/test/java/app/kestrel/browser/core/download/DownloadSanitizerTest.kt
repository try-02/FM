package app.kestrel.browser.core.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadSanitizerTest {
    private val pageUrl = "https://example.com/files/index.html"

    @Test
    fun sanitizeFileName_prefersRfc5987ExtendedFilename() {
        val header = "attachment; filename=\"fallback.pdf\"; filename*=UTF-8''nama%20asli.pdf"
        assertEquals("nama asli.pdf", DownloadSanitizer.sanitizeFileName(header, pageUrl))
    }

    @Test
    fun sanitizeFileName_decodesRfc5987PercentEscapesIncludingDots() {
        val header = "attachment; filename*=UTF-8''laporan%20keuangan%2Epdf"
        assertEquals("laporan keuangan.pdf", DownloadSanitizer.sanitizeFileName(header, null))
    }

    @Test
    fun sanitizeFileName_supportsQuotedContentDispositionWithExtraParameters() {
        val header = "attachment; filename=\"my report.pdf\"; size=12345; creation-date=\"x\""
        assertEquals("my report.pdf", DownloadSanitizer.sanitizeFileName(header, null))
    }

    @Test
    fun sanitizeFileName_rejectsNonUtf8ExtendedCharsetAndFallsBackToPlain() {
        val header = "attachment; filename=\"fallback.pdf\"; filename*=iso-8859-1''nama.pdf"
        assertEquals("fallback.pdf", DownloadSanitizer.sanitizeFileName(header, null))
    }

    @Test
    fun sanitizeFileName_stripsPathTraversalSeparatorsAndEncodedSeparators() {
        assertEquals(
            "passwd",
            DownloadSanitizer.sanitizeFileName("attachment; filename=\"../../etc/passwd\"", null),
        )
        assertEquals(
            "evil.exe",
            DownloadSanitizer.sanitizeFileName(
                "attachment; filename=\"..\\..\\windows\\system32\\evil.exe\"",
                null,
            ),
        )
        assertEquals(
            "evil.exe",
            DownloadSanitizer.sanitizeFileName("attachment; filename=\"..%2f..%5cevil.exe\"", null),
        )
    }

    @Test
    fun sanitizeFileName_stripsBiDiOverrideAndControlCharacters() {
        val header = "attachment; filename=\"report\u202Egpj.exe\""
        val name = DownloadSanitizer.sanitizeFileName(header, null)
        assertEquals("reportgpj.exe", name)
        assertFalse(name.contains('\u202E'))
        assertTrue(DownloadSanitizer.isPotentiallyDangerousExtension(name, null))
        assertEquals(
            "evil.pdf",
            DownloadSanitizer.sanitizeFileName("attachment; filename=\"evil\u0000.pdf\"", null),
        )
    }

    @Test
    fun sanitizeFileName_removesForbiddenFilesystemCharactersAndEdgeDots() {
        assertEquals(
            "abcdfgh.pdf",
            DownloadSanitizer.sanitizeFileName("attachment; filename=\"a:b*c?d<f>g|h.pdf\"", null),
        )
        assertEquals(
            "report.pdf",
            DownloadSanitizer.sanitizeFileName("attachment; filename=\"  .report.pdf.  \"", null),
        )
        assertEquals(
            DownloadSanitizer.FALLBACK_FILE_NAME,
            DownloadSanitizer.sanitizeFileName("attachment; filename=\"...\"", null),
        )
    }

    @Test
    fun sanitizeFileName_limitsLengthTo120WhilePreservingExtension() {
        val longWithExtension = "a".repeat(150) + ".pdf"
        val limited = DownloadSanitizer.sanitizeFileName(
            "attachment; filename=\"$longWithExtension\"",
            null,
        )
        assertEquals(DownloadSanitizer.MAX_FILE_NAME_LENGTH, limited.length)
        assertTrue(limited.endsWith(".pdf"))

        val longWithoutExtension = "b".repeat(200)
        val truncated = DownloadSanitizer.sanitizeFileName(
            "attachment; filename=\"$longWithoutExtension\"",
            null,
        )
        assertEquals(DownloadSanitizer.MAX_FILE_NAME_LENGTH, truncated.length)
    }

    @Test
    fun sanitizeFileName_fallsBackToUrlPathThenToDownloadConstant() {
        assertEquals(
            "laporan tahunan.pdf",
            DownloadSanitizer.sanitizeFileName(
                null,
                "https://example.com/files/laporan%20tahunan.pdf?token=abc#frag",
            ),
        )
        assertEquals(
            DownloadSanitizer.FALLBACK_FILE_NAME,
            DownloadSanitizer.sanitizeFileName(null, "https://example.com/"),
        )
        assertEquals(DownloadSanitizer.FALLBACK_FILE_NAME, DownloadSanitizer.sanitizeFileName(null, null))
        // Null byte / UTF-8 malformed pada nama hasil decode wajib ditolak, bukan dipaksakan.
        assertEquals(
            DownloadSanitizer.FALLBACK_FILE_NAME,
            DownloadSanitizer.sanitizeFileName("attachment; filename*=UTF-8''evil%00.pdf", null),
        )
        assertEquals(
            DownloadSanitizer.FALLBACK_FILE_NAME,
            DownloadSanitizer.sanitizeFileName(null, "https://example.com/%FF%FE.pdf"),
        )
    }

    @Test
    fun sanitizeMimeType_acceptsSimpleAsciiTypeSubtypeOnly() {
        assertEquals("text/html", DownloadSanitizer.sanitizeMimeType("text/html; charset=utf-8"))
        assertEquals("application/pdf", DownloadSanitizer.sanitizeMimeType("APPLICATION/PDF"))
        val rejected = listOf(
            null,
            "",
            "   ",
            "html",
            "/html",
            "text/",
            "text/html/extra",
            "text/h tml",
            "text/html\u202E",
            "text/h\u0000tml",
        )
        rejected.forEach { raw ->
            assertEquals(DownloadSanitizer.FALLBACK_MIME_TYPE, DownloadSanitizer.sanitizeMimeType(raw))
        }
    }

    @Test
    fun isPotentiallyDangerousExtension_detectsExecutableExtensionsAndMimeTypes() {
        val dangerousNames = listOf(
            "app.apk", "bundle.apks", "split.apkm", "pack.xapk", "module.aab", "classes.dex",
            "lib.so", "tool.jar", "setup.EXE", "installer.msi", "run.sh", "job.bat",
            "script.ps1", "payload.js", "screen.scr", "image.dmg", "package.pkg",
        )
        dangerousNames.forEach { name ->
            assertTrue("Expected dangerous: $name", DownloadSanitizer.isPotentiallyDangerousExtension(name, null))
        }
        listOf("photo.jpg", "document.pdf", "notes.txt", "archive.zip").forEach { name ->
            assertFalse("Expected safe: $name", DownloadSanitizer.isPotentiallyDangerousExtension(name, null))
        }
        assertTrue(
            DownloadSanitizer.isPotentiallyDangerousExtension(
                "innocent.bin",
                "application/vnd.android.package-archive",
            ),
        )
        assertTrue(DownloadSanitizer.isPotentiallyDangerousExtension("file.bin", "application/x-msdownload"))
        assertTrue(DownloadSanitizer.isPotentiallyDangerousExtension("file.txt", "application/x-sh"))
        assertFalse(DownloadSanitizer.isPotentiallyDangerousExtension("file.pdf", "application/pdf"))
    }

    @Test
    fun isEligibleDownloadUrl_acceptsOnlyHttpAndHttps() {
        assertTrue(DownloadSanitizer.isEligibleDownloadUrl("https://example.com/a.pdf"))
        assertTrue(DownloadSanitizer.isEligibleDownloadUrl("http://example.com/a.pdf"))
        val rejected = listOf(
            null,
            "",
            "   ",
            "data:application/pdf;base64,AAAA",
            "blob:https://example.com/uuid",
            "file:///sdcard/secret.pdf",
            "content://com.example/item/1",
            "javascript:alert(1)",
            "about:blank",
            "https://trusted.com\\@evil.com/a.pdf",
        )
        rejected.forEach { url ->
            assertFalse("Expected ineligible: $url", DownloadSanitizer.isEligibleDownloadUrl(url))
        }
    }

    @Test
    fun evaluateRedirect_rejectsHttpsToHttpDowngrade() {
        assertEquals(
            DownloadRedirectDecision.RejectDowngrade,
            DownloadSanitizer.evaluateRedirect("https://example.com/a", "http://example.com/b"),
        )
    }

    @Test
    fun evaluateRedirect_rejectsPublicHostToLoopbackOrPrivateNetwork() {
        val localTargets = listOf(
            "https://127.0.0.1/f.pdf",
            "https://10.0.0.5/f.pdf",
            "https://192.168.1.1/f.pdf",
            "https://169.254.10.20/f.pdf",
            "https://[::1]/f.pdf",
            "https://printer.local/f.pdf",
        )
        localTargets.forEach { target ->
            assertEquals(
                "Expected RejectLocalTarget for $target",
                DownloadRedirectDecision.RejectLocalTarget,
                DownloadSanitizer.evaluateRedirect("https://example.com/a", target),
            )
        }
        // Lokal -> lokal tetap diizinkan (aturan hanya melindungi lompatan publik -> lokal).
        assertTrue(
            DownloadSanitizer.evaluateRedirect("http://192.168.1.1/", "http://192.168.1.2/f")
            is DownloadRedirectDecision.Allow,
        )
    }

    @Test
    fun evaluateRedirect_resolvesRelativeAndProtocolRelativeLocations() {
        assertEquals(
            DownloadRedirectDecision.Allow("https://example.com/other/file.pdf"),
            DownloadSanitizer.evaluateRedirect("https://example.com/dir/page", "/other/file.pdf"),
        )
        assertEquals(
            DownloadRedirectDecision.Allow("https://example.com/dir/next.pdf"),
            DownloadSanitizer.evaluateRedirect("https://example.com/dir/page", "next.pdf"),
        )
        assertEquals(
            DownloadRedirectDecision.Allow("https://cdn.example.com/f.pdf"),
            DownloadSanitizer.evaluateRedirect("https://example.com/a", "//cdn.example.com/f.pdf"),
        )
    }

    @Test
    fun evaluateRedirect_rejectsMalformedAndNonHttpLocations() {
        val rejected = listOf(
            null,
            "",
            "   ",
            "ftp://example.com/f.pdf",
            "data:application/pdf;base64,AAAA",
            "https://trusted.com\\@evil.com/f.pdf",
            "https://example.com/\u202Ef.pdf",
        )
        rejected.forEach { location ->
            assertEquals(
                "Expected RejectInvalid for $location",
                DownloadRedirectDecision.RejectInvalid,
                DownloadSanitizer.evaluateRedirect("https://example.com/a", location),
            )
        }
        assertEquals(
            DownloadRedirectDecision.RejectInvalid,
            DownloadSanitizer.evaluateRedirect("bukan-url", "https://example.com/b"),
        )
    }

    @Test
    fun shouldDropCredentialsOnRedirect_detectsSchemeHostAndPortChanges() {
        assertFalse(
            DownloadSanitizer.shouldDropCredentialsOnRedirect(
                "https://example.com/a",
                "https://example.com/b",
            ),
        )
        assertFalse(
            DownloadSanitizer.shouldDropCredentialsOnRedirect(
                "https://example.com:443/a",
                "https://example.com/b",
            ),
        )
        assertTrue(
            DownloadSanitizer.shouldDropCredentialsOnRedirect(
                "https://example.com/a",
                "https://cdn.example.com/b",
            ),
        )
        assertTrue(
            DownloadSanitizer.shouldDropCredentialsOnRedirect(
                "https://example.com/a",
                "https://example.com:8443/b",
            ),
        )
        assertTrue(
            DownloadSanitizer.shouldDropCredentialsOnRedirect(
                "https://example.com/a",
                "http://example.com/b",
            ),
        )
        assertTrue(DownloadSanitizer.shouldDropCredentialsOnRedirect(null, "https://example.com/b"))
    }
}
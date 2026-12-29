package com.muslimtj.app.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL
import java.util.Locale

class UpdateSpecTest {
    private val sha = "a".repeat(64)
    private fun manifest(
        extra: String = "",
        pkg: String = "com.muslimtj.app",
        cert: String = sha,
        url: String = "https://github.com/UMEDJON12/muslim-tj-updates/releases/download/v1.0.1/app.apk",
    ) =
        """{"schemaVersion":1,"variant":"standard","packageName":"$pkg","versionCode":2,"versionName":"1.0.1","minSdk":26,"sizeBytes":1000,
        "apkUrl":"$url","sha256":"$sha","signingCertificateSha256":"$cert","changelog":"plain",
        "releaseNotesByLanguage":{"en":"English","ru":"Русский","tg":"Тоҷикӣ"}$extra}"""

    @Test fun parsesLocalizedNotesAndExpectedCert() {
        val spec = UpdateSpec.parse(manifest(), "com.muslimtj.app", "muslim-tj-updates", "tg", sha)!!
        assertEquals(2L, spec.code)
        assertEquals("Тоҷикӣ", spec.notes)
        assertEquals("English", UpdateSpec.parse(manifest(), "com.muslimtj.app", "muslim-tj-updates", "fr", sha)!!.notes)
        assertTrue(spec.applicable(26))
        assertFalse(spec.applicable(25))
    }

    @Test fun ignoresTestOnlyManifest() {
        assertNull(UpdateSpec.parse(manifest(",\"testOnly\":true"), "com.muslimtj.app", "muslim-tj-updates", "en"))
    }

    @Test fun rejectsAnotherPackageHostVariantOrCert() {
        fun rejected(text: String, expectedCert: String? = null) = try {
            UpdateSpec.parse(text, "com.muslimtj.app", "muslim-tj-updates", "en", expectedCert)
            false
        } catch (_: IllegalArgumentException) {
            true
        }
        assertTrue(rejected(manifest(pkg = "other.app")))
        assertTrue(rejected(manifest(cert = "b".repeat(64)), sha))
        assertTrue(rejected(manifest(extra = ",\"variant\":\"full\"").replace("\"variant\":\"standard\",", "")))
        assertTrue(rejected(manifest(url = "http://github.com/UMEDJON12/muslim-tj-updates/releases/download/v1/app.apk")))
        assertTrue(rejected(manifest(url = "https://evil.example/UMEDJON12/muslim-tj-updates/releases/download/v1/app.apk")))
        assertTrue(rejected(manifest(url = "https://github.com/UMEDJON12/other-repo/releases/download/v1/app.apk")))
        assertTrue(rejected(manifest(url = "https://github.com/UMEDJON12/muslim-tj-updates/releases/download/v1/app.apk?x=1")))
        assertTrue(rejected(manifest(url = "https://github.com/UMEDJON12/muslim-tj-updates/releases/download/v1/sub/app.apk")))
        assertTrue(rejected(manifest(url = "https://github.com/UMEDJON12/muslim-tj-updates/releases/download/v1/../app.apk")))
        assertTrue(rejected("{}"))
        assertTrue(rejected("not json"))
    }

    @Test fun transportAllowsOnlyHttpsGitHubHosts() {
        assertTrue(UpdateTransport.allowed(URL("https://github.com/UMEDJON12/muslim-tj-updates/releases/latest/download/update.json")))
        assertTrue(UpdateTransport.allowed(URL("https://objects.githubusercontent.com/some/path")))
        assertTrue(UpdateTransport.allowed(URL("https://release-assets.githubusercontent.com/some/path")))
        assertFalse(UpdateTransport.allowed(URL("http://github.com/UMEDJON12/muslim-tj-updates")))
        assertFalse(UpdateTransport.allowed(URL("https://evil.example/update.json")))
        assertFalse(UpdateTransport.allowed(URL("https://user:pass@github.com/a")))
        assertFalse(UpdateTransport.allowed(URL("https://github.com:8443/a")))
        assertFalse(UpdateTransport.allowed(URL("https://github.com/a#frag")))
    }

    @Test fun progressFormatsRussianAndFilename() {
        val ru = Locale.forLanguageTag("ru")
        val text = UpdateProgress.describeInternal(ru, "ru", 2_097_152L, 6_291_456L, 4_000L, 2_097_152L)
        assertTrue(text.contains("Скачано"))
        assertTrue(text.contains("Осталось"))
        assertTrue(text.contains("Скорость"))
        assertEquals("Muslim-TJ-1.0.1-2.apk", UpdateProgress.filename("1.0.1", 2L))
        assertEquals(0, UpdateProgress.percent(0L, 100L))
        assertEquals(99, UpdateProgress.percent(999L, 1000L))
        assertEquals(100, UpdateProgress.percent(1000L, 1000L))
    }
}

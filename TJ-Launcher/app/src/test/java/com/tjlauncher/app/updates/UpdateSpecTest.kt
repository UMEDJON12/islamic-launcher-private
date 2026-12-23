package com.tjlauncher.app.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class UpdateSpecTest {
    private val sha = "a".repeat(64)
    private fun manifest(extra: String = "", pkg: String = "com.tjlauncher.app", url: String = "https://github.com/UMEDJON12/tj-launcher-updates/releases/download/v1.0.1/app.apk") =
        """{"schemaVersion":1,"packageName":"$pkg","versionCode":2,"versionName":"1.0.1","minSdk":26,"sizeBytes":1000,
        "apkUrl":"$url","sha256":"$sha","signingCertificateSha256":"$sha","changelog":"plain",
        "releaseNotesByLanguage":{"en":"English","ru":"Русский","tg":"Тоҷикӣ"}$extra}"""

    @Test fun parsesLocalizedNotes() {
        val spec = UpdateSpec.parse(manifest(), "com.tjlauncher.app", "tj-launcher-updates", "tg")!!
        assertEquals(2L, spec.code)
        assertEquals("Тоҷикӣ", spec.notes)
        assertEquals("English", UpdateSpec.parse(manifest(), "com.tjlauncher.app", "tj-launcher-updates", "fr")!!.notes)
        assertTrue(spec.applicable(26)); assertFalse(spec.applicable(25))
    }

    @Test fun ignoresTestOnlyManifest() {
        assertNull(UpdateSpec.parse(manifest(",\"testOnly\":true"), "com.tjlauncher.app", "tj-launcher-updates", "en"))
    }

    @Test fun rejectsAnotherPackageOrHost() {
        fun rejected(text: String) = try { UpdateSpec.parse(text, "com.tjlauncher.app", "tj-launcher-updates", "en"); false } catch (_: IllegalArgumentException) { true }
        assertTrue(rejected(manifest(pkg = "other.app")))
        assertTrue(rejected(manifest(url = "http://github.com/UMEDJON12/tj-launcher-updates/releases/download/v1/app.apk")))
        assertTrue(rejected(manifest(url = "https://evil.example/UMEDJON12/tj-launcher-updates/releases/download/v1/app.apk")))
        assertTrue(rejected(manifest(url = "https://github.com/UMEDJON12/other-repo/releases/download/v1/app.apk")))
        assertTrue(rejected(manifest(url = "https://github.com/UMEDJON12/tj-launcher-updates/releases/download/v1/app.apk?x=1")))
        assertTrue(rejected("{}"))
        assertTrue(rejected("not json"))
    }
}

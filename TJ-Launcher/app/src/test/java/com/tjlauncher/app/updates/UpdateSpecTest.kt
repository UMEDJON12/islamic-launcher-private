package com.tjlauncher.app.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSpecTest {
    private val sha = "a".repeat(64)
    private fun manifest(extra: String = "", pkg: String = "com.tjlauncher.app", url: String = "https://github.com/UMEDJON12/tj-launcher-updates/releases/download/v1.0.1/app.apk") =
        """{"schemaVersion":1,"packageName":"$pkg","versionCode":2,"versionName":"1.0.1","minSdk":26,"sizeBytes":1000,
        "apkUrl":"$url","sha256":"$sha","signingCertificateSha256":"$sha","changelog":"plain",
        "releaseNotesByLanguage":{"en":"English","ru":"Русский","tg":"Тоҷикӣ"}$extra}"""

    private fun parse(text: String) = UpdateSpec.parse(text, "com.tjlauncher.app", "tj-launcher-updates")

    @Test fun cachedManifestFollowsTheCurrentInterfaceLanguage() {
        val spec = parse(manifest())!!
        assertEquals(2L, spec.code)
        assertEquals("Тоҷикӣ", spec.notesFor("tg"))
        assertEquals("Русский", spec.notesFor("ru"))
        assertEquals("English", spec.notesFor("en"))
        assertEquals("Русский", spec.notesFor("ru-RU"))
        assertEquals("Тоҷикӣ", spec.notesFor("tg_TJ"))
        assertEquals("English", spec.notesFor("fr"))
    }

    @Test fun onlyNewerCompatibleReleasesCanBeOffered() {
        val spec = parse(manifest())!!
        assertTrue(spec.applicable(26, 1))
        assertFalse(spec.applicable(25, 1))
        assertFalse(spec.applicable(35, 2))
        assertFalse(spec.applicable(35, 3))
        assertNull(parse(manifest(",\"ready\":false")))
    }

    @Test fun oldManifestWithoutTranslationsCanStillShowChanges() {
        val text = manifest().replace("releaseNotesByLanguage", "unused")
        assertEquals("plain", parse(text)!!.notesFor("ru"))
        assertEquals("plain", parse(text.replace("changelog","notes"))!!.notesFor("tg"))
    }

    @Test fun emptyAndInvalidTranslationsNeverDisplayNull() {
        val text = manifest().replace("\"Тоҷикӣ\"", "null").replace("English", "  ")
        assertEquals("Русский", parse(text)!!.notesFor("tg"))
    }

    @Test fun ignoresTestOnlyManifest() {
        assertNull(UpdateSpec.parse(manifest(",\"testOnly\":true"), "com.tjlauncher.app", "tj-launcher-updates"))
    }

    @Test fun rejectsAnotherPackageOrHost() {
        fun rejected(text: String) = try { UpdateSpec.parse(text, "com.tjlauncher.app", "tj-launcher-updates"); false } catch (_: IllegalArgumentException) { true }
        assertTrue(rejected(manifest(pkg = "other.app")))
        assertTrue(rejected(manifest(url = "http://github.com/UMEDJON12/tj-launcher-updates/releases/download/v1/app.apk")))
        assertTrue(rejected(manifest(url = "https://evil.example/UMEDJON12/tj-launcher-updates/releases/download/v1/app.apk")))
        assertTrue(rejected(manifest(url = "https://github.com/UMEDJON12/other-repo/releases/download/v1/app.apk")))
        assertTrue(rejected(manifest(url = "https://github.com/UMEDJON12/tj-launcher-updates/releases/download/v1/app.apk?x=1")))
        assertTrue(rejected("{}"))
        assertTrue(rejected("not json"))
    }
}

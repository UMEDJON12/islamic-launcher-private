package com.tjlauncher.app.updates

import org.json.JSONObject
import java.net.URI

/** Public release metadata only. Another package, host, repository or unsigned preview is never installed. */
class UpdateSpec(
    val code: Long,
    val name: String,
    val minSdk: Int,
    val size: Long,
    val url: String,
    val sha256: String,
    val cert: String,
    private val translations: Map<String, String>,
    private val fallback: String,
) {
    fun applicable(sdk: Int, installedCode: Long) = sdk >= minSdk && code > installedCode

    // One cached update may be displayed in different languages without a second download.
    fun notesFor(language: String): String {
        val key = language.substringBefore('-').substringBefore('_').lowercase()
        return translations[key] ?: translations["en"] ?: translations["ru"] ?: translations["tg"] ?: fallback
    }

    companion object {
        const val MAX_SIZE = 300L * 1024 * 1024
        private val hex = Regex("[0-9a-f]{64}")

        fun apkUrlAllowed(url: String, repo: String): Boolean = try {
            val uri = URI(url)
            uri.scheme == "https" && uri.host == "github.com" && uri.port == -1 && uri.userInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null &&
                uri.rawPath.startsWith("/UMEDJON12/$repo/releases/download/") &&
                !uri.rawPath.contains("..") && uri.rawPath.endsWith(".apk")
        } catch (_: Exception) { false }

        /** Returns null for a test-only or unpublished manifest. Throws [IllegalArgumentException] for an unsafe one. */
        fun parse(text: String, installedPackage: String, repo: String): UpdateSpec? {
            val json = try { JSONObject(text) } catch (e: Exception) { throw IllegalArgumentException("Invalid update manifest") }
            require(json.optInt("schemaVersion") == 1) { "Unsupported update manifest" }
            require(json.optString("packageName") == installedPackage) { "Update belongs to another app" }
            if (json.optBoolean("testOnly", false) || !json.optBoolean("ready", true)) return null
            val code = json.optLong("versionCode")
            val name = json.optString("versionName")
            val minSdk = json.optInt("minSdk")
            val size = json.optLong("sizeBytes")
            val url = json.optString("apkUrl")
            val sha = json.optString("sha256").lowercase()
            val cert = json.optString("signingCertificateSha256").lowercase()
            val localized = json.optJSONObject("releaseNotesByLanguage")
            val translations = buildMap {
                for (lang in listOf("en", "ru", "tg")) {
                    val value = (localized?.opt(lang) as? String)?.trim().orEmpty()
                    if (value.isNotEmpty() && value.length <= 8000) put(lang, value)
                }
            }
            val fallback = (json.opt("changelog") as? String)?.takeIf { it.isNotBlank() }
                ?: (json.opt("notes") as? String).orEmpty()
            require(code > 0 && minSdk >= 1 && size in 1 until MAX_SIZE) { "Invalid update size or version" }
            require(name.isNotEmpty() && name.length <= 80 && fallback.length <= 8000) { "Invalid update text" }
            require(hex.matches(sha) && hex.matches(cert)) { "Invalid update checksum" }
            require(apkUrlAllowed(url, repo)) { "Update address is not allowed" }
            return UpdateSpec(code, name, minSdk, size, url, sha, cert, translations, fallback)
        }
    }
}

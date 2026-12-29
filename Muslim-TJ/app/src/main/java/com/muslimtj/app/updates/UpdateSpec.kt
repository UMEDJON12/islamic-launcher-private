package com.muslimtj.app.updates

import org.json.JSONObject
import java.net.URI
import java.util.Locale

/** Public release metadata only. Another package, host, repository or unsigned preview is never installed. */
class UpdateSpec(
    val code: Long,
    val name: String,
    val minSdk: Int,
    val size: Long,
    val url: String,
    val sha256: String,
    val cert: String,
    val notes: String,
) {
    fun applicable(sdk: Int) = sdk >= minSdk

    companion object {
        const val PACKAGE = "com.muslimtj.app"
        const val REPO = "muslim-tj-updates"
        const val CERT = "caf93999cd6506dfeeeaaadb9cb97413fefa833c6471402ca704e8dabb4723e8"
        const val URL = "https://github.com/UMEDJON12/$REPO/releases/latest/download/update.json"
        const val MAX_SIZE = 2_147_483_648L
        private val hex = Regex("[0-9a-f]{64}")

        fun apkUrlAllowed(url: String, repo: String): Boolean = try {
            val uri = URI(url)
            val prefix = "/UMEDJON12/$repo/releases/download/"
            val path = uri.rawPath
            uri.scheme == "https" &&
                uri.host == "github.com" &&
                uri.userInfo == null &&
                (uri.port == -1 || uri.port == 443) &&
                uri.rawQuery == null &&
                uri.rawFragment == null &&
                path != null &&
                path.startsWith(prefix) &&
                path.endsWith(".apk") &&
                !path.contains("/../") &&
                !path.contains("/./") &&
                !path.contains('\\') &&
                uri.normalize() == uri &&
                path.substring(prefix.length).split("/").size == 2
        } catch (_: Exception) {
            false
        }

        private fun notes(json: JSONObject, lang: String): String {
            val byLanguage = json.optJSONObject("releaseNotesByLanguage")
            if (byLanguage != null) {
                for (key in listOf(lang, "en", "ru")) {
                    val value = byLanguage.opt(key)
                    if (value is String && value.isNotBlank() && value.length <= 8000) return value
                }
            }
            return json.optString("releaseNotes", json.optString("changelog", json.optString("notes", "")))
        }

        /**
         * Returns null for a test-only manifest.
         * Throws [IllegalArgumentException] for an unsafe or malformed manifest.
         */
        fun parse(
            text: String,
            installedPackage: String,
            repo: String,
            lang: String,
            expectedCert: String? = null,
        ): UpdateSpec? {
            val json = try {
                JSONObject(text)
            } catch (_: Exception) {
                throw IllegalArgumentException("Invalid update manifest")
            }
            require(json.optInt("schemaVersion") == 1) { "Unsupported update manifest" }
            require(json.optString("packageName") == installedPackage) { "Update belongs to another app" }
            if (json.has("variant") && json.optString("variant") != "standard") {
                throw IllegalArgumentException("Update belongs to another app variant")
            }
            if (json.optBoolean("testOnly", false)) return null
            val code = json.optLong("versionCode")
            val name = json.optString("versionName")
            val minSdk = json.optInt("minSdk")
            val size = json.optLong("sizeBytes")
            val url = json.optString("apkUrl")
            val sha = json.optString("sha256").lowercase(Locale.ROOT)
            val cert = json.optString("signingCertificateSha256").lowercase(Locale.ROOT)
            val body = notes(json, lang)
            require(code > 0 && minSdk >= 1 && size in 1 until MAX_SIZE) { "Invalid update size or version" }
            require(name.isNotEmpty() && name.length <= 80 && body.length <= 8000) { "Invalid update text" }
            require(hex.matches(sha) && hex.matches(cert)) { "Invalid update checksum" }
            if (expectedCert != null) {
                require(cert.equals(expectedCert, ignoreCase = true)) { "Update signature mismatch" }
            }
            require(apkUrlAllowed(url, repo)) { "Update address is not allowed" }
            return UpdateSpec(code, name, minSdk, size, url, sha, cert, body)
        }
    }
}

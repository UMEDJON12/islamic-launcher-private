package com.islamiclauncher.app.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import com.islamiclauncher.app.core.PocoLayout
import java.io.File
import java.io.InputStream
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal object SiteIcons {
    private val link = Regex("""(?i)<link\b[^>]{1,4096}>""")
    private val attribute = Regex("""(?i)\s(rel|href)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")

    fun candidates(base: URL, html: String): List<String> {
        val declared = link.findAll(html).mapNotNull { tag ->
            val fields = attribute.findAll(tag.value).associate { match ->
                match.groupValues[1].lowercase() to match.groupValues.drop(2).joinToString("")
            }
            val rel = fields["rel"]?.lowercase()?.split(Regex("""\s+""")) ?: return@mapNotNull null
            val apple = rel.any { it == "apple-touch-icon" || it == "apple-touch-icon-precomposed" }
            if (!apple && "icon" !in rel) return@mapNotNull null
            val href = fields["href"]?.replace("&amp;", "&")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val url = runCatching { URL(base, href) }.getOrNull() ?: return@mapNotNull null
            if (url.protocol != "https" || url.userInfo != null || url.path.endsWith(".svg", true)) return@mapNotNull null
            (if (apple) 0 else 1) to url.toString()
        }.take(32).sortedBy { it.first }.map { it.second }.distinct().take(3).toList()
        return (declared + listOf(URL(base, "/apple-touch-icon.png").toString(), URL(base, "/favicon.ico").toString())).distinct()
    }

    private fun request(start: URL, limit: Int): Pair<URL, ByteArray>? {
        var url = start
        repeat(4) {
            if (Thread.currentThread().isInterrupted || url.protocol != "https" || url.userInfo != null ||
                url.host.isBlank() || url.port !in listOf(-1,443)) return null
            val connection = url.openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 2500
                connection.readTimeout = 3000
                connection.instanceFollowRedirects = false
                when (connection.responseCode) {
                    in 300..399 -> url = URL(url, connection.getHeaderField("Location") ?: return null)
                    in 200..299 -> return url to connection.inputStream.use { bounded(it, limit) }
                    else -> return null
                }
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    private fun bounded(input: InputStream, limit: Int): ByteArray {
        val bytes = ByteArray(limit)
        var at = 0
        while (at < limit) {
            val n = input.read(bytes, at, limit - at)
            if (n <= 0) break
            at += n
        }
        return bytes.copyOf(at)
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        // Some Android decoders only recognize the PNG payload of an ICO file.
        var start = 0
        if (bytes.size >= 22 && bytes[0].toInt() == 0 && bytes[1].toInt() == 0 && bytes[2].toInt() == 1 && bytes[3].toInt() == 0) {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            start = (0 until minOf(buffer.getShort(4).toInt(), (bytes.size - 6) / 16)).map {
                buffer.getInt(18 + 16 * it)
            }.lastOrNull { it in 6..bytes.size - 4 && buffer.getInt(it) == 0x474e5089 } ?: 0
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, start, bytes.size - start, options)
        if (options.outWidth !in 1..4096 || options.outHeight !in 1..4096) return null
        options.inJustDecodeBounds = false
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 256)
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        return BitmapFactory.decodeByteArray(bytes, start, bytes.size - start, options)
    }

    fun load(context: Context, address: String, manual: String): Bitmap? {
        if (manual.isNotEmpty() && manual != "original") {
            runCatching { context.contentResolver.openInputStream(Uri.parse(manual))?.use { decode(bounded(it, 8 shl 20)) } }
                .getOrNull()?.let { return it }
        }
        val valid = PocoLayout.webUrl(address) ?: return null
        val base = URL(valid.replaceFirst(Regex("^http:", RegexOption.IGNORE_CASE), "https:"))
        val name = MessageDigest.getInstance("SHA-256").digest(valid.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = AtomicFile(File(context.noBackupFilesDir, "site-icons/$name.png"))
        runCatching { decode(file.readFully()) }.getOrNull()?.let { return it }
        val page = runCatching { request(base, 160 * 1024) }.getOrNull()
        for (candidate in candidates(page?.first ?: base, page?.second?.decodeToString().orEmpty())) {
            val image = runCatching { request(URL(candidate), 1024 * 1024)?.second?.let(::decode) }.getOrNull() ?: continue
            runCatching {
                val out = file.startWrite()
                if (runCatching { image.compress(Bitmap.CompressFormat.PNG, 100, out) }.getOrDefault(false)) file.finishWrite(out)
                else file.failWrite(out)
            }
            return image
        }
        return null
    }
}

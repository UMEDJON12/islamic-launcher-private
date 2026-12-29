package com.muslimtj.app.updates

import android.content.Context
import com.muslimtj.app.core.tr
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern
import javax.net.ssl.SSLException

/** Bounded, cancellable HTTPS transport with resumable downloads, matching SmartVoice TJ. */
class UpdateTransport(
    private val context: Context?,
    private val factory: (URL) -> HttpURLConnection = { url -> url.openConnection() as HttpURLConnection },
    private val pause: (Long) -> Unit = { ms -> Thread.sleep(ms) },
) {
    interface Listener {
        fun phase(text: String)
        fun progress(stored: Long, size: Long, transferred: Long, elapsedMs: Long)
        fun event(stage: String, details: String)
    }

    class Cancel {
        private val cancelled = AtomicBoolean()
        @Volatile private var active: HttpURLConnection? = null

        fun get(): Boolean = cancelled.get()

        fun cancel() {
            cancelled.set(true)
            val connection = active ?: return
            Thread({
                try {
                    connection.disconnect()
                } catch (_: RuntimeException) {
                }
            }, "MuslimTjUpdateCancel").apply { isDaemon = true }.start()
        }

        fun check(message: String) {
            if (get()) throw InterruptedIOException(message)
        }

        fun bind(connection: HttpURLConnection, message: String) {
            active = connection
            if (get()) {
                connection.disconnect()
                check(message)
            }
        }

        fun clear(connection: HttpURLConnection) {
            if (active === connection) active = null
        }
    }

    class Failure(
        message: String,
        val retry: Boolean,
        val discard: Boolean,
        val retrySeconds: Int = 0,
    ) : IOException(message)

    private fun t(en: String, ru: String, tg: String): String =
        context?.tr(en, ru, tg) ?: en

    private fun open(
        address: String,
        offset: Long,
        end: Long,
        cancel: Cancel,
        listener: Listener,
        connectMs: Int = CONNECT_MS,
        readMs: Int = READ_MS,
    ): HttpURLConnection {
        var url = URL(address)
        val start = System.nanoTime()
        val cancelMsg = t("Download cancelled", "Скачивание отменено", "Зеркашӣ бекор карда шуд")
        for (redirect in 0 until 6) {
            cancel.check(cancelMsg)
            if (!allowed(url)) {
                throw Failure(
                    t("Update server is not allowed", "Недопустимый сервер обновлений", "Сервери навсозӣ номувофиқ аст"),
                    retry = false,
                    discard = false,
                )
            }
            val connection = factory(url)
            var returned = false
            try {
                connection.connectTimeout = connectMs
                connection.readTimeout = readMs
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", "MuslimTJ-Android-Updater")
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("Cache-Control", "no-cache")
                if (offset >= 0L) {
                    val endPart = if (end >= 0L) end.toString() else ""
                    connection.setRequestProperty("Range", "bytes=$offset-$endPart")
                }
                cancel.bind(connection, cancelMsg)
                listener.event(
                    "request",
                    "host=${url.host} redirect=$redirect offset=$offset connectTimeoutMs=$connectMs readTimeoutMs=$readMs",
                )
                val status = connection.responseCode
                cancel.check(cancelMsg)
                listener.event(
                    "response",
                    "host=${url.host} status=$status redirect=$redirect waitMs=${millis(start)} offset=$offset",
                )
                if (status in intArrayOf(301, 302, 303, 307, 308)) {
                    val next = connection.getHeaderField("Location")
                        ?: throw Failure(
                            t("Server did not provide an update file address", "Сервер не сообщил адрес файла обновления", "Сервер суроғаи файли навсозиро надод"),
                            retry = false,
                            discard = false,
                        )
                    url = URL(url, next)
                    continue
                }
                returned = true
                return connection
            } finally {
                if (!returned) {
                    cancel.clear(connection)
                    connection.disconnect()
                }
            }
        }
        throw Failure(
            t("Too many update redirects", "Слишком много перенаправлений обновления", "Аз ҳад зиёд равонакунии навсозӣ"),
            retry = false,
            discard = false,
        )
    }

    private fun http(connection: HttpURLConnection, apk: Boolean): Failure {
        val code = connection.responseCode
        val delay = runCatching {
            connection.getHeaderField("Retry-After")?.trim()?.toInt()?.coerceIn(0, 10) ?: 0
        }.getOrDefault(0)
        val retry = code == 408 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504 || (apk && code == 404)
        val msg = if (code == 404) {
            t("Update file is temporarily unavailable on the server", "Файл обновления временно недоступен на сервере", "Файли навсозӣ муваққатан дар сервер дастнорас аст")
        } else {
            t("Update server returned HTTP $code", "Сервер обновлений вернул код $code", "Сервери навсозӣ рамзи $code баргардонд")
        }
        return Failure(msg, retry = retry, discard = false, retrySeconds = delay)
    }

    private fun retry(error: IOException, attempt: Int, cancel: Cancel, listener: Listener) {
        val cancelMsg = t("Download cancelled", "Скачивание отменено", "Зеркашӣ бекор карда шуд")
        cancel.check(cancelMsg)
        val canRetry = retryable(error)
        listener.event("failure", "attempt=$attempt type=${error.javaClass.simpleName} retryable=$canRetry")
        if (attempt >= ATTEMPTS || !canRetry) throw error
        listener.phase(
            t(
                "Connection interrupted. Retry ${attempt + 1} of $ATTEMPTS…",
                "Связь прервана. Повторная попытка ${attempt + 1} из $ATTEMPTS…",
                "Алоқа қатъ шуд. Кӯшиши такрорӣ ${attempt + 1} аз $ATTEMPTS…",
            )
        )
        val wait = if (error is Failure && error.retrySeconds > 0) {
            error.retrySeconds * 1000L
        } else if (attempt == 1) 1000L else 3000L
        var done = 0L
        while (done < wait) {
            cancel.check(cancelMsg)
            try {
                pause(minOf(100L, wait - done))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException(t("Wait interrupted", "Ожидание прервано", "Интизорӣ қатъ шуд"))
            }
            done += 100L
        }
    }

    private fun identity(connection: HttpURLConnection) {
        val encoding = connection.getHeaderField("Content-Encoding")
        if (!encoding.isNullOrEmpty() && !encoding.equals("identity", ignoreCase = true)) {
            throw Failure(
                t("Server changed the APK encoding during transfer", "Сервер изменил формат APK при передаче", "Сервер шакли APK-ро ҳангоми интиқол тағйир дод"),
                retry = false,
                discard = true,
            )
        }
    }

    private fun length(connection: HttpURLConnection): Long =
        connection.getHeaderField("Content-Length")?.trim()?.toLongOrNull() ?: -1L

    private fun range(connection: HttpURLConnection): LongArray {
        val value = connection.getHeaderField("Content-Range").orEmpty()
        val matcher = CONTENT_RANGE.matcher(value)
        if (!matcher.matches()) {
            throw Failure(
                t("Server returned an invalid APK range", "Сервер вернул неверный диапазон APK", "Сервер ҳудуди нодурусти APK баргардонд"),
                retry = false,
                discard = true,
            )
        }
        return try {
            longArrayOf(matcher.group(1)!!.toLong(), matcher.group(2)!!.toLong(), matcher.group(3)!!.toLong())
        } catch (_: NumberFormatException) {
            throw Failure(
                t("Server returned an invalid APK range", "Сервер вернул неверный диапазон APK", "Сервер ҳудуди нодурусти APK баргардонд"),
                retry = false,
                discard = true,
            )
        }
    }

    /** Returns null only for a genuine HTTP 404 from the metadata endpoint. */
    fun metadata(address: String, cancel: Cancel, listener: Listener, limit: Int = 65_536): ByteArray? {
        val cancelMsg = t("Download cancelled", "Скачивание отменено", "Зеркашӣ бекор карда шуд")
        var attempt = 1
        while (true) {
            var connection: HttpURLConnection? = null
            try {
                listener.phase(t("Checking for updates…", "Проверяем обновления…", "Навсозиҳоро месанҷем…"))
                connection = open(address, -1L, -1L, cancel, listener)
                val status = connection.responseCode
                if (status == 404) return null
                if (status != 200) throw http(connection, apk = false)
                val bytes = ByteArrayOutputStream()
                connection.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        cancel.check(cancelMsg)
                        if (bytes.size() + read > limit) {
                            throw Failure(
                                t("Update manifest is too large", "Описание обновления слишком большое", "Тавсифи навсозӣ хеле калон аст"),
                                retry = false,
                                discard = false,
                            )
                        }
                        bytes.write(buffer, 0, read)
                    }
                }
                cancel.check(cancelMsg)
                return bytes.toByteArray()
            } catch (e: IOException) {
                retry(e, attempt, cancel, listener)
                attempt++
            } finally {
                if (connection != null) {
                    cancel.clear(connection)
                    connection.disconnect()
                }
            }
        }
    }

    /** Public readiness check: request one byte without pre-downloading the APK. */
    fun probe(spec: UpdateSpec, cancel: Cancel, listener: Listener) {
        val cancelMsg = t("Download cancelled", "Скачивание отменено", "Зеркашӣ бекор карда шуд")
        var attempt = 1
        while (true) {
            var connection: HttpURLConnection? = null
            try {
                connection = open(spec.url, 0L, 0L, cancel, listener)
                val status = connection.responseCode
                identity(connection)
                when (status) {
                    206 -> {
                        val r = range(connection)
                        if (r[0] != 0L || r[1] != 0L || r[2] != spec.size) {
                            throw Failure(
                                t("Server APK size does not match the manifest", "Размер APK на сервере отличается от описания", "Андозаи APK дар сервер аз тавсиф фарқ мекунад"),
                                retry = false,
                                discard = true,
                            )
                        }
                    }
                    200 -> {
                        val len = length(connection)
                        if (len >= 0L && len != spec.size) {
                            throw Failure(
                                t("Server APK size does not match the manifest", "Размер APK на сервере отличается от описания", "Андозаи APK дар сервер аз тавсиф фарқ мекунад"),
                                retry = false,
                                discard = true,
                            )
                        }
                    }
                    else -> throw http(connection, apk = true)
                }
                connection.inputStream.use { input ->
                    if (input.read() < 0) {
                        throw EOFException(t("Server returned an empty APK", "Сервер вернул пустой APK", "Сервер APK-и холӣ баргардонд"))
                    }
                }
                cancel.check(cancelMsg)
                listener.event("ready", "code=${spec.code} size=${spec.size}")
                return
            } catch (e: IOException) {
                retry(e, attempt, cancel, listener)
                attempt++
            } finally {
                if (connection != null) {
                    cancel.clear(connection)
                    connection.disconnect()
                }
            }
        }
    }

    /** Existing partial bytes belong only to the same SHA-256. All bytes are verified at the end. */
    fun download(spec: UpdateSpec, part: File, cancel: Cancel, listener: Listener) {
        val cancelMsg = t("Download cancelled", "Скачивание отменено", "Зеркашӣ бекор карда шуд")
        val start = System.nanoTime()
        var transferred = 0L
        var lastLog = 0L
        if (part.exists() && (!part.isFile || part.length() > spec.size)) discard(part)
        var attempt = 1
        while (true) {
            var connection: HttpURLConnection? = null
            var offset = if (part.isFile) part.length() else 0L
            try {
                cancel.check(cancelMsg)
                if (offset == spec.size) {
                    listener.phase(t("Verifying downloaded APK…", "Проверяем скачанный APK…", "APK-и зеркашишударо месанҷем…"))
                    verifyHash(part, spec, cancel)
                    listener.progress(offset, spec.size, transferred, millis(start))
                    return
                }
                listener.phase(
                    if (offset > 0L) {
                        val mb = offset / 1_048_576L
                        t(
                            "Connecting to server. Resuming from $mb MB…",
                            "Подключение к серверу. Продолжим с $mb МБ…",
                            "Пайвастшавӣ ба сервер. Идома аз $mb МБ…",
                        )
                    } else {
                        t("Connecting to server…", "Подключение к серверу…", "Пайвастшавӣ ба сервер…")
                    }
                )
                listener.event("connect", "attempt=$attempt stored=$offset size=${spec.size}")
                connection = open(spec.url, if (offset > 0L) offset else -1L, -1L, cancel, listener)
                val status = connection.responseCode
                identity(connection)
                val remaining = when {
                    status == 206 -> {
                        val r = range(connection)
                        if (r[0] != offset || r[1] != spec.size - 1L || r[2] != spec.size) {
                            throw Failure(
                                t("Server returned an invalid APK range", "Сервер вернул неверный диапазон APK", "Сервер ҳудуди нодурусти APK баргардонд"),
                                retry = false,
                                discard = true,
                            )
                        }
                        spec.size - offset
                    }
                    status == 200 -> {
                        if (offset > 0L) {
                            listener.event("range.ignored", "stored=$offset")
                            offset = 0L
                        }
                        spec.size
                    }
                    status == 416 && offset > 0L -> {
                        discard(part)
                        throw Failure(
                            t("Server rejected resume. Starting over", "Сервер не принял докачку. Начинаем заново", "Сервер идомаи зеркаширо қабул накард. Аз нав оғоз мекунем"),
                            retry = true,
                            discard = false,
                        )
                    }
                    else -> throw http(connection, apk = true)
                }
                val declared = length(connection)
                if (declared >= 0L && declared != remaining) {
                    throw Failure(
                        t("Server APK size does not match the manifest", "Размер APK на сервере отличается от описания", "Андозаи APK дар сервер аз тавсиф фарқ мекунад"),
                        retry = false,
                        discard = true,
                    )
                }
                val out = try {
                    FileOutputStream(part, offset > 0L)
                } catch (_: IOException) {
                    throw Failure(
                        t("Could not save APK. Check free storage", "Не удалось сохранить APK. Проверьте свободное место", "APK захира нашуд. Ҷойи холиро санҷед"),
                        retry = false,
                        discard = false,
                    )
                }
                var stored = offset
                listener.progress(stored, spec.size, transferred, millis(start))
                out.use { target ->
                    connection.inputStream.use { input ->
                        val block = ByteArray(131_072)
                        while (true) {
                            val read = input.read(block)
                            if (read < 0) break
                            cancel.check(cancelMsg)
                            if (stored + read > spec.size) {
                                throw Failure(
                                    t("APK size exceeds the manifest", "Размер APK превышает указанный в описании", "Андозаи APK аз тавсиф зиёд аст"),
                                    retry = false,
                                    discard = true,
                                )
                            }
                            try {
                                target.write(block, 0, read)
                            } catch (_: IOException) {
                                throw Failure(
                                    t("Could not save APK. Check free storage", "Не удалось сохранить APK. Проверьте свободное место", "APK захира нашуд. Ҷойи холиро санҷед"),
                                    retry = false,
                                    discard = false,
                                )
                            }
                            stored += read
                            transferred += read
                            val now = millis(start)
                            if (transferred == read.toLong()) listener.event("first.bytes", "waitMs=$now attempt=$attempt")
                            listener.progress(stored, spec.size, transferred, now)
                            if (now - lastLog >= 5000L || stored == spec.size) {
                                lastLog = now
                                listener.event("transfer", "stored=$stored size=${spec.size} transferred=$transferred elapsedMs=$now")
                            }
                        }
                    }
                    try {
                        target.fd.sync()
                    } catch (_: IOException) {
                        throw Failure(
                            t("Could not finish saving APK", "Не удалось завершить сохранение APK", "Анҷом додани захираи APK муяссар нашуд"),
                            retry = false,
                            discard = false,
                        )
                    }
                }
                if (stored != spec.size) {
                    throw EOFException(t("Connection dropped before APK finished", "Соединение прервано до конца APK", "Алоқа пеш аз анҷоми APK қатъ шуд"))
                }
                cancel.check(cancelMsg)
                listener.phase(t("Verifying downloaded APK…", "Проверяем скачанный APK…", "APK-и зеркашишударо месанҷем…"))
                verifyHash(part, spec, cancel)
                listener.event("complete", "size=$stored transferred=$transferred elapsedMs=${millis(start)}")
                return
            } catch (e: IOException) {
                if (e is Failure && e.discard) discard(part)
                retry(e, attempt, cancel, listener)
                attempt++
            } finally {
                if (connection != null) {
                    cancel.clear(connection)
                    connection.disconnect()
                }
            }
        }
    }

    private fun verifyHash(part: File, spec: UpdateSpec, cancel: Cancel) {
        val cancelMsg = t("Download cancelled", "Скачивание отменено", "Зеркашӣ бекор карда шуд")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(part).use { input ->
                val block = ByteArray(131_072)
                while (true) {
                    val read = input.read(block)
                    if (read < 0) break
                    cancel.check(cancelMsg)
                    digest.update(block, 0, read)
                }
            }
            val hex = digest.digest().joinToString("") { String.format(Locale.ROOT, "%02x", it.toInt() and 0xff) }
            if (part.length() != spec.size || !spec.sha256.equals(hex, ignoreCase = true)) {
                throw Failure(
                    t("APK checksum does not match. The file will not be installed", "Контрольная сумма APK не совпадает. Файл не будет установлен", "Суммаи назоратии APK мувофиқат намекунад. Файл насб карда намешавад"),
                    retry = false,
                    discard = true,
                )
            }
        } catch (_: java.security.NoSuchAlgorithmException) {
            throw Failure(
                t("Could not verify APK checksum", "Не удалось проверить контрольную сумму APK", "Санҷиши суммаи назоратии APK муяссар нашуд"),
                retry = false,
                discard = true,
            )
        }
    }

    private fun discard(part: File) {
        if (part.exists() && !part.delete()) {
            throw Failure(
                t("Could not remove the incomplete APK", "Не удалось удалить неполный APK", "Ҳазфи APK-и нопурра муяссар нашуд"),
                retry = false,
                discard = false,
            )
        }
    }

    companion object {
        const val CONNECT_MS = 30_000
        const val READ_MS = 45_000
        const val ATTEMPTS = 3
        private val CONTENT_RANGE = Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)")
        private val ALLOWED_HOSTS = setOf(
            "github.com",
            "api.github.com",
            "raw.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "objects.githubusercontent.com",
            "github-releases.githubusercontent.com",
        )

        fun allowed(url: URL): Boolean =
            url.protocol == "https" &&
                url.userInfo == null &&
                (url.port == -1 || url.port == 443) &&
                url.ref == null &&
                url.host in ALLOWED_HOSTS

        private fun retryable(error: IOException): Boolean =
            if (error is Failure) error.retry else error !is SSLException && error !is FileNotFoundException

        private fun millis(start: Long): Long = maxOf(0L, (System.nanoTime() - start) / 1_000_000L)

        fun explain(context: Context, error: Exception): String = when (error) {
            is SocketTimeoutException -> context.tr(
                "The server did not respond in time. Check your connection and try again.",
                "Сервер не ответил вовремя. Проверьте подключение и повторите скачивание.",
                "Сервер сари вақт ҷавоб надод. Пайвастро санҷед ва аз нав кӯшиш кунед.",
            )
            is UnknownHostException -> context.tr(
                "Could not find the update server. Check your internet connection.",
                "Не удалось найти сервер обновлений. Проверьте подключение к интернету.",
                "Сервери навсозӣ ёфт нашуд. Пайвасти интернетро санҷед.",
            )
            is SSLException -> context.tr(
                "Could not establish a secure connection to the update server.",
                "Не удалось установить защищённое соединение с сервером обновлений.",
                "Пайвасти амн бо сервери навсозӣ барқарор нашуд.",
            )
            is Failure -> error.message.orEmpty()
            is EOFException, is SocketException -> context.tr(
                "Connection to the server was interrupted. Try again.",
                "Соединение с сервером прервано. Повторите попытку.",
                "Пайваст бо сервер қатъ шуд. Аз нав кӯшиш кунед.",
            )
            else -> context.tr(
                "Could not finish the download. Check your connection and free storage.",
                "Не удалось завершить загрузку. Проверьте подключение и свободное место.",
                "Боргирӣ анҷом наёфт. Пайваст ва ҷойи холиро санҷед.",
            )
        }
    }
}

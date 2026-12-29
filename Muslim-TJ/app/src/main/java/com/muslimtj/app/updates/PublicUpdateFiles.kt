package com.muslimtj.app.updates

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import com.muslimtj.app.core.tr
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Public retained APKs in Download/Muslim TJ, with private verified snapshots for the system installer. */
object PublicUpdateFiles {
    const val SUBDIR = "Muslim TJ"
    const val FOLDER = "Download/$SUBDIR"
    const val SHARE_DIR = "app-update-share"
    const val INSTALL_APK_NAME = "Muslim-TJ-update.apk"
    private val APK_NAME_REGEX = Regex("Muslim-TJ-[A-Za-z0-9._-]+\\.apk")

    class Saved(val uri: Uri, val name: String)

    fun needsPermission(activity: Activity): Boolean =
        Build.VERSION.SDK_INT < 29 &&
            activity.checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE") != PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun directory(context: Context): File {
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).canonicalFile
        val dir = File(base, SUBDIR)
        if (!dir.mkdirs() && !dir.isDirectory) {
            throw IOException(context.tr("Could not create $FOLDER", "Не удалось создать $FOLDER", "$FOLDER сохта нашуд"))
        }
        if (dir.canonicalFile.parentFile != base) {
            throw IOException(context.tr("Invalid updates folder", "Недопустимая папка обновлений", "Ҷузвдони навсозӣ нодуруст аст"))
        }
        return dir
    }

    fun save(context: Context, verified: File, name: String, cancel: AtomicBoolean): Saved {
        if (!APK_NAME_REGEX.matches(name)) {
            throw IOException(context.tr("Invalid APK file name", "Недопустимое имя APK", "Номи нодурусти APK"))
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUBDIR")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException(context.tr("Could not save APK to Downloads", "Не удалось сохранить APK в загрузках", "APK дар боргириҳо захира нашуд"))
            var complete = false
            try {
                FileInputStream(verified).use { input ->
                    val out = resolver.openOutputStream(uri, "w")
                        ?: throw IOException(context.tr("Downloads are unavailable", "Загрузки недоступны", "Боргириҳо дастнорасанд"))
                    out.use { copy(context, input, it, cancel, verified.length()) }
                }
                if (cancel.get()) {
                    throw InterruptedIOException(context.tr("Download cancelled", "Скачивание отменено", "Зеркашӣ бекор карда шуд"))
                }
                val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                if (resolver.update(uri, ready, null, null) != 1) {
                    throw IOException(context.tr("Could not finish saving APK", "Не удалось завершить сохранение APK", "Анҷом додани захираи APK муяссар нашуд"))
                }
                complete = true
                val actual = runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                }.getOrNull() ?: name
                return Saved(uri, actual)
            } finally {
                if (!complete) runCatching { resolver.delete(uri, null, null) }
            }
        }
        val dir = directory(context)
        var file = File(dir, name)
        var n = 2
        while (!file.createNewFile()) {
            file = File(dir, "${name.removeSuffix(".apk")}-${n++}.apk")
        }
        var complete = false
        try {
            FileInputStream(verified).use { input ->
                FileOutputStream(file).use { out ->
                    copy(context, input, out, cancel, verified.length())
                    out.fd.sync()
                }
            }
            complete = true
            return Saved(Uri.fromFile(file), file.name)
        } finally {
            if (!complete) file.delete()
        }
    }

    private fun copy(context: Context, input: InputStream, out: OutputStream, cancel: AtomicBoolean, expected: Long) {
        val buffer = ByteArray(65_536)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (cancel.get()) {
                throw InterruptedIOException(context.tr("Download cancelled", "Скачивание отменено", "Зеркашӣ бекор карда шуд"))
            }
            total += read
            if (total > expected) {
                throw IOException(context.tr("APK size changed", "Размер APK изменился", "Андозаи APK тағйир ёфт"))
            }
            out.write(buffer, 0, read)
        }
        if (total != expected) {
            throw IOException(context.tr("APK download is incomplete", "APK загружен не полностью", "APK пурра бор нашудааст"))
        }
    }

    fun snapshot(context: Context, address: String, size: Long): File {
        val uri = Uri.parse(address)
        val scheme = uri.scheme
        if (scheme != "content" && scheme != "file") {
            throw IOException(context.tr("Invalid downloaded APK address", "Недопустимый адрес скачанного APK", "Суроғаи нодурусти APK-и зеркашишуда"))
        }
        if (scheme == "file") {
            val target = File(uri.path ?: throw IOException("Empty APK path")).canonicalFile
            if (target.parentFile != directory(context)) {
                throw IOException(context.tr("Invalid APK path", "Недопустимый путь APK", "Масири нодурусти APK"))
            }
        }
        val dir = File(File(context.cacheDir, SHARE_DIR), UUID.randomUUID().toString())
        if (!dir.mkdirs()) {
            throw IOException(context.tr("Could not prepare installation", "Не удалось подготовить установку", "Насб омода нашуд"))
        }
        val file = File(dir, INSTALL_APK_NAME)
        var done = false
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw FileNotFoundException(context.tr("APK was deleted. Download the update again.", "APK удалён. Скачайте обновление повторно.", "APK ҳазф шудааст. Навсозиро дубора зеркашӣ кунед."))
            input.use { source ->
                FileOutputStream(file).use { out ->
                    copy(context, source, out, AtomicBoolean(), size)
                    out.fd.sync()
                }
            }
            done = true
            return file
        } catch (_: FileNotFoundException) {
            throw FileNotFoundException(context.tr("APK was deleted or is unavailable. Download the update again.", "APK удалён или недоступен. Скачайте обновление повторно.", "APK ҳазф шудааст ё дастнорас аст. Навсозиро дубора зеркашӣ кунед."))
        } finally {
            if (!done) {
                file.delete()
                dir.delete()
            }
        }
    }

    fun openFolder(activity: Activity) {
        runCatching {
            val dir = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:${Environment.DIRECTORY_DOWNLOADS}/$SUBDIR",
            )
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(dir, "vnd.android.document/directory")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivity(intent)
            return
        }
        runCatching {
            activity.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
            Toast.makeText(
                activity,
                activity.tr("Open the $SUBDIR folder in Downloads", "Откройте папку $SUBDIR в загрузках", "Ҷузвдони $SUBDIR-ро дар боргириҳо кушоед"),
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        AlertDialog.Builder(activity)
            .setMessage(activity.tr("Open file manager: $FOLDER", "Откройте файловый менеджер: $FOLDER", "Менеҷери файлҳоро кушоед: $FOLDER"))
            .setPositiveButton(activity.tr("OK", "Хорошо", "Хуб"), null)
            .show()
    }
}

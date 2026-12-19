package com.islamiclauncher.app.core

import android.Manifest
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.islamiclauncher.app.diagnostics.Diagnostics
import java.io.File
import java.io.InputStream
import java.util.concurrent.Executors

internal const val EXPORT_STORAGE_REQUEST = 4090
private const val downloadFolder = "Исламский лаунчер"
private val exportWorker = Executors.newSingleThreadExecutor()

internal fun safeExportName(value: String) = value.replace(Regex("[^\\p{L}\\p{N}._ -]+"), "_")
    .trim(' ', '.').take(110).ifBlank { "application" }

internal fun BaseActivity.shareText(value: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, value)
    openSystem(Intent.createChooser(send, null))
}

internal fun BaseActivity.shareFile(filename: String, mime: String, folder: String, input: () -> InputStream) {
    runExport {
        val parent = File(cacheDir, folder).apply { mkdirs() }
        parent.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.deleteRecursively() }
        val staging = java.nio.file.Files.createTempDirectory(parent.toPath(), "share-").toFile()
        val file = File(staging, filename)
        try {
            input().use { source -> file.outputStream().use { source.copyTo(it) } }
        } catch (failure: Exception) {
            staging.deleteRecursively()
            throw failure
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri(filename, uri) }
        runOnUiThread { if (!isFinishing && !isDestroyed) openSystem(Intent.createChooser(send, null)) }
    }
}

internal fun BaseActivity.exportDownload(filename: String, mime: String, input: () -> InputStream) {
    val copy = {
        runExport {
            val saved = if (Build.VERSION.SDK_INT >= 29) mediaDownload(filename, mime, input)
                else legacyDownload(filename, input)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) feedback(
                    tr("Saved $saved", "Сохранено $saved", "$saved захира шуд"))
            }
        }
    }
    if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
        pendingDownload = copy
        requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), EXPORT_STORAGE_REQUEST)
    } else copy()
}

@android.annotation.TargetApi(29)
private fun BaseActivity.mediaDownload(filename: String, mime: String, input: () -> InputStream): String {
    val relative = "${Environment.DIRECTORY_DOWNLOADS}/$downloadFolder"
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = checkNotNull(contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    try {
        input().use { source -> checkNotNull(contentResolver.openOutputStream(uri, "w")).use { source.copyTo(it) } }
        val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        check(contentResolver.update(uri, published, null, null) > 0)
    } catch (failure: Exception) {
        runCatching { contentResolver.delete(uri, null, null) }
        throw failure
    }
    val name = runCatching {
        contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: filename
    return "$relative/$name"
}

@Suppress("DEPRECATION")
private fun legacyDownload(filename: String, input: () -> InputStream): String {
    val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), downloadFolder)
    check(directory.isDirectory || directory.mkdirs())
    val stem = filename.substringBeforeLast('.')
    val extension = filename.substringAfterLast('.')
    var file = File(directory, filename)
    var serial = 1
    while (!file.createNewFile()) file = File(directory, "$stem (${serial++}).$extension")
    try {
        input().use { source -> file.outputStream().use { source.copyTo(it) } }
    } catch (failure: Exception) {
        file.delete()
        throw failure
    }
    return "${Environment.DIRECTORY_DOWNLOADS}/$downloadFolder/${file.name}"
}

private fun BaseActivity.runExport(action: () -> Unit) {
    exportWorker.execute {
        try {
            action()
            Diagnostics.event("Export", "completed")
        } catch (failure: Exception) {
            Diagnostics.failure("Export", failure)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) feedback(tr("Could not export the file", "Не удалось подготовить файл",
                    "Омода кардани файл муяссар нашуд"))
            }
        }
    }
}

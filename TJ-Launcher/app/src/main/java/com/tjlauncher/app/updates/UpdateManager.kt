package com.tjlauncher.app.updates

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.tjlauncher.app.core.language
import com.tjlauncher.app.core.tr
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Checks the public updates repository, downloads a verified APK and hands it to the system installer. */
object UpdateManager {
    const val REPO = "tj-launcher-updates"
    const val APP_NAME = "TJ Launcher"
    private const val MANIFEST = "https://github.com/UMEDJON12/$REPO/releases/latest/download/update.json"
    private const val PREFS = "app_updates"
    private const val AUTO = "auto_check"
    private const val NOTIFIED = "notified_code"
    private const val CACHE_JSON = "verified_manifest"
    private const val CACHE_TIME = "verified_manifest_time"
    private const val CHANNEL = "app_updates"
    private const val NOTIFICATION = 740101
    private const val JOB = 740102
    private const val POLL_MS = 6L * 60 * 60 * 1000

    enum class Phase { IDLE, CHECKING, DOWNLOADING, VERIFYING, READY, INSTALLING }

    private val io = Executors.newSingleThreadExecutor()
    private val checks = Executors.newSingleThreadExecutor()
    private var checking = false
    private var manualCheck = false
    private var transferSerial = 0L
    private var availableAt = 0L
    private val completions = mutableListOf<() -> Unit>()
    @Volatile private var transfer: HttpURLConnection? = null
    @Volatile var background = false
        private set
    private val main = Handler(Looper.getMainLooper())
    @Volatile var phase = Phase.IDLE; private set
    @Volatile var available: UpdateSpec? = null; private set
    @Volatile var received = 0L; private set
    @Volatile var error: String? = null; private set
    @Volatile var upToDate = false; private set
    @Volatile private var cancelled = false
    @Volatile private var ready: File? = null
    @Volatile var listener: (() -> Unit)? = null
    @Volatile var progressListener: (() -> Unit)? = null

    private fun changed() { main.post { listener?.invoke(); UpdatePrompts.refresh() } }
    private fun progressChanged() { main.post { progressListener?.invoke(); UpdatePrompts.progress() } }
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun autoCheck(c: Context) = prefs(c).getBoolean(AUTO, true)
    fun setAutoCheck(c: Context, value: Boolean) {
        prefs(c).edit().putBoolean(AUTO, value).apply()
        if (value) {
            schedule(c)
            refresh(c)
        } else {
            c.getSystemService(JobScheduler::class.java).cancel(JOB)
            c.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
        }
    }

    fun percent(): Int {
        val total = available?.size ?: return 0
        if (total <= 0L) return 0
        return (received * 100 / total).toInt().coerceIn(0, 100)
    }

    @Suppress("DEPRECATION")
    private val SIGNING_FLAG = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    private fun installed(c: Context): PackageInfo = c.packageManager.getPackageInfo(c.packageName, SIGNING_FLAG)
    @Suppress("DEPRECATION")
    private fun codeOf(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    fun installedCode(c: Context): Long = codeOf(installed(c))
    fun installedName(c: Context): String = installed(c).versionName.orEmpty()

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val certificates = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return certificates?.map { hash(it.toByteArray()) }?.toSet().orEmpty()
    }

    private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            out.write(buffer, 0, count)
            if (out.size() > limit) throw IOException("Update manifest is too large")
        }
        return out.toByteArray()
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun validated(c: Context, text: String): UpdateSpec? {
        val spec = UpdateSpec.parse(text,c.packageName,REPO) ?: return null
        val own = installed(c)
        if (!spec.applicable(Build.VERSION.SDK_INT,codeOf(own))) return null
        if (spec.cert !in signers(own)) throw IOException("Update signature does not match the installed app")
        return spec
    }

    private fun fetch(c: Context): Pair<UpdateSpec?,String> {
        val connection = URL(MANIFEST).openConnection() as HttpURLConnection
        connection.useCaches = false
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Cache-Control", "no-cache")
        try {
            if (connection.responseCode == 404) return null to ""
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            val text = connection.inputStream.use { String(readLimited(it,65536),Charsets.UTF_8) }
            return validated(c,text) to text
        } finally { connection.disconnect() }
    }

    fun check(c: Context) = refresh(c,manual = true)

    fun currentOffer(): UpdateSpec? = available?.takeIf {
        phase == Phase.READY || UpdateVisit.fresh(System.currentTimeMillis(),availableAt)
    }

    /** Share a single metadata request between startup, the manual screen and JobScheduler.
     * Cache and network callbacks must never replace a transfer the user already started. */
    internal fun refresh(c: Context, manual: Boolean = false, done: (() -> Unit)? = null) {
        if ((!manual && !autoCheck(c)) || phase !in listOf(Phase.IDLE,Phase.CHECKING,Phase.READY)) {
            done?.invoke()
            return
        }
        if (done != null) completions.add(done)
        if (manual) {
            manualCheck = true
            error = null
            upToDate = false
            if (currentOffer() == null) phase = Phase.CHECKING
            changed()
        }
        if (checking) return
        checking = true
        val app = c.applicationContext
        val serial = transferSerial
        val restore = currentOffer() == null
        checks.execute {
            val storage = prefs(app)
            val time = storage.getLong(CACHE_TIME,0L)
            if (restore && UpdateVisit.fresh(System.currentTimeMillis(),time)) {
                val cached = runCatching { validated(app,storage.getString(CACHE_JSON,null).orEmpty()) }.getOrNull()
                if (cached != null) {
                    val saved = File(app.cacheDir,"updates/${cached.code}.apk")
                    val verified = saved.isFile && saved.length() == cached.size && runCatching {
                        val digest = MessageDigest.getInstance("SHA-256")
                        saved.inputStream().use { stream ->
                            val buffer = ByteArray(65536)
                            while (true) {
                                val n = stream.read(buffer)
                                if (n < 0) break
                                digest.update(buffer,0,n)
                            }
                        }
                        require(digest.digest().joinToString("") { "%02x".format(it) } == cached.sha256)
                        verifyApk(app,saved,cached)
                    }.isSuccess
                    main.post {
                        if (serial == transferSerial && (manualCheck || autoCheck(app))) {
                            available = cached
                            availableAt = time
                            upToDate = false
                            ready = saved.takeIf { verified }
                            phase = if (verified) Phase.READY else Phase.IDLE
                            changed()
                        }
                    }
                }
            }
            val result = runCatching { fetch(app) }
            main.post {
                val requested = manualCheck
                manualCheck = false
                checking = false
                if (serial == transferSerial && (requested || autoCheck(app)) &&
                    phase in listOf(Phase.IDLE,Phase.CHECKING,Phase.READY)) {
                    result.onSuccess { (spec,text) ->
                        availableAt = System.currentTimeMillis()
                        storage.edit().putString(CACHE_JSON,if (spec == null) null else text)
                            .putLong(CACHE_TIME,availableAt).apply()
                        if (spec?.code != available?.code || spec?.sha256 != available?.sha256 || ready?.isFile == false) {
                            ready?.delete()
                            ready = null
                        }
                        available = spec
                        upToDate = spec == null
                        error = null
                        if (spec != null && ready == null && !requested && listener == null && !UpdatePrompts.hasHost()) notifyAvailable(app,spec)
                    }.onFailure { e ->
                        if (currentOffer() == null) available = null
                        if (requested) error = e.message ?: e.javaClass.simpleName
                    }
                    phase = if (ready != null) Phase.READY else Phase.IDLE
                    changed()
                }
                val callbacks = completions.toList()
                completions.clear()
                callbacks.forEach { it() }
            }
        }
    }

    fun cancel() {
        if (phase != Phase.DOWNLOADING) return
        cancelled = true
        transfer?.let { connection -> Thread { runCatching { connection.disconnect() } }.start() }
    }

    internal fun sendToBackground(c: Context): Boolean {
        if (phase != Phase.DOWNLOADING && phase != Phase.VERIFYING) return false
        if (!background) background = UpdateDownloadService.start(c)
        changed()
        return background
    }

    internal fun backgroundFailed() {
        if (!background) return
        background = false
        changed()
    }

    fun download(c: Context) {
        val spec = available ?: return
        if (phase != Phase.IDLE) return
        transferSerial++
        background = false
        val app = c.applicationContext
        cancelled = false; error = null; received = 0; phase = Phase.DOWNLOADING; changed()
        io.execute {
            val dir = File(app.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val part = File(dir, "${spec.code}.part")
            val target = File(dir, "${spec.code}.apk")
            try {
                if (cancelled) throw IOException("cancelled")
                val connection = URL(spec.url).openConnection() as HttpURLConnection
                transfer = connection
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                try {
                    if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
                    val digest = MessageDigest.getInstance("SHA-256")
                    var lastReport = 0L
                    connection.inputStream.use { input ->
                        part.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (cancelled) throw IOException("cancelled")
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                digest.update(buffer, 0, count)
                                received += count
                                if (received > spec.size) throw IOException("The file is larger than announced")
                                val now = System.currentTimeMillis()
                                if (now - lastReport > 250) { lastReport = now; progressChanged() }
                            }
                        }
                    }
                    progressChanged()
                    if (cancelled) throw IOException("cancelled")
                    phase = Phase.VERIFYING; changed()
                    if (received != spec.size) throw IOException("The file size does not match")
                    if (digest.digest().joinToString("") { "%02x".format(it) } != spec.sha256) throw IOException("Checksum mismatch")
                } finally { transfer = null; connection.disconnect() }
                verifyApk(app, part, spec)
                if (!part.renameTo(target)) throw IOException("Cannot store the update")
                ready = target
                phase = Phase.READY
                if (background || (!UpdatePrompts.hasHost() && listener == null)) postReady(app, spec)
            } catch (e: Exception) {
                part.delete()
                if (!cancelled && background) {
                    post(app, app.tr("Download failed","Не удалось скачать обновление","Зеркашии навсозӣ ноком шуд"),
                        app.tr("Tap to try again.","Нажмите, чтобы повторить попытку.","Барои кӯшиши дубора зер кунед."), opener(app))
                }
                error = if (cancelled) null else (e.message ?: e.javaClass.simpleName)
                phase = Phase.IDLE
            } finally {
                UpdateDownloadService.stop(app)
                background = false
            }
            changed()
        }
    }

    private fun verifyApk(c: Context, file: File, spec: UpdateSpec) {
        val info = c.packageManager.getPackageArchiveInfo(file.path, SIGNING_FLAG)
            ?: throw IOException("The downloaded file is not a valid APK")
        if (info.packageName != c.packageName) throw IOException("The APK belongs to another app")
        if (codeOf(info) != spec.code) throw IOException("The APK version does not match")
        val own = signers(installed(c))
        val incoming = signers(info)
        if (incoming.isEmpty() || !incoming.all { it in own } || spec.cert !in incoming) throw IOException("The APK signature does not match")
    }

    fun canInstall(c: Context) = c.packageManager.canRequestPackageInstalls()
    fun permissionIntent(c: Context) = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))

    fun install(c: Context) {
        val file = ready ?: return
        if (phase != Phase.READY || !file.isFile) return
        val app = c.applicationContext
        transferSerial++
        phase = Phase.INSTALLING; error = null; changed()
        io.execute {
            try {
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(app.packageName)
                if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    file.inputStream().use { input -> session.openWrite("update.apk", 0, file.length()).use { out ->
                        input.copyTo(out); session.fsync(out)
                    } }
                    val intent = Intent(app, InstallResult::class.java).setPackage(app.packageName)
                    val pending = PendingIntent.getBroadcast(app, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                    session.commit(pending.intentSender)
                }
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
                phase = Phase.READY
                changed()
            }
        }
    }

    internal fun installFinished(c: Context, status: Int, message: String?) {
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> { phase = Phase.IDLE; available = null; ready = null }
            PackageInstaller.STATUS_FAILURE_ABORTED -> { phase = Phase.READY }
            else -> { error = message ?: "Install failed ($status)"; phase = Phase.READY }
        }
        changed()
    }

    class InstallResult : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(c: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { c.startActivity(confirm) } catch (_: Exception) {
                    val pending = PendingIntent.getActivity(c, 1, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    post(c, c.tr("Confirm the update", "Подтвердите обновление", "Навсозиро тасдиқ кунед"), c.tr("Tap to continue installing", "Нажмите, чтобы продолжить установку", "Барои идома додани насб зер кунед"), pending)
                }
                return
            }
            installFinished(c, status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }

    private fun channel(c: Context): NotificationManager {
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            c.tr("App updates", "Обновления приложения", "Навсозиҳои барнома"), NotificationManager.IMPORTANCE_DEFAULT))
        return manager
    }
    private fun opener(c: Context) = PendingIntent.getActivity(c, 2,
        Intent(c, UpdatesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun post(c: Context, title: String, text: String, pending: PendingIntent) {
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) return
        try {
            val manager = channel(c)
            manager.notify(NOTIFICATION, Notification.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(title).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(pending).build())
        } catch (_: RuntimeException) {}
    }
    private fun notifyAvailable(c: Context, spec: UpdateSpec) {
        if (!autoCheck(c) || prefs(c).getLong(NOTIFIED, 0) == spec.code) return
        prefs(c).edit().putLong(NOTIFIED, spec.code).apply()
        val notes = spec.notesFor(c.language().language)
        val hint = c.tr("Open the app to download and install it.", "Откройте приложение, чтобы скачать и установить.", "Барои зеркашӣ ва насб барномаро кушоед.")
        post(c, c.tr("$APP_NAME ${spec.name} is available", "Доступна версия $APP_NAME ${spec.name}", "Версияи $APP_NAME ${spec.name} дастрас аст"),
            if (notes.isBlank()) hint else "$notes\n\n$hint", opener(c))
    }
    private fun postReady(c: Context, spec: UpdateSpec) {
        post(c, c.tr("Update $APP_NAME ${spec.name} is ready", "Обновление $APP_NAME ${spec.name} скачано", "Навсозии $APP_NAME ${spec.name} зеркашӣ шуд"),
            c.tr("Tap to install.", "Нажмите, чтобы установить.", "Барои насб зер кунед."), opener(c))
    }

    /** Idempotent: the periodic job is created once and survives app restarts. */
    fun schedule(c: Context) {
        if (!autoCheck(c)) return
        val scheduler = c.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(JOB) != null) return
        scheduler.schedule(JobInfo.Builder(JOB, ComponentName(c, UpdateJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(POLL_MS).setPersisted(false).build())
    }

    class UpdateJob : JobService() {
        override fun onStartJob(params: JobParameters): Boolean {
            if (!autoCheck(this) || phase != Phase.IDLE) return false
            refresh(this) { jobFinished(params,false) }
            return true
        }
        override fun onStopJob(params: JobParameters) = false
    }
}

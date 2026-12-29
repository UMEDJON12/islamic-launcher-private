package com.muslimtj.app.updates

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.app.ProgressDialog
import android.content.ClipData
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.muslimtj.app.alarm_audio.AzanActivity
import com.muslimtj.app.core.tr
import com.muslimtj.app.diagnostics.Diagnostics
import com.muslimtj.app.islamic_tools.PrayerLockerActivity
import com.muslimtj.app.settings_backup.OnboardingActivity
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.lang.ref.WeakReference
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-app updater modeled after SmartVoice TJ (AppUpdates.java), strictly without any notifications.
 * All network, file copy, hashing and package parsing run off the UI thread.
 */
@Suppress("DEPRECATION")
object UpdateManager {
    const val APP_NAME = "Muslim TJ"
    const val AUTO = "updates_auto_check"
    const val DEFAULT_AUTO = false
    const val STORAGE_PERMISSION = 1002
    private const val PREFS = "app_updates"
    private const val POLL_MS = 60_000L
    private const val CACHE_MS = 86_400_000L
    private const val PARTIAL_DIR = "app-update-download"

    private val worker = Executors.newSingleThreadExecutor()
    private val checker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val checking = AtomicBoolean()
    private val downloading = AtomicBoolean()
    private val installing = AtomicBoolean()
    @Volatile private var downloadCancel = AtomicBoolean()
    @Volatile private var transferCancel: UpdateTransport.Cancel? = null

    private var host: WeakReference<Activity> = WeakReference(null)
    private var progress: ProgressDialog? = null
    private var checkProgress: ProgressDialog? = null
    private var updateDialog: AlertDialog? = null
    private var awaitingInstallPermission = false
    private var awaitingStorage: UpdateSpec? = null
    @Volatile private var downloadSpec: UpdateSpec? = null
    @Volatile private var received = 0L
    @Volatile private var elapsed = 0L
    @Volatile private var transferred = 0L
    @Volatile private var progressPhase = ""
    @Volatile private var lastAnnouncedQuarter = 0
    @Volatile private var lastAnnouncedPhase = ""

    private var visits: Visits? = null
    private var manualWait = false
    private var autoFailures = 0
    @Volatile private var checkCancel: UpdateTransport.Cancel? = null
    private var checkSerial = 0L

    private val poll = Runnable {
        val activity = host.get()
        if (!foreground(activity) || !autoCheck(activity!!)) return@Runnable
        if (!isSuppressed(activity) && !downloading.get() && !awaitingInstallPermission && awaitingStorage == null) {
            check(activity, false)
        }
        schedulePoll(POLL_MS)
    }

    private fun isSuppressed(activity: Activity): Boolean =
        activity is OnboardingActivity || activity is AzanActivity || activity is PrayerLockerActivity

    private fun alive(activity: Activity?): Boolean =
        activity != null && !activity.isFinishing && !activity.isDestroyed

    private fun foreground(activity: Activity?): Boolean =
        alive(activity) && (visits == null || visits!!.visible.contains(activity))

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun autoCheck(context: Context): Boolean =
        prefs(context).getBoolean(AUTO, DEFAULT_AUTO)

    fun setAutoCheck(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(AUTO, enabled).apply()
    }

    private fun schedulePoll(delay: Long) {
        main.removeCallbacks(poll)
        val activity = host.get()
        if (foreground(activity) && autoCheck(activity!!)) {
            main.postDelayed(poll, delay)
        }
    }

    @Suppress("DEPRECATION")
    private fun packageCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    private fun installedCode(context: Context): Long =
        packageCode(context.packageManager.getPackageInfo(context.packageName, 0))

    fun installedVersionName(context: Context): String =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")

    private fun announceOnce(activity: Activity?, key: String, text: String) {
        if (!alive(activity) || key == lastAnnouncedPhase || text.isBlank()) return
        lastAnnouncedPhase = key
        activity!!.window.peekDecorView()?.announceForAccessibility(text)
    }

    private fun message(activity: Activity?, title: String, text: String) {
        if (!alive(activity)) return
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(text)
            .setPositiveButton(activity!!.tr("OK", "Хорошо", "Хуб"), null)
            .show()
    }

    private fun dismissCheck() {
        checkProgress?.let { dialog ->
            runCatching { dialog.dismiss() }
            checkProgress = null
        }
    }

    private fun dismissProgress() {
        progress?.let { dialog ->
            runCatching { dialog.dismiss() }
            progress = null
        }
    }

    private fun dismissUpdateDialog() {
        updateDialog?.let { dialog ->
            runCatching { dialog.dismiss() }
            updateDialog = null
        }
    }

    private fun showCheck(activity: Activity) {
        if (!alive(activity) || checkProgress != null) return
        val dialog = ProgressDialog(activity).apply {
            setTitle(activity.tr("$APP_NAME updates", "Обновления $APP_NAME", "Навсозиҳои $APP_NAME"))
            setMessage(activity.tr("Checking for a new version…", "Проверяем наличие новой версии…", "Версияи навро месанҷем…"))
            setCancelable(true)
            setCanceledOnTouchOutside(false)
            setOnCancelListener {
                manualWait = false
                checkCancel?.cancel()
            }
            setButton(
                DialogInterface.BUTTON_NEGATIVE,
                activity.tr("Cancel", "Отмена", "Бекор кардан"),
            ) { _, _ ->
                manualWait = false
                checkCancel?.cancel()
            }
        }
        checkProgress = dialog
        dialog.show()
    }

    private fun progressText(context: Context, spec: UpdateSpec): String {
        val text = UpdateProgress.describe(context, received, spec.size, elapsed, transferred)
        val phase = progressPhase
        return if (phase.isEmpty()) text else "$phase\n$text"
    }

    private fun cancelDownload() {
        downloadCancel.set(true)
        transferCancel?.cancel()
    }

    private fun showProgress(activity: Activity, spec: UpdateSpec?) {
        if (!alive(activity) || spec == null || progress != null) return
        if (progressPhase.isEmpty()) {
            progressPhase = activity.tr("Connecting to server…", "Подключение к серверу…", "Пайвастшавӣ ба сервер…")
        }
        val dialog = ProgressDialog(activity).apply {
            setTitle(activity.tr("Downloading $APP_NAME ${spec.name}", "Скачивание $APP_NAME ${spec.name}", "Зеркашии $APP_NAME ${spec.name}"))
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = 100
            setProgressNumberFormat(null)
            setProgressPercentFormat(null)
            setMessage(progressText(activity, spec))
            setCancelable(true)
            setCanceledOnTouchOutside(false)
            setOnCancelListener { cancelDownload() }
            setButton(
                DialogInterface.BUTTON_NEGATIVE,
                activity.tr("Cancel", "Отмена", "Бекор кардан"),
            ) { _, _ -> cancelDownload() }
        }
        progress = dialog
        dialog.show()
        dialog.progress = UpdateProgress.percent(received, spec.size)
    }

    /** Tracks the whole app so navigation and rotation do not count as reopening the app. */
    private class Visits(initial: Activity) : Application.ActivityLifecycleCallbacks {
        val visible: MutableSet<Activity> = Collections.newSetFromMap(IdentityHashMap())
        var visit = 1L
        var claimed = 0L
        var offeredVisit = 0L
        var offeredCode = 0L
        var changing = false
        private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key != AUTO) return@OnSharedPreferenceChangeListener
            main.post {
                val activity = host.get()
                if (foreground(activity) && !isSuppressed(activity!!) && autoCheck(activity)) {
                    offerCached(activity, false)
                    check(activity, false)
                    schedulePoll(POLL_MS)
                } else {
                    main.removeCallbacks(poll)
                }
            }
        }

        init {
            visible.add(initial)
            initial.application.registerActivityLifecycleCallbacks(this)
            prefs(initial).registerOnSharedPreferenceChangeListener(listener)
        }

        fun claim(): Boolean {
            if (claimed == visit) return false
            claimed = visit
            return true
        }

        override fun onActivityStarted(activity: Activity) {
            if (visible.isEmpty() && !changing) visit++
            visible.add(activity)
            changing = false
        }

        override fun onActivityStopped(activity: Activity) {
            changing = activity.isChangingConfigurations
            visible.remove(activity)
            if (visible.isEmpty()) main.removeCallbacks(poll)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) {
            visible.remove(activity)
        }
    }

    fun resumed(activity: Activity) {
        if (isSuppressed(activity)) return
        host = WeakReference(activity)
        if (visits == null) visits = Visits(activity)
        val app = activity.applicationContext
        worker.execute { cleanupInstalled(app) }
        if (awaitingInstallPermission) {
            visits?.claim()
            awaitingInstallPermission = false
            if (activity.packageManager.canRequestPackageInstalls()) {
                installSaved(activity)
            }
            return
        }
        if (awaitingStorage != null) {
            visits?.claim()
            return
        }
        if (downloading.get()) {
            visits?.claim()
            showProgress(activity, downloadSpec)
            return
        }
        schedulePoll(POLL_MS)
        if (!autoCheck(activity)) return
        offerCached(activity, false)
        if (visits?.claim() == true) check(activity, false)
    }

    fun detach(activity: Activity) {
        if (host.get() === activity) {
            dismissProgress()
            dismissCheck()
            dismissUpdateDialog()
            host.clear()
        }
    }

    private fun diagnostics(app: Context): UpdateTransport.Listener = object : UpdateTransport.Listener {
        override fun phase(text: String) = Unit
        override fun progress(stored: Long, size: Long, transferred: Long, elapsedMs: Long) = Unit
        override fun event(stage: String, details: String) {
            Diagnostics.event("Update", "net.$stage", details)
        }
    }

    private fun downloadError(activity: Activity?, spec: UpdateSpec, text: String, kept: Boolean) {
        if (!alive(activity)) return
        val extra = if (kept) {
            activity!!.tr(
                "\nThe incomplete file was saved. Trying again will attempt to resume the download.",
                "\nНеполный файл сохранён. При повторе попробуем продолжить скачивание.",
                "\nФайли нопурра захира шуд. Ҳангоми такрор кӯшиш мекунем зеркаширо идома диҳем.",
            )
        } else ""
        AlertDialog.Builder(activity)
            .setTitle(activity!!.tr("Failed to download update", "Не удалось скачать обновление", "Зеркашии навсозӣ муяссар нашуд"))
            .setMessage(text + extra)
            .setPositiveButton(activity.tr("Retry", "Повторить", "Такрор")) { _, _ -> download(activity, spec) }
            .setNegativeButton(activity.tr("Later", "Позже", "Баъдтар"), null)
            .show()
    }

    private fun pendingMatches(context: Context, spec: UpdateSpec): Boolean {
        val p = prefs(context)
        return p.getLong("updates_pending_code", 0L) == spec.code &&
            spec.sha256.equals(p.getString("updates_pending_hash", ""), ignoreCase = true)
    }

    private fun offerCached(activity: Activity, manual: Boolean): Boolean {
        return try {
            val p = prefs(activity)
            val age = System.currentTimeMillis() - p.getLong("updates_cached_at", 0L)
            if (age < 0L || age > CACHE_MS) return false
            val json = p.getString("updates_cached_json", "").orEmpty()
            if (json.isEmpty()) return false
            val lang = activity.resources.configuration.locales[0].language
            val spec = UpdateSpec.parse(json, activity.packageName, UpdateSpec.REPO, lang, UpdateSpec.CERT)
                ?: return false
            if (spec.code <= installedCode(activity) || !spec.applicable(Build.VERSION.SDK_INT)) return false
            offer(activity, spec, manual)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun offer(current: Activity, spec: UpdateSpec, manual: Boolean) {
        if (!foreground(current) || isSuppressed(current) || downloading.get()) return
        val v = visits
        if (!manual && v != null && v.offeredVisit == v.visit && v.offeredCode == spec.code) return
        if (updateDialog?.isShowing == true) return
        if (v != null) {
            v.offeredVisit = v.visit
            v.offeredCode = spec.code
        }
        val alreadyDownloaded = pendingMatches(current, spec)
        val sizeText = UpdateProgress.fileSize(current, spec.size)
        val buttonLabel = if (alreadyDownloaded) {
            current.tr("Install downloaded", "Установить скачанное", "Насби зеркашишуда")
        } else {
            current.tr("Download update ($sizeText)", "Скачать обновление ($sizeText)", "Зеркашии навсозӣ ($sizeText)")
        }
        val title = current.tr("New version available: ${spec.name}", "Доступна новая версия: ${spec.name}", "Версияи нав дастрас аст: ${spec.name}")
        val body = spec.notes.ifBlank {
            current.tr("Update $APP_NAME to version ${spec.name}.", "Обновление $APP_NAME до версии ${spec.name}.", "Навсозии $APP_NAME то версияи ${spec.name}.")
        }
        updateDialog = AlertDialog.Builder(current)
            .setTitle(title)
            .setMessage(body)
            .setPositiveButton(buttonLabel) { _, _ ->
                if (pendingMatches(current, spec)) installSaved(current)
                else download(current, spec)
            }
            .setNegativeButton(current.tr("Later", "Позже", "Баъдтар"), null)
            .show()
    }

    fun check(activity: Activity, manual: Boolean) {
        if (!alive(activity)) return
        host = WeakReference(activity)
        if (visits == null) visits = Visits(activity)
        if (downloading.get()) {
            if (manual) showProgress(activity, downloadSpec)
            return
        }
        if (!manual && !autoCheck(activity)) return
        if (offerCached(activity, manual)) {
            if (manual) {
                manualWait = false
                dismissCheck()
            }
        } else if (manual) {
            manualWait = true
            showCheck(activity)
        }
        if (!checking.compareAndSet(false, true)) return
        val cancel = UpdateTransport.Cancel()
        checkCancel = cancel
        val app = activity.applicationContext
        val serial = ++checkSerial
        prefs(activity).edit().putLong("updates_last_check_ms", System.currentTimeMillis()).apply()
        val transport = UpdateTransport(app)
        checker.execute {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                val listener = diagnostics(app)
                val cancelMsg = app.tr("Download cancelled", "Скачивание отменено", "Зеркашӣ бекор карда шуд")
                val bytes = transport.metadata(UpdateSpec.URL, cancel, listener)
                var candidate: UpdateSpec? = null
                var resultText: String
                if (bytes == null) {
                    resultText = app.tr(
                        "A new version of $APP_NAME has not been published yet.",
                        "Новая версия $APP_NAME пока не опубликована.",
                        "Версияи нави $APP_NAME ҳанӯз нашр нашудааст.",
                    )
                    prefs(app).edit().remove("updates_cached_json").remove("updates_cached_at").apply()
                } else {
                    val json = String(bytes, StandardCharsets.UTF_8)
                    val lang = app.resources.configuration.locales[0].language
                    val parsed = UpdateSpec.parse(json, app.packageName, UpdateSpec.REPO, lang, UpdateSpec.CERT)
                    val currentName = installedVersionName(app)
                    resultText = app.tr(
                        "You have version $currentName installed. A newer version has not been published yet.",
                        "У вас установлена версия $currentName. Более новая версия пока не опубликована.",
                        "Шумо версияи $currentName доред. Версияи навтар ҳанӯз нашр нашудааст.",
                    )
                    if (parsed != null && parsed.code > installedCode(app)) {
                        if (parsed.applicable(Build.VERSION.SDK_INT)) {
                            candidate = parsed
                            if (!pendingMatches(app, parsed)) {
                                transport.probe(parsed, cancel, listener)
                            }
                        } else {
                            resultText = app.tr(
                                "Version ${parsed.name} requires Android API ${parsed.minSdk} or newer.",
                                "Для версии ${parsed.name} требуется Android API ${parsed.minSdk} или новее.",
                                "Барои версияи ${parsed.name} Android API ${parsed.minSdk} ё навтар лозим аст.",
                            )
                        }
                    }
                    cancel.check(cancelMsg)
                    prefs(app).edit()
                        .putString("updates_cached_json", json)
                        .putLong("updates_cached_at", System.currentTimeMillis())
                        .apply()
                }
                val finalSpec = candidate
                val finalText = resultText
                main.post {
                    if (serial != checkSerial) return@post
                    val wasManual = manualWait
                    manualWait = false
                    dismissCheck()
                    autoFailures = 0
                    val current = host.get()
                    if (!foreground(current) || cancel.get() || (!wasManual && !autoCheck(current!!))) return@post
                    if (finalSpec != null) {
                        offer(current!!, finalSpec, wasManual)
                    } else if (wasManual && !downloading.get()) {
                        message(
                            current,
                            current!!.tr("$APP_NAME updates", "Обновления $APP_NAME", "Навсозиҳои $APP_NAME"),
                            finalText,
                        )
                    }
                    schedulePoll(POLL_MS)
                }
            } catch (e: Exception) {
                if (!cancel.get()) Diagnostics.failure("Update", IOException(UpdateTransport.explain(app, e)))
                main.post {
                    if (serial != checkSerial) return@post
                    val wasManual = manualWait
                    manualWait = false
                    dismissCheck()
                    if (cancel.get()) return@post
                    if (wasManual) {
                        val current = host.get()
                        if (alive(current)) {
                            val errText = if (e is IllegalArgumentException && !e.message.isNullOrBlank()) {
                                e.message!!
                            } else {
                                UpdateTransport.explain(current!!, e)
                            }
                            message(
                                current,
                                current!!.tr("Failed to check for updates", "Не удалось проверить доступность обновления", "Санҷиши навсозӣ муяссар нашуд"),
                                errText,
                            )
                        }
                    }
                    autoFailures++
                    schedulePoll(if (autoFailures <= 2) 5_000L else POLL_MS)
                }
            } finally {
                checking.set(false)
                if (checkCancel === cancel) checkCancel = null
            }
        }
    }

    private fun download(activity: Activity, spec: UpdateSpec) {
        if (PublicUpdateFiles.needsPermission(activity)) {
            awaitingStorage = spec
            runCatching {
                activity.requestPermissions(arrayOf("android.permission.WRITE_EXTERNAL_STORAGE"), STORAGE_PERMISSION)
            }.onFailure { e ->
                awaitingStorage = null
                message(
                    activity,
                    activity.tr("Could not open Downloads", "Не удалось открыть загрузки", "Боргириҳо кушода нашуд"),
                    e.message.orEmpty(),
                )
            }
            return
        }
        if (!downloading.compareAndSet(false, true)) {
            Toast.makeText(
                activity,
                activity.tr("Update is already downloading", "Обновление уже скачивается", "Навсозӣ аллакай зеркашӣ мешавад"),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        host = WeakReference(activity)
        downloadSpec = spec
        val cancel = AtomicBoolean()
        downloadCancel = cancel
        val networkCancel = UpdateTransport.Cancel()
        transferCancel = networkCancel
        received = 0L
        elapsed = 0L
        transferred = 0L
        lastAnnouncedQuarter = 0
        lastAnnouncedPhase = ""
        val app = activity.applicationContext
        progressPhase = app.tr("Connecting to server…", "Подключение к серверу…", "Пайвастшавӣ ба сервер…")
        showProgress(activity, spec)
        announceOnce(activity, "start", app.tr("Download started", "Загрузка началась", "Зеркашӣ оғоз шуд"))
        val transport = UpdateTransport(app)
        worker.execute {
            var part: File? = null
            var file: File? = null
            var saved = false
            try {
                val partialDir = File(app.cacheDir, PARTIAL_DIR)
                if (!partialDir.isDirectory && !partialDir.mkdirs()) {
                    throw IOException(app.tr("Could not prepare download", "Не удалось подготовить скачивание", "Зеркашӣ омода нашуд"))
                }
                val partFile = File(partialDir, "${spec.code}-${spec.sha256}.part")
                part = partFile
                val partPattern = Regex("[0-9]+-[a-f0-9]{64}\\.part")
                partialDir.listFiles()?.forEach { old ->
                    if (old != partFile && old.isFile && partPattern.matches(old.name)) old.delete()
                }
                transport.download(spec, partFile, networkCancel, object : UpdateTransport.Listener {
                    private var lastUpdate = -1000L

                    override fun phase(text: String) {
                        progressPhase = text
                        main.post {
                            if (downloadSpec === spec) {
                                progress?.setMessage(progressText(app, spec))
                            }
                        }
                    }

                    override fun event(stage: String, details: String) {
                        Diagnostics.event("Update", "net.$stage", details)
                    }

                    override fun progress(stored: Long, size: Long, transferredBytes: Long, elapsedMs: Long) {
                        received = stored
                        elapsed = elapsedMs
                        transferred = transferredBytes
                        progressPhase = ""
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastUpdate >= 1000L || stored == size) {
                            lastUpdate = now
                            val pct = UpdateProgress.percent(stored, size)
                            main.post {
                                if (downloadSpec === spec) {
                                    progress?.let { dialog ->
                                        dialog.progress = pct
                                        dialog.setMessage(progressText(app, spec))
                                    }
                                    val quarter = pct / 25
                                    if (quarter > lastAnnouncedQuarter && quarter in 1..4) {
                                        lastAnnouncedQuarter = quarter
                                        val announced = quarter * 25
                                        announceOnce(
                                            host.get(),
                                            "q:$announced",
                                            app.tr("Downloaded $announced%", "Скачано $announced%", "Зеркашӣ шуд $announced%"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                })
                val verifyingMsg = app.tr(
                    "Verifying APK signature and saving to ${PublicUpdateFiles.FOLDER}…",
                    "Проверяем подпись APK и сохраняем в ${PublicUpdateFiles.FOLDER}…",
                    "Имзои APK-ро месанҷем ва дар ${PublicUpdateFiles.FOLDER} захира мекунем…",
                )
                main.post {
                    progress?.setMessage(verifyingMsg)
                    announceOnce(host.get(), "verify", verifyingMsg)
                }
                try {
                    verify(app, partFile, spec.code, spec.sha256, spec.size)
                } catch (invalid: Exception) {
                    partFile.delete()
                    throw UpdateTransport.Failure(invalid.message.orEmpty(), retry = false, discard = true)
                }
                if (cancel.get()) {
                    throw InterruptedIOException(app.tr("Download cancelled", "Скачивание отменено", "Зеркашӣ бекор карда шуд"))
                }
                val shareDir = File(File(app.cacheDir, PublicUpdateFiles.SHARE_DIR), UUID.randomUUID().toString())
                if (!shareDir.mkdirs()) {
                    throw IOException(app.tr("Could not prepare verified APK", "Не удалось подготовить проверенный APK", "APK-и санҷидашуда омода нашуд"))
                }
                val staged = File(shareDir, PublicUpdateFiles.INSTALL_APK_NAME)
                if (!partFile.renameTo(staged)) {
                    throw IOException(app.tr("Could not prepare verified APK", "Не удалось подготовить проверенный APK", "APK-и санҷидашуда омода нашуд"))
                }
                file = staged
                part = null
                val publicFile = PublicUpdateFiles.save(app, staged, UpdateProgress.filename(spec.name, spec.code), cancel)
                val committed = prefs(app).edit()
                    .putString("updates_pending_uri", publicFile.uri.toString())
                    .putString("updates_pending_name", publicFile.name)
                    .putString("updates_pending_path", staged.absolutePath)
                    .putString("updates_pending_hash", spec.sha256)
                    .putLong("updates_pending_code", spec.code)
                    .putLong("updates_pending_size", spec.size)
                    .commit()
                if (!committed) {
                    throw IOException(
                        app.tr(
                            "APK was saved to ${PublicUpdateFiles.FOLDER}, but installation state could not be stored",
                            "APK сохранён в ${PublicUpdateFiles.FOLDER}, но не удалось запомнить установку",
                            "APK дар ${PublicUpdateFiles.FOLDER} захира шуд, вале ҳолати насб сабт нашуд",
                        )
                    )
                }
                saved = true
                val verified = staged
                main.post {
                    if (downloadCancel !== cancel) return@post
                    dismissProgress()
                    val current = host.get()
                    if (!alive(current)) return@post
                    if (cancel.get()) {
                        message(
                            current,
                            current!!.tr("APK saved", "APK сохранён", "APK захира шуд"),
                            current.tr(
                                "The file is in ${PublicUpdateFiles.FOLDER}. You can install it later from Updates.",
                                "Файл находится в ${PublicUpdateFiles.FOLDER}. Установить его можно позже в разделе «Обновления».",
                                "Файл дар ${PublicUpdateFiles.FOLDER} аст. Онро баъдтар дар бахши «Навсозиҳо» насб кардан мумкин аст.",
                            ),
                        )
                    } else {
                        offerInstall(current!!, verified)
                    }
                }
            } catch (e: Exception) {
                if (!cancel.get()) Diagnostics.failure("Update", IOException(UpdateTransport.explain(app, e)))
                val kept = part != null && part.isFile && part.length() > 0L
                val errorText = UpdateTransport.explain(app, e)
                main.post {
                    if (downloadCancel !== cancel) return@post
                    dismissProgress()
                    val current = host.get()
                    if (cancel.get()) {
                        message(
                            current,
                            current?.tr("Download cancelled", "Скачивание отменено", "Зеркашӣ бекор карда шуд").orEmpty(),
                            if (kept) {
                                current?.tr(
                                    "The incomplete file was saved. You can resume downloading later.",
                                    "Неполный файл сохранён. Вы сможете продолжить скачивание позже.",
                                    "Файли нопурра захира шуд. Шумо метавонед баъдтар зеркаширо идома диҳед.",
                                ).orEmpty()
                            } else {
                                current?.tr(
                                    "You can try downloading again later.",
                                    "Вы сможете повторить скачивание позже.",
                                    "Шумо метавонед баъдтар дубора зеркашӣ кунед.",
                                ).orEmpty()
                            },
                        )
                    } else {
                        downloadError(current, spec, errorText, kept)
                    }
                }
            } finally {
                if (!saved && file != null) {
                    file.delete()
                    file.parentFile?.delete()
                }
                downloading.set(false)
                downloadSpec = null
                transferCancel = null
            }
        }
    }

    fun storagePermissionResult(activity: Activity) {
        val spec = awaitingStorage ?: return
        awaitingStorage = null
        if (PublicUpdateFiles.needsPermission(activity)) {
            message(
                activity,
                activity.tr("Saving APK", "Сохранение APK", "Захираи APK"),
                activity.tr(
                    "Without storage permission the APK could not be saved to ${PublicUpdateFiles.FOLDER}. You can try again later.",
                    "Без разрешения записи не удалось сохранить APK в ${PublicUpdateFiles.FOLDER}. Вы сможете повторить скачивание позже.",
                    "Бе иҷозати сабт APK дар ${PublicUpdateFiles.FOLDER} захира нашуд. Шумо метавонед баъдтар дубора кӯшиш кунед.",
                ),
            )
            return
        }
        download(activity, spec)
    }

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { String.format(Locale.ROOT, "%02x", it.toInt() and 0xff) }

    @Suppress("DEPRECATION")
    private fun singleSignatureHash(info: PackageInfo): String? {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        }
        if (signatures == null || signatures.size != 1) return null
        return hex(MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray()))
    }

    @Suppress("DEPRECATION")
    private fun verify(context: Context, file: File, code: Long, hash: String, size: Long) {
        if (!file.isFile || file.length() != size) {
            throw IOException(context.tr("Verified APK is unavailable", "Проверенный APK недоступен", "APK-и санҷидашуда дастнорас аст"))
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65_536)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        if (!hex(digest.digest()).equals(hash, ignoreCase = true)) {
            throw IOException(context.tr("APK changed after download", "APK изменился после скачивания", "APK пас аз зеркашӣ тағйир ёфтааст"))
        }
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val pm = context.packageManager
        val apk = pm.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw IOException(context.tr("APK is not a valid update for $APP_NAME", "APK не является новым обновлением $APP_NAME", "APK навсозии дурусти $APP_NAME нест"))
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (apk.packageName != context.packageName || packageCode(apk) != code || code <= packageCode(installed)) {
            throw IOException(context.tr("APK is not a newer update for $APP_NAME", "APK не является новым обновлением этой версии $APP_NAME", "APK версияи навтари $APP_NAME нест"))
        }
        val apkSig = singleSignatureHash(apk)
        val installedSig = singleSignatureHash(installed)
        if (apkSig == null || installedSig == null || apkSig != installedSig || !apkSig.equals(UpdateSpec.CERT, ignoreCase = true)) {
            throw IOException(context.tr("APK signature does not match the installed app", "Подпись APK не совпадает с установленным приложением", "Имзои APK бо барномаи насбшуда мувофиқат намекунад"))
        }
    }

    private fun forgetPending(context: Context) {
        runCatching {
            val p = prefs(context)
            deletePrivate(context, p.getString("updates_pending_path", ""))
            val edit = p.edit()
            p.all.keys.filter { it.startsWith("updates_pending_") }.forEach { edit.remove(it) }
            edit.commit()
        }.onFailure { Diagnostics.failure("Update", it) }
    }

    private fun deletePrivate(context: Context, path: String?) {
        if (path.isNullOrEmpty()) return
        val base = File(context.cacheDir, PublicUpdateFiles.SHARE_DIR).canonicalFile
        val file = File(path).canonicalFile
        if (file.path.startsWith(base.path + File.separator) && file.name == PublicUpdateFiles.INSTALL_APK_NAME) {
            file.delete()
            file.parentFile?.delete()
        }
    }

    private fun cleanupInstalled(context: Context) {
        runCatching {
            val p = prefs(context)
            val pending = p.getLong("updates_pending_code", 0L)
            if (pending <= 0L || pending > installedCode(context) || downloading.get()) return
            deletePrivate(context, p.getString("updates_pending_path", ""))
            val edit = p.edit()
            p.all.keys.filter { it.startsWith("updates_pending_") }.forEach { edit.remove(it) }
            edit.commit()
        }.onFailure { Diagnostics.failure("Update", it) }
    }

    fun installSaved(activity: Activity) {
        host = WeakReference(activity)
        val app = activity.applicationContext
        val p = prefs(activity)
        val uri = p.getString("updates_pending_uri", "").orEmpty()
        val old = p.getString("updates_pending_path", "").orEmpty()
        if (uri.isEmpty() && old.isEmpty()) {
            message(
                activity,
                activity.tr("$APP_NAME updates", "Обновления $APP_NAME", "Навсозиҳои $APP_NAME"),
                activity.tr(
                    "There is no downloaded update yet. Tap Check for updates.",
                    "Скачанного обновления пока нет. Нажмите «Проверить обновления».",
                    "Навсозии зеркашишуда ҳанӯз нест. «Санҷиши навсозиҳо»-ро зер кунед.",
                ),
            )
            return
        }
        if (!installing.compareAndSet(false, true)) {
            Toast.makeText(
                activity,
                activity.tr("Installation is already being prepared", "Установка уже подготавливается", "Насб аллакай омода мешавад"),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        worker.execute {
            var file: File? = null
            try {
                val pendingCode = p.getLong("updates_pending_code", 0L)
                if (pendingCode <= installedCode(app)) {
                    cleanupInstalled(app)
                    main.post {
                        val current = host.get()
                        message(
                            current,
                            current?.tr("Update already installed", "Обновление уже установлено", "Навсозӣ аллакай насб шудааст").orEmpty(),
                            current?.tr(
                                "The downloaded APK remains in ${PublicUpdateFiles.FOLDER}. You can delete it manually.",
                                "Скачанный APK остаётся в ${PublicUpdateFiles.FOLDER}. Его можно удалить самостоятельно.",
                                "APK-и зеркашишуда дар ${PublicUpdateFiles.FOLDER} мемонад. Онро дастӣ ҳазф кардан мумкин аст.",
                            ).orEmpty(),
                        )
                    }
                    return@execute
                }
                val pendingSize = p.getLong("updates_pending_size", 0L)
                val pendingHash = p.getString("updates_pending_hash", "").orEmpty()
                val snapshotFile = if (uri.isNotEmpty()) {
                    PublicUpdateFiles.snapshot(app, uri, pendingSize)
                } else {
                    val base = File(app.cacheDir, PublicUpdateFiles.SHARE_DIR).canonicalFile
                    val target = File(old).canonicalFile
                    if (!target.path.startsWith(base.path + File.separator)) {
                        throw IOException(app.tr("Invalid APK path", "Недопустимый путь APK", "Масири нодурусти APK"))
                    }
                    target
                }
                file = snapshotFile
                verify(app, snapshotFile, pendingCode, pendingHash, pendingSize)
                val previous = p.getString("updates_pending_path", "").orEmpty()
                p.edit().putString("updates_pending_path", snapshotFile.absolutePath).commit()
                if (snapshotFile.absolutePath != previous) deletePrivate(app, previous)
                main.post {
                    val current = host.get()
                    if (current != null) offerInstall(current, snapshotFile)
                }
            } catch (e: Exception) {
                if (file != null && file.path != old) runCatching { deletePrivate(app, file.path) }
                forgetPending(app)
                Diagnostics.failure("Update", e)
                main.post {
                    val current = host.get()
                    message(
                        current,
                        current?.tr("Could not open update", "Не удалось открыть обновление", "Навсозӣ кушода нашуд").orEmpty(),
                        e.message.orEmpty(),
                    )
                }
            } finally {
                installing.set(false)
            }
        }
    }

    private fun offerInstall(activity: Activity, file: File) {
        if (!alive(activity) || (visits != null && !visits!!.visible.contains(activity))) return
        if (!activity.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(activity)
                .setTitle(activity.tr("Allow update installation", "Разрешить установку обновления", "Иҷозати насби навсозӣ"))
                .setMessage(
                    activity.tr(
                        "The APK is saved in ${PublicUpdateFiles.FOLDER}. Allow $APP_NAME to install apps. After returning, the system installer will open.",
                        "APK сохранён в ${PublicUpdateFiles.FOLDER}. Разрешите $APP_NAME устанавливать приложения. После возвращения откроется системное окно установки.",
                        "APK дар ${PublicUpdateFiles.FOLDER} захира шуд. Ба $APP_NAME иҷозати насби барномаҳоро диҳед. Пас аз бозгашт равзанаи насб кушода мешавад.",
                    )
                )
                .setPositiveButton(activity.tr("Open settings", "Открыть настройки", "Кушодани танзимот")) { _, _ ->
                    try {
                        awaitingInstallPermission = true
                        activity.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                        )
                    } catch (e: Exception) {
                        awaitingInstallPermission = false
                        Diagnostics.failure("Update", e)
                        message(
                            activity,
                            activity.tr("Could not open settings", "Не удалось открыть настройки", "Танзимот кушода нашуд"),
                            e.message.orEmpty(),
                        )
                    }
                }
                .setNegativeButton(activity.tr("Later", "Позже", "Баъдтар"), null)
                .show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            val install = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .apply {
                    clipData = ClipData.newRawUri(
                        activity.tr("$APP_NAME update", "Обновление $APP_NAME", "Навсозии $APP_NAME"),
                        uri,
                    )
                }
            activity.startActivity(install)
        } catch (e: Exception) {
            Diagnostics.failure("Update", e)
            message(
                activity,
                activity.tr("Could not open installer", "Не удалось открыть установку", "Насбкунанда кушода нашуд"),
                e.message.orEmpty(),
            )
        }
    }
}

package com.islamiclauncher.app.diagnostics

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import com.islamiclauncher.app.core.Store
import com.islamiclauncher.app.core.language
import com.islamiclauncher.app.core.objects
import com.islamiclauncher.app.launcher.LauncherAccessibility
import com.islamiclauncher.app.launcher.LauncherNotifications
import com.islamiclauncher.app.launcher.LockAdmin
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal object Diagnostics {
    private lateinit var app: Application
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(512),
        ThreadPoolExecutor.DiscardOldestPolicy())
    private val watchdog = Executors.newSingleThreadScheduledExecutor()
    private val journalLock = Any()
    private val lastEvents = ArrayDeque<String>(100)
    private val clock = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val fileClock = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
    private val pingQueued = AtomicBoolean()
    private val freezes = AtomicLong()
    private val maxDelay = AtomicLong()
    @Volatile private var active = false
    @Volatile private var verbose = false
    @Volatile private var screen = ""
    @Volatile private var foreground = false
    @Volatile private var layout = ""
    @Volatile private var layoutDetails = ""
    private var scheduled: ScheduledFuture<*>? = null
    private val directory get() = File(app.filesDir, "diagnostics")
    private val current get() = File(directory, "diag_current.log")
    private val previous get() = File(directory, "diag_previous.log")
    val detailed: Boolean get() = active && verbose

    fun install(application: Application) {
        app = application
        val original = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, crash ->
            runCatching {
                directory.mkdirs()
                val recent = synchronized(lastEvents) { lastEvents.joinToString("\n") }
                val report = buildString {
                    appendLine(time())
                    appendLine(device())
                    appendLine("thread=${thread.name} screen=$screen")
                    appendLine(stack(crash, detailed))
                    appendLine(recent)
                }
                val target = File(directory, "last_crash.txt")
                val temp = File(directory, "last_crash.tmp")
                temp.writeText(report)
                if (!temp.renameTo(target)) target.writeText(report)
            }
            original?.uncaughtException(thread, crash) ?: android.os.Process.killProcess(android.os.Process.myPid())
        }
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) = lifecycle(activity, "create")
            override fun onActivityStarted(activity: Activity) = lifecycle(activity, "start")
            override fun onActivityResumed(activity: Activity) {
                screen = activity.javaClass.simpleName
                foreground = true
                configure()
                lifecycle(activity, "resume")
            }
            override fun onActivityPaused(activity: Activity) {
                if (screen == activity.javaClass.simpleName) foreground = false
                lifecycle(activity, "pause")
            }
            override fun onActivityStopped(activity: Activity) = lifecycle(activity, "stop")
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = lifecycle(activity, "saveState")
            override fun onActivityDestroyed(activity: Activity) = lifecycle(activity, "destroy")
        })
    }

    @Synchronized fun configure() {
        if (!::app.isInitialized) return
        active = Store.bool("diagnosticsEnabled")
        val allowed = active && Store.bool("diagnosticsDetailed")
        if (verbose && !allowed) synchronized(lastEvents) { lastEvents.clear() }
        verbose = allowed
        if (active && scheduled == null) {
            val handler = Handler(Looper.getMainLooper())
            scheduled = watchdog.scheduleAtFixedRate({
                if (!active || !foreground || !pingQueued.compareAndSet(false, true)) return@scheduleAtFixedRate
                val start = SystemClock.uptimeMillis()
                handler.post {
                    val delay = SystemClock.uptimeMillis() - start
                    pingQueued.set(false)
                    if (active && delay > 150) {
                        freezes.incrementAndGet()
                        maxDelay.accumulateAndGet(delay) { a, b -> maxOf(a, b) }
                        event("mainMonitor", "delayMs=$delay screen=$screen")
                    }
                }
            }, 1, 1, TimeUnit.SECONDS)
        } else if (!active) {
            scheduled?.cancel(false)
            scheduled = null
        }
    }

    private fun lifecycle(activity: Activity, phase: String) = event("Activity", "${activity.javaClass.simpleName} $phase")

    private fun time() = clock.withZone(ZoneId.systemDefault()).format(Instant.now())
    fun filename() = "IslamicLauncher-diag-${fileClock.withZone(ZoneId.systemDefault()).format(Instant.now())}.txt"

    fun event(tag: String, message: String, detail: String? = null) = append("INFO", tag, message, detail)

    fun failure(tag: String, error: Throwable) {
        if (active) append("ERROR", tag, stack(error, false), if (detailed) stack(error, true) else null)
    }

    private fun stack(error: Throwable, verbose: Boolean): String {
        if (verbose) return error.stackTraceToString()
        return generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }.take(10)
            .joinToString("\nCaused by: ") { cause ->
                cause.javaClass.name + cause.stackTrace.take(80).joinToString("\n", prefix = "\n") { "  at $it" }
            }
    }

    private fun append(level: String, tag: String, message: String, detail: String?) {
        if (!active) return
        val extra = if (verbose && !detail.isNullOrBlank()) " | " + detail.take(5000).replace('\n', ' ') else ""
        val line = "${time()} [$level] [$tag] ${message.take(20000)}$extra\n"
        synchronized(lastEvents) {
            if (lastEvents.size == 100) lastEvents.removeFirst()
            lastEvents.addLast(line.trimEnd())
        }
        worker.execute {
            runCatching {
                synchronized(journalLock) {
                    directory.mkdirs()
                    if (current.length() + line.length * 4L > 6L * 1024 * 1024) {
                        previous.delete()
                        check(current.renameTo(previous))
                    }
                    current.appendText(line)
                }
            }
        }
    }

    fun updateLayout(summary: String, details: String) {
        layout = summary
        layoutDetails = details
    }

    fun mark() {
        if (!active) return
        worker.execute { event("Mark", "user marker; $layout; ${memory()}", detail = layoutDetails) }
    }

    fun clear(complete: () -> Unit) {
        worker.execute {
            synchronized(journalLock) {
                directory.listFiles()?.forEach(File::delete)
                synchronized(lastEvents) { lastEvents.clear() }
            }
            freezes.set(0)
            maxDelay.set(0)
            Handler(Looper.getMainLooper()).post(complete)
        }
    }

    fun lastCrash() = File(directory, "last_crash.txt").takeIf { it.isFile }

    fun export(file: File) {
        file.bufferedWriter().use { out ->
            out.appendLine("[device.application]").appendLine(device())
            out.appendLine("[process.history]")
            if (Build.VERSION.SDK_INT >= 30) {
                val records = runCatching {
                    app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(app.packageName, 0, 20)
                }.getOrDefault(emptyList())
                records.forEach {
                    out.appendLine("timestamp=${it.timestamp} reason=${it.reason} importance=${it.importance} " +
                        "pssKiB=${it.pss} rssKiB=${it.rss} description=${if (detailed) it.description else it.reason}")
                }
            }
            out.appendLine("[mainMonitor]").appendLine("freezes=${freezes.get()} maxDelayMs=${maxDelay.get()} screen=$screen")
            out.appendLine("[settings.permissions.layout]").appendLine(settings()).appendLine(permissions()).appendLine(layout)
            if (detailed) out.appendLine(layoutDetails)
            out.appendLine("[events]")
            synchronized(journalLock) {
                for (source in listOf(previous, current)) if (source.isFile) source.bufferedReader().use {
                    if (detailed) it.copyTo(out) else it.forEachLine { line -> out.appendLine(line.substringBefore(" | ")) }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun device(): String {
        val pkg = app.packageManager.getPackageInfo(app.packageName, 0)
        val fs = StatFs(app.filesDir.path)
        val a11y = app.getSystemService(AccessibilityManager::class.java)
        val readers = a11y.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_SPOKEN)
            .map { it.resolveInfo.serviceInfo.packageName }
        val home = Build.VERSION.SDK_INT >= 29 && app.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
        val code = if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong()
        return "${app.applicationInfo.loadLabel(app.packageManager)} ${app.packageName} ${pkg.versionName} ($code) " +
            "min=${app.applicationInfo.minSdkVersion} target=${app.applicationInfo.targetSdkVersion}\n" +
            "${Build.MANUFACTURER} ${Build.MODEL}; Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT} " +
            "patch=${Build.VERSION.SECURITY_PATCH} ABI=${Build.SUPPORTED_ABIS.joinToString()}\n" +
            "locale=${java.util.Locale.getDefault()} language=${app.language()} zone=${ZoneId.systemDefault()} " +
            "diskAvailable=${fs.availableBytes} HOME=$home screenReaders=$readers\n" + memory()
    }

    private fun memory(): String {
        val mem = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val heap = Runtime.getRuntime()
        return "available=${mem.availMem} total=${mem.totalMem} low=${mem.lowMemory} " +
            "heap=${heap.totalMemory() - heap.freeMemory()} heapMax=${heap.maxMemory()}"
    }

    private fun settings(): String {
        val stored = Store.settings()
        if (detailed) return stored.toString(2)
        val masked = JSONObject()
        stored.keys().asSequence().forEach { key ->
            val value = DiagnosticSettingsPrivacy.publicValue(key, stored.get(key))
            if (value != null) masked.put(key, value)
        }
        return masked.toString(2)
    }

    private fun permissions(): String {
        fun granted(name: String) = app.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
        return "notificationAccess=${LauncherNotifications.allowed(app)} listener=${LauncherNotifications.connected} " +
            "notifications=${app.getSystemService(NotificationManager::class.java).areNotificationsEnabled()} " +
            "accessibility=${LauncherAccessibility.connected != null} " +
            "exact=${Build.VERSION.SDK_INT < 31 || app.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()} " +
            "geo=${granted(Manifest.permission.ACCESS_COARSE_LOCATION)} fineGeo=${granted(Manifest.permission.ACCESS_FINE_LOCATION)} " +
            "backgroundGeo=${Build.VERSION.SDK_INT >= 29 && granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)} " +
            "DND=${app.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted} " +
            "unrestrictedBattery=${app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)} " +
            "admin=${app.getSystemService(DevicePolicyManager::class.java).isAdminActive(ComponentName(app, LockAdmin::class.java))} " +
            "postNotifications=${Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)}"
    }
}

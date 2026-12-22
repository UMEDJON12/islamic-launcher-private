package com.islamiclauncher.app.alarm_audio

import com.islamiclauncher.app.diagnostics.Diagnostics
import android.Manifest
import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.*
import com.islamiclauncher.app.core.*
import com.islamiclauncher.app.prayer_engine.Place
import java.time.ZoneId
import java.util.concurrent.Executors

object LocationRefresh {
    const val PERIODIC = 176
    const val SINGLE = 177
    fun hasForeground(context: Context) =
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasBackground(context: Context) = hasForeground(context) && (Build.VERSION.SDK_INT < 29 ||
        context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED)

    fun configure(context: Context) {
        Diagnostics.event("Location", "Configure background location refresh")
        val jobs = context.getSystemService(JobScheduler::class.java)
        jobs.cancel(PERIODIC)
        val mode = Store.text("locRefresh")
        if (mode != "before" || !Store.bool("locationAuto")) jobs.cancel(SINGLE)
        if (mode !in listOf("periodic", "wifi") || !Store.bool("locationAuto") || !hasBackground(context)) return
        jobs.schedule(JobInfo.Builder(PERIODIC, ComponentName(context, LocationJob::class.java)).setPeriodic(3 * 3600000L)
            .setPersisted(true).apply { if (mode == "wifi") setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED) }.build())
    }

    fun before(context: Context) {
        if (Store.text("locRefresh") != "before" || !Store.bool("locationAuto") || !hasBackground(context)) return
        context.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(SINGLE, ComponentName(context, LocationJob::class.java))
            .setMinimumLatency(1000).build())
    }
}

class LocationJob : JobService() {
    private val handler = Handler(Looper.getMainLooper())
    private var listener: LocationListener? = null
    private var current: JobParameters? = null
    private val executor = Executors.newSingleThreadExecutor()

    @Suppress("DEPRECATION")
    override fun onStartJob(params: JobParameters): Boolean {
        Diagnostics.event("Location", "Started background refresh")
        if (current != null || !Store.bool("locationAuto") || !LocationRefresh.hasBackground(this)) return false
        if (params.jobId == LocationRefresh.SINGLE && Store.text("locRefresh") != "before") return false
        if (Store.text("locRefresh") == "wifi") {
            val network = getSystemService(ConnectivityManager::class.java)
            if (network.getNetworkCapabilities(network.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return false
        }
        val manager = getSystemService(LocationManager::class.java)
        val allowed = manager.getProviders(true).filter { it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER }
        if (allowed.isEmpty()) return false
        current = params
        val recent = allowed.mapNotNull { try { manager.getLastKnownLocation(it) } catch (_: SecurityException) { null } }.maxByOrNull { it.time }
        if (recent != null && System.currentTimeMillis() - recent.time < 600000) {
            handler.post { finish(params, recent) }
        } else {
            val watch = CompatibleLocationListener { fix -> finish(params, fix) }
            listener = watch
            allowed.forEach {
                try { manager.requestSingleUpdate(it, watch, Looper.getMainLooper()) }
                catch (_: SecurityException) { /* Access can be revoked while this job is starting. */ }
            }
            handler.postDelayed({ finish(params, null) }, 18000)
        }
        return true
    }

    private fun finish(params: JobParameters, fix: Location?) {
        Diagnostics.event("Location", "Background fix available=${fix != null}",
            if (Diagnostics.detailed && fix != null) "${fix.latitude}, ${fix.longitude}" else null)
        if (current !== params) return
        clear()
        val id = Store.text("placeId")
        if (fix != null) executor.execute {
            if (Store.bool("locationAuto") && id == Store.text("placeId")) {
                val old = Store.place()
                if (old != null) {
                    val next = Place(old.label, fix.latitude, fix.longitude, ZoneId.systemDefault())
                    val saved = Store.array("locations").objects()
                    Store.write("locations", saved.map { if (it.optString("id") == id) Store.encodePlace(next).put("id", id) else it }.jsonArray())
                    Store.change("place" to Store.encodePlace(next))
                    PrayerAlarms.refresh(this)
                }
            }
            handler.post { jobFinished(params, false) }
        } else jobFinished(params, false)
    }

    private fun clear() {
        listener?.let { getSystemService(LocationManager::class.java).removeUpdates(it) }
        listener = null
        current = null
        handler.removeCallbacksAndMessages(null)
    }

    override fun onStopJob(params: JobParameters): Boolean { clear(); return false }
    override fun onDestroy() { clear(); executor.shutdown(); super.onDestroy() }
}

class CompatibleLocationListener(private val changed: (Location) -> Unit) : LocationListener {
    override fun onLocationChanged(location: Location) = changed(location)
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit
    @Deprecated("Required for older Android versions")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
}

package com.aidrive.assist.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale

class GpsSpeedMonitor(
    context: Context,
    private val onReading: (GpsSpeedReading) -> Unit,
) {
    private val appContext = context.applicationContext
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private var latestSample: GpsSpeedSample? = null
    private var updatesRequested = false

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            latestSample = location.toSpeedSample()
            publish("location")
        }

        override fun onProviderEnabled(provider: String) {
            publish("provider_enabled")
        }

        override fun onProviderDisabled(provider: String) {
            latestSample = null
            publish("provider_disabled")
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (!updatesRequested) return
            publish("freshness_check")
            handler.postDelayed(this, REFRESH_INTERVAL_MILLIS)
        }
    }

    fun start() {
        if (updatesRequested) return
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            onReading(GpsSpeedValidator.validate(null, SystemClock.elapsedRealtimeNanos()))
            return
        }
        if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            latestSample = null
            publish("provider_disabled")
            return
        }

        updatesRequested = true
        latestSample = runCatching { locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.toSpeedSample() }
            .onFailure { Log.w(TAG, "Could not read cached GPS fix", it) }
            .getOrNull()
        try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                UPDATE_INTERVAL_MILLIS,
                0f,
                locationListener,
                Looper.getMainLooper(),
            )
            Log.i(TAG, "GPS updates started; provider=${LocationManager.GPS_PROVIDER}")
        } catch (error: SecurityException) {
            updatesRequested = false
            latestSample = null
            Log.w(TAG, "GPS permission unavailable", error)
        } catch (error: IllegalArgumentException) {
            updatesRequested = false
            latestSample = null
            Log.w(TAG, "GPS provider unavailable", error)
        }
        publish("start")
        handler.removeCallbacks(refreshRunnable)
        handler.post(refreshRunnable)
    }

    fun stop() {
        handler.removeCallbacks(refreshRunnable)
        if (updatesRequested) runCatching { locationManager.removeUpdates(locationListener) }
        updatesRequested = false
        latestSample = null
    }

    private fun publish(source: String) {
        val reading = GpsSpeedValidator.validate(latestSample, SystemClock.elapsedRealtimeNanos())
        val accuracy = reading.horizontalAccuracyMeters?.let { String.format(Locale.US, "%.1f", it) } ?: "n/a"
        val age = reading.ageMillis?.toString() ?: "n/a"
        Log.d(TAG, "GPS sample source=$source issue=${reading.issue} accuracy_m=$accuracy age_ms=$age")
        onReading(reading)
    }

    private fun Location.toSpeedSample() = GpsSpeedSample(
        speedMetersPerSecond = if (hasSpeed()) speed else null,
        horizontalAccuracyMeters = if (hasAccuracy()) accuracy else null,
        speedAccuracyMetersPerSecond = if (hasSpeedAccuracy()) speedAccuracyMetersPerSecond else null,
        elapsedRealtimeNanos = elapsedRealtimeNanos,
    )

    private companion object {
        const val TAG = "GpsSpeed"
        const val UPDATE_INTERVAL_MILLIS = 1_000L
        const val REFRESH_INTERVAL_MILLIS = 1_000L
    }
}

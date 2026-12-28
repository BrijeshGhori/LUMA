package com.luma.camera.core.permissions

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * Privacy-first optional location helper for Date Stamp Studio.
 *
 * Strictly opt-in: never requests permission automatically and returns `null` unless the user
 * explicitly enables GPS AND grants runtime location permission.
 *
 * Actively requests a fresh single fix when `getLastKnownLocation` is null or stale (common on
 * Android devices indoors or immediately after granting permission).
 */
object LocationCoordinatesProvider {
    private const val TAG = "LumaGPS"
    private const val FRESH_LOCATION_MAX_AGE_MS = 2 * 60 * 1000L

    fun hasLocationPermission(context: Context): Boolean {
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    fun hasFineLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

    fun hasMediaLocationPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_MEDIA_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun isLocationServiceEnabled(context: Context): Boolean {
        val manager = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { manager.isLocationEnabled }.getOrDefault(false)
        } else {
            runCatching { manager.getProviders(true).isNotEmpty() }.getOrDefault(false)
        }
    }

    @SuppressLint("MissingPermission")
    fun getLastKnownLocation(context: Context): Location? {
        if (!hasLocationPermission(context)) {
            Log.d(TAG, "getLastKnownLocation: no location permission")
            return null
        }
        return runCatching {
            val manager = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return null
            val candidateProviders = candidateProviders(context, manager, includePassive = true)
            var best: Location? = null
            for (provider in candidateProviders) {
                val loc = runCatching { manager.getLastKnownLocation(provider) }.getOrNull() ?: continue
                best = pickBetterLocation(best, loc)
            }
            if (best != null) {
                Log.d(TAG, "getLastKnownLocation: provider=${best.provider} acc=${best.accuracy}m ageMs=${System.currentTimeMillis() - best.time}")
            } else {
                Log.d(TAG, "getLastKnownLocation: null across $candidateProviders")
            }
            best
        }.getOrNull()
    }

    /**
     * Returns a recent cached location immediately if available, or actively requests a single
     * fresh fix up to [timeoutMs]. Falls back to an older cached fix if the fresh fix times out.
     */
    suspend fun getBestLocation(
        context: Context,
        timeoutMs: Long = 3500L,
    ): Location? = withContext(Dispatchers.Main.immediate) {
        if (!hasLocationPermission(context)) {
            Log.d(TAG, "getBestLocation: permission denied")
            return@withContext null
        }
        val appCtx = context.applicationContext
        val manager = appCtx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return@withContext null

        val cached = getLastKnownLocation(appCtx)
        val now = System.currentTimeMillis()
        if (cached != null && (now - cached.time) in 0..FRESH_LOCATION_MAX_AGE_MS) {
            return@withContext cached
        }

        if (!isLocationServiceEnabled(appCtx)) {
            Log.d(TAG, "getBestLocation: device location service is OFF")
            return@withContext cached
        }

        val activeProviders = candidateProviders(appCtx, manager, includePassive = false)
        Log.d(TAG, "getBestLocation: requesting fresh fix from $activeProviders (timeout=${timeoutMs}ms)")

        val fresh = withTimeoutOrNull(timeoutMs) {
            requestSingleFix(appCtx, manager, activeProviders)
        }
        if (fresh != null) {
            Log.d(TAG, "getBestLocation: got fresh fix provider=${fresh.provider} acc=${fresh.accuracy}m")
            fresh
        } else {
            Log.d(TAG, "getBestLocation: fresh fix null/timed out, fallback cached=${cached != null}")
            cached
        }
    }

    fun getFormattedCoordinates(context: Context): String? {
        val location = getLastKnownLocation(context) ?: return null
        return formatLatLon(location.latitude, location.longitude)
    }

    fun getDeviceCameraLabel(): String =
        formatCameraLabel(manufacturer = Build.MANUFACTURER.orEmpty(), model = Build.MODEL.orEmpty())

    fun formatCameraLabel(manufacturer: String, model: String): String {
        val cleanModel = model.trim()
        val cleanMfg = manufacturer.trim()
        return when {
            cleanModel.isEmpty() -> cleanMfg.uppercase(Locale.US)
            cleanMfg.isEmpty() || cleanModel.startsWith(cleanMfg, ignoreCase = true) ->
                cleanModel.uppercase(Locale.US)
            else -> "${cleanMfg.uppercase(Locale.US)} ${cleanModel.uppercase(Locale.US)}"
        }
    }

    fun formatLatLon(lat: Double, lon: Double): String {
        val latDir = if (lat >= 0.0) "N" else "S"
        val lonDir = if (lon >= 0.0) "E" else "W"
        return String.format(Locale.US, "%.4f°%s %.4f°%s", abs(lat), latDir, abs(lon), lonDir)
    }

    private fun candidateProviders(
        context: Context,
        manager: LocationManager,
        includePassive: Boolean,
    ): List<String> {
        val enabled = runCatching { manager.getProviders(true) }.getOrDefault(emptyList())
        val ordered = mutableListOf<String>()
        val hasFine = hasFineLocationPermission(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && LocationManager.FUSED_PROVIDER in enabled) {
            ordered.add(LocationManager.FUSED_PROVIDER)
        }
        if (LocationManager.NETWORK_PROVIDER in enabled) {
            ordered.add(LocationManager.NETWORK_PROVIDER)
        }
        if (hasFine && LocationManager.GPS_PROVIDER in enabled) {
            ordered.add(LocationManager.GPS_PROVIDER)
        }
        if (includePassive && LocationManager.PASSIVE_PROVIDER in enabled) {
            ordered.add(LocationManager.PASSIVE_PROVIDER)
        }
        return ordered
    }

    private fun pickBetterLocation(current: Location?, candidate: Location): Location {
        if (current == null) return candidate
        val timeDelta = candidate.time - current.time
        if (timeDelta > FRESH_LOCATION_MAX_AGE_MS) return candidate
        if (timeDelta < -FRESH_LOCATION_MAX_AGE_MS) return current
        return if (candidate.accuracy < current.accuracy) candidate else current
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestSingleFix(
        context: Context,
        manager: LocationManager,
        providers: List<String>,
    ): Location? {
        if (providers.isEmpty()) return null
        val executor = ContextCompat.getMainExecutor(context)

        return suspendCancellableCoroutine { cont ->
            var resumed = false
            val signals = mutableListOf<CancellationSignal>()
            val listeners = mutableListOf<LocationListener>()
            var remaining = providers.size

            fun finish(location: Location?) {
                if (resumed) return
                resumed = true
                signals.forEach { runCatching { it.cancel() } }
                listeners.forEach { runCatching { manager.removeUpdates(it) } }
                cont.resume(location)
            }

            cont.invokeOnCancellation {
                signals.forEach { runCatching { it.cancel() } }
                listeners.forEach { runCatching { manager.removeUpdates(it) } }
            }

            for (provider in providers) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val signal = CancellationSignal()
                    signals.add(signal)
                    val started = runCatching {
                        manager.getCurrentLocation(provider, signal, executor) { loc ->
                            if (loc != null) {
                                finish(loc)
                            } else {
                                remaining -= 1
                                if (remaining <= 0) finish(null)
                            }
                        }
                    }.isSuccess
                    if (!started) {
                        remaining -= 1
                        if (remaining <= 0) finish(null)
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val listener = object : LocationListener {
                        override fun onLocationChanged(location: Location) {
                            finish(location)
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

                        override fun onProviderEnabled(provider: String) {}

                        override fun onProviderDisabled(provider: String) {
                            remaining -= 1
                            if (remaining <= 0) finish(null)
                        }
                    }
                    listeners.add(listener)
                    val started = runCatching {
                        @Suppress("DEPRECATION")
                        manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                    }.isSuccess
                    if (!started) {
                        remaining -= 1
                        if (remaining <= 0) finish(null)
                    }
                }
            }
        }
    }
}

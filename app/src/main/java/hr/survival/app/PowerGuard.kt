package hr.survival.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The only place that switches on GPS, the compass or a brighter screen.
 * Each one stops by itself, and [stopAll] ends everything when the app leaves the screen.
 */
class PowerGuard(private val activity: Activity) {
    private val handler = Handler(Looper.getMainLooper())
    private val locations = activity.getSystemService(LocationManager::class.java)
    private val sensors = activity.getSystemService(SensorManager::class.java)

    var fix by mutableStateOf<Location?>(null); private set
    var gpsStatus by mutableStateOf<String?>(null); private set
    var heading by mutableStateOf<Int?>(null); private set
    var compassPoor by mutableStateOf(false); private set
    var dark by mutableStateOf(false); private set
    /** False while another app or the lock screen is in front. */
    var visible by mutableStateOf(false); private set

    private var best: Location? = null
    private var listener: LocationListener? = null
    private var keepAwake = false
    private var level = 1

    // ---- screen ----

    private val goDark = Runnable { if (!keepAwake) { dark = true; applyBrightness() } }

    fun touched() {
        if (dark) { dark = false; applyBrightness() }
        handler.removeCallbacks(goDark)
        handler.postDelayed(goDark, SCREEN_MS)
    }

    fun brighter() { level = (level + 1).coerceAtMost(LEVELS.lastIndex); touched(); applyBrightness() }
    fun dimmer() { level = (level - 1).coerceAtLeast(0); touched(); applyBrightness() }

    private fun applyBrightness() {
        activity.window.attributes = activity.window.attributes.apply {
            screenBrightness = if (dark) 0f else LEVELS[level]
        }
    }

    /** Only for a GPS search or a map import, which would stop if the screen locked. */
    fun keepAwake(on: Boolean) {
        keepAwake = on
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (on) activity.window.addFlags(flag) else activity.window.clearFlags(flag)
        touched()
    }

    // ---- GPS: one fix, then off ----

    fun hasLocationPermission() =
        activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private val gpsTimeout = Runnable { finishFix() }

    @SuppressLint("MissingPermission")
    fun oneFix() {
        if (listener != null) { stopGps(); gpsStatus = "GPS stopped"; return }
        if (!hasLocationPermission()) { gpsStatus = "Location permission is needed"; return }
        if (!locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) { gpsStatus = "Location is off in phone settings"; return }
        best = null
        gpsStatus = "Searching for GPS, up to 2 minutes. Needs open sky."
        listener = object : LocationListener {
            override fun onLocationChanged(l: Location) {
                if (best.let { it == null || l.accuracy < it.accuracy }) best = l
                if (l.accuracy <= GOOD_METRES) finishFix()
            }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = finishFix()
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }.also { locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, it, Looper.getMainLooper()) }
        handler.postDelayed(gpsTimeout, GPS_MS)
        keepAwake(true)
    }

    private fun finishFix() {
        val b = best
        stopGps()
        if (b == null) gpsStatus = "No GPS fix. Move to open sky and try again."
        else { fix = b; gpsStatus = "Position ±${b.accuracy.roundToInt()} m. GPS is off." }
    }

    private fun stopGps() {
        handler.removeCallbacks(gpsTimeout)
        listener?.let { locations.removeUpdates(it); keepAwake(false) }
        listener = null
    }

    // ---- compass: runs only while its screen is open ----

    private val compass = object : SensorEventListener {
        private val matrix = FloatArray(9)
        private val angles = FloatArray(3)
        override fun onSensorChanged(e: SensorEvent) {
            SensorManager.getRotationMatrixFromVector(matrix, e.values)
            SensorManager.getOrientation(matrix, angles)
            var deg = Math.toDegrees(angles[0].toDouble()).toFloat()
            fix?.let { deg += GeomagneticField(it.latitude.toFloat(), it.longitude.toFloat(), it.altitude.toFloat(), it.time).declination }
            val now = ((deg.roundToInt() % 360) + 360) % 360
            val old = heading
            // Redraw only on a visible change.
            if (old == null || abs(((now - old + 540) % 360) - 180) >= 2) heading = now
        }
        override fun onAccuracyChanged(s: Sensor?, accuracy: Int) { compassPoor = accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW }
    }

    fun startCompass(): Boolean {
        val s = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return false
        return sensors.registerListener(compass, s, SensorManager.SENSOR_DELAY_UI)
    }

    fun stopCompass() { sensors.unregisterListener(compass); heading = null }

    fun start() { visible = true; touched(); applyBrightness() }

    fun stopAll() {
        visible = false
        if (listener != null) { stopGps(); gpsStatus = "GPS stopped" }
        sensors.unregisterListener(compass)
        handler.removeCallbacks(goDark)
    }

    companion object {
        private const val SCREEN_MS = 30_000L
        private const val GPS_MS = 120_000L
        private const val GOOD_METRES = 15f
        private val LEVELS = floatArrayOf(0.02f, 0.15f, 0.4f, 1f)
    }
}

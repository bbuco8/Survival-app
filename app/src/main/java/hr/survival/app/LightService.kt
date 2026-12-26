package hr.survival.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** SOS flashing or a low steady light. Keeps going with the screen off, and always has a time limit. */
class LightService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var cameras: CameraManager
    private var flash: String? = null
    private var wake: PowerManager.WakeLock? = null
    private var step = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == STOP) { stopSelf(); return START_NOT_STICKY }
        val sos = intent.action == SOS
        val minutes = intent.getIntExtra(MINUTES, 10)
        startForeground(1, notification(sos, minutes), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)

        handler.removeCallbacksAndMessages(null)
        cameras = getSystemService(CameraManager::class.java)
        flash = cameras.cameraIdList.firstOrNull {
            cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        if (flash == null) { error = "This phone has no flash"; stopSelf(); return START_NOT_STICKY }

        val ms = minutes * 60_000L
        wake?.let { if (it.isHeld) it.release() }
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "survival:light").apply { acquire(ms + 5_000) }
        handler.postDelayed({ stopSelf() }, ms)
        error = null
        running = if (sos) "SOS" else "Light"
        if (sos) { step = 0; tick() } else light(true, low = true)
        return START_NOT_STICKY
    }

    private fun tick() {
        val (on, units) = PATTERN[step]
        light(on)
        step = (step + 1) % PATTERN.size
        handler.postDelayed(::tick, units * UNIT_MS)
    }

    private fun light(on: Boolean, low: Boolean = false) {
        val id = flash ?: return
        try {
            if (on && low && Build.VERSION.SDK_INT >= 33 &&
                (cameras.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1) > 1
            ) cameras.turnOnTorchWithStrengthLevel(id, 1)
            else cameras.setTorchMode(id, on)
        } catch (e: Exception) {
            // Another app holds the camera, or the phone is too hot.
            error = "The flash is not available right now"
            stopSelf()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        flash?.let { runCatching { cameras.setTorchMode(it, false) } }
        wake?.let { if (it.isHeld) it.release() }
        running = null
        super.onDestroy()
    }

    private fun notification(sos: Boolean, minutes: Int): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("light", "SOS and light", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, LightService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "light")
            .setSmallIcon(R.drawable.ic_mark)
            .setContentTitle(if (sos) "SOS is flashing" else "Light is on")
            .setContentText("Stops after $minutes min")
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
    }

    companion object {
        const val SOS = "sos"; const val STEADY = "steady"; const val STOP = "stop"
        private const val MINUTES = "minutes"
        private const val UNIT_MS = 250L

        /** Morse: dot = 1 unit, dash = 3, gap inside a letter = 1, between letters = 3, between repeats = 7. */
        val PATTERN: List<Pair<Boolean, Int>> = buildList {
            val letters = listOf("...", "---", "...")
            letters.forEachIndexed { l, code ->
                code.forEachIndexed { i, c ->
                    add(true to if (c == '.') 1 else 3)
                    add(false to if (i < code.lastIndex) 1 else if (l < letters.lastIndex) 3 else 7)
                }
            }
        }

        var running by mutableStateOf<String?>(null)
        var error by mutableStateOf<String?>(null)

        fun start(c: Context, action: String, minutes: Int) {
            c.startForegroundService(Intent(c, LightService::class.java).setAction(action).putExtra(MINUTES, minutes))
        }
        fun stop(c: Context) { c.stopService(Intent(c, LightService::class.java)) }
    }
}

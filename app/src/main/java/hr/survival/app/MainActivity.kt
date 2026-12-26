package hr.survival.app

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import android.graphics.Color
import org.maplibre.android.MapLibre

class MainActivity : ComponentActivity() {
    lateinit var power: PowerGuard; private set
    lateinit var store: Store; private set
    lateinit var packs: MapPacks; private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        window.attributes = window.attributes.apply { preferredRefreshRate = 60f }
        MapLibre.getInstance(this)
        MapLibre.setConnected(false)
        power = PowerGuard(this)
        store = Store(this)
        packs = MapPacks(this)
        setContent { App(this) }
    }

    override fun onStart() { super.onStart(); power.start() }
    override fun onStop() { power.stopAll(); super.onStop() }
    override fun onDestroy() { store.close(); super.onDestroy() }
    override fun onUserInteraction() { super.onUserInteraction(); power.touched() }

    // The volume keys set the app's brightness, so it can be found even when the screen is unreadable in the sun.
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> { power.brighter(); true }
        KeyEvent.KEYCODE_VOLUME_DOWN -> { power.dimmer(); true }
        else -> super.onKeyDown(keyCode, event)
    }
}

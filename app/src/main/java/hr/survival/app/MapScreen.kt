package hr.survival.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.location.Location
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import java.util.Locale
import kotlin.math.roundToInt

private fun coords(lat: Double, lon: Double) = String.format(Locale.US, "%.5f, %.5f", lat, lon)

private fun distance(from: Location, to: LatLng): String {
    val r = FloatArray(2)
    Location.distanceBetween(from.latitude, from.longitude, to.latitude, to.longitude, r)
    val far = if (r[0] < 1000) "${r[0].roundToInt()} m" else String.format(Locale.US, "%.1f km", r[0] / 1000)
    val deg = ((r[1] + 360) % 360)
    return "$far ${wind(deg.toDouble())} (${deg.roundToInt() % 360}°) from you"
}

private fun collection(points: List<Triple<String, Double, Double>>) = JSONObject().put("type", "FeatureCollection").put("features",
    JSONArray(points.map { (n, lat, lon) ->
        JSONObject().put("type", "Feature").put("properties", JSONObject().put("name", n))
            .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray(listOf(lon, lat))))
    })).toString()

@Composable
fun MapScreen(a: MainActivity, setup: () -> Unit) {
    if (a.packs.installed().none { it.first == MapPacks.NAMES[MapPacks.CROSLO] || it.first == MapPacks.NAMES[MapPacks.EUROPE] }) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            T("There is no map on this phone yet. Map packs are too big to be part of the app.")
            Btn("Add map packs", Modifier.fillMaxWidth(), strong = true, onClick = setup)
        }
        return
    }
    val prefs = remember { a.getPreferences(0) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var centre by remember { mutableStateOf(LatLng(prefs.getFloat("lat", 45.3f).toDouble(), prefs.getFloat("lon", 15.6f).toDouble())) }
    var points by remember { mutableStateOf(a.store.points()) }
    var searching by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<String?>(null) }
    val fix = a.power.fix

    val view = remember {
        MapLibreMapOptions.createFromAttributes(a)
            .compassEnabled(false).logoEnabled(false).attributionEnabled(false)
            .rotateGesturesEnabled(false).tiltGesturesEnabled(false)
            .maxZoomPreference(18.0)
            // The default beige cover stays until several full frames are drawn, which may never happen on a still map.
            // A separate surface stayed invisible under Compose until the first resize. A texture is drawn with the rest.
            .textureMode(true)
            .foregroundLoadColor(android.graphics.Color.TRANSPARENT)
            .camera(CameraPosition.Builder().target(centre).zoom(prefs.getFloat("zoom", 7f).toDouble()).build())
            .let { MapView(a, it) }.apply {
                setMaximumFps(30)
                onCreate(null); onStart(); onResume()
                getMapAsync { m ->
                    m.addOnCameraIdleListener {
                        m.cameraPosition.target?.let { t ->
                            centre = t
                            prefs.edit().putFloat("lat", t.latitude.toFloat()).putFloat("lon", t.longitude.toFloat()).putFloat("zoom", m.cameraPosition.zoom.toFloat()).apply()
                        }
                    }
                    m.setStyle(Style.Builder().fromJson(a.packs.style())) { loaded ->
                        style = loaded
                        // The map draws only on demand, so ask for frames while the first tiles arrive.
                        for (ms in listOf(100L, 500L, 1500L, 4000L)) postDelayed({ if (!isDestroyed) m.triggerRepaint() }, ms)
                    }
                    map = m
                }
            }
    }
    DisposableEffect(Unit) { onDispose { view.onPause(); view.onStop(); view.onDestroy() } }

    fun goTo(lat: Double, lon: Double, zoom: Double = 14.0) { map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), zoom)) }

    LaunchedEffect(style, points) { style?.getSourceAs<GeoJsonSource>("points")?.setGeoJson(collection(points.map { Triple(it.name, it.lat, it.lon) })) }
    LaunchedEffect(style, fix) { if (fix != null) style?.getSourceAs<GeoJsonSource>("me")?.setGeoJson(collection(listOf(Triple("", fix.latitude, fix.longitude)))) }
    // Jump only when a new fix arrives, not when the screen is opened again.
    val first = remember { fix }
    LaunchedEffect(fix) { if (fix != null && fix !== first) goTo(fix.latitude, fix.longitude, maxOf(14.0, map?.cameraPosition?.zoom ?: 0.0)) }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { a.power.oneFix() }

    Column(Modifier.fillMaxSize()) {
        T(coords(centre.latitude, centre.longitude) + (fix?.let { "\n" + distance(it, centre) } ?: ""), 14.sp)
        a.power.gpsStatus?.let { T(it, 14.sp, Grey) }
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp)) {
            AndroidView({ view }, Modifier.fillMaxSize())
            Canvas(Modifier.size(24.dp).align(Alignment.Center)) {
                drawLine(White, Offset(center.x, 0f), Offset(center.x, size.height), 2f)
                drawLine(White, Offset(0f, center.y), Offset(size.width, center.y), 2f)
            }
            Column(Modifier.align(Alignment.BottomEnd)) {
                Btn("+") { map?.moveCamera(CameraUpdateFactory.zoomIn()) }
                Btn("–") { map?.moveCamera(CameraUpdateFactory.zoomOut()) }
            }
            T("© OpenStreetMap", 11.sp, Grey, Modifier.align(Alignment.BottomStart).clickable(onClick = setup).padding(4.dp))
            if (searching) SearchPanel(a, points, onDelete = { a.store.deletePoint(it); points = a.store.points() }) { p ->
                searching = false; if (p != null) goTo(p.lat, p.lon)
            }
        }
        val name = naming
        if (name != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            Input(name, "Name of the point at the cross", a, Modifier.weight(1f), focus = true) { naming = it }
            Btn("Save", strong = true) {
                a.store.addPoint(name.trim().ifEmpty { "Point ${points.size + 1}" }, centre.latitude, centre.longitude)
                points = a.store.points(); naming = null
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            Btn("Where am I", Modifier.weight(1.4f), strong = true) {
                searching = false
                if (a.power.hasLocationPermission()) a.power.oneFix()
                else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
            Btn("Find", Modifier.weight(1f)) { searching = !searching }
            Btn("Save", Modifier.weight(1f)) { naming = "" }
            Btn("Send", Modifier.weight(1f)) {
                val c = coords(centre.latitude, centre.longitude).replace(" ", "")
                try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$c?q=$c"))) } catch (_: ActivityNotFoundException) { }
            }
        }
    }
    BackHandler(searching || naming != null) { searching = false; naming = null }
}

@Composable
private fun SearchPanel(a: MainActivity, points: List<Point>, onDelete: (Long) -> Unit, done: (Place?) -> Unit) = Column(
    Modifier.fillMaxSize().background(Color.Black).clickable(interactionSource = null, indication = null) { }, verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    var text by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Place>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(text) {
        delay(300)
        try { found = withContext(Dispatchers.IO) { a.packs.search(text) }; failed = false }
        catch (_: android.database.sqlite.SQLiteException) { failed = true }
    }
    if (a.packs.canSearch()) Input(text, "Town, street, hut, spring", a, Modifier.fillMaxWidth(), focus = true) { text = it }
    else T("Add the search pack to look up places.", color = Grey)
    if (failed) T("The search pack is damaged. Add it again.")
    LazyColumn(Modifier.weight(1f)) {
        if (text.isBlank()) items(points, key = { it.id }) { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(p.name, modifier = Modifier.weight(1f).clickable { done(Place(p.name, "", p.lat, p.lon)) }.padding(vertical = 12.dp))
                T("Delete", 13.sp, Grey, Modifier.clickable { onDelete(p.id) }.padding(14.dp))
            }
        } else items(found) { p ->
            Column(Modifier.fillMaxWidth().clickable { done(p) }.padding(vertical = 8.dp)) { T(p.name); T(p.kind, 13.sp, Grey) }
        }
        if (text.isNotBlank() && found.isEmpty()) item { T("Nothing found", color = Grey) }
    }
    Btn("Close", Modifier.fillMaxWidth()) { done(null) }
}

package hr.survival.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val White = Color.White
val Grey = Color(0xFF9A9A9A)
val Line = Color(0xFF3A3A3A)

enum class Screen(val title: String) {
    Home("Survival"), Map("Map"), Light("SOS light"), Compass("Compass"), Notes("Notes"),
    Lists("Checklists"), Guides("Offline guides"), Setup("Maps and backup")
}

@Composable
fun App(a: MainActivity) {
    var screen by remember { mutableStateOf(Screen.Home) }
    BackHandler(screen != Screen.Home) { screen = Screen.Home }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
            if (screen != Screen.Home) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                Btn("Back") { screen = Screen.Home }
                T(screen.title, 20.sp, modifier = Modifier.padding(start = 16.dp))
            }
            when (screen) {
                Screen.Home -> Home(a) { screen = it }
                Screen.Map -> MapScreen(a) { screen = Screen.Setup }
                Screen.Light -> LightScreen(a)
                Screen.Compass -> CompassScreen(a)
                Screen.Notes -> NotesScreen(a)
                Screen.Lists -> ListsScreen(a)
                Screen.Guides -> GuidesScreen(a)
                Screen.Setup -> SetupScreen(a)
            }
        }
        // After 30 seconds without a touch every pixel goes black until the next tap.
        if (a.power.dark) Box(Modifier.fillMaxSize().background(Color.Black).clickable(interactionSource = null, indication = null) { a.power.touched() })
    }
}

@Composable
fun T(text: String, size: TextUnit = 16.sp, color: Color = White, modifier: Modifier = Modifier, done: Boolean = false, center: Boolean = false) =
    Text(text, modifier, color, size, lineHeight = size * 1.35f,
        textAlign = if (center) TextAlign.Center else null,
        textDecoration = if (done) TextDecoration.LineThrough else null)

@Composable
fun Btn(text: String, modifier: Modifier = Modifier, strong: Boolean = false, onClick: () -> Unit) = Box(
    modifier.heightIn(min = 48.dp).border(1.dp, if (strong) White else Line)
        .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 10.dp),
    contentAlignment = Alignment.Center,
) { T(text, center = true) }

@Composable
fun Input(value: String, hint: String, a: MainActivity, modifier: Modifier = Modifier, single: Boolean = true, focus: Boolean = false, change: (String) -> Unit) {
    val requester = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { requester.requestFocus() }
    BasicTextField(
        value, { a.power.touched(); change(it) },
        modifier.focusRequester(requester).border(1.dp, Line).padding(12.dp),
        textStyle = TextStyle(White, 16.sp), cursorBrush = SolidColor(White), singleLine = single,
        decorationBox = { inner -> Box { if (value.isEmpty()) T(hint, color = Grey); inner() } },
    )
}

private fun open(a: MainActivity, action: String) = try { a.startActivity(Intent(action)) } catch (_: ActivityNotFoundException) { a.startActivity(Intent(Settings.ACTION_SETTINGS)) }

@Composable
private fun Home(a: MainActivity, go: (Screen) -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    val battery = remember { a.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }
    T("Battery $battery%", 28.sp)
    LightService.running?.let { T("$it is on") }
    for (row in Screen.entries.filter { it != Screen.Home && it != Screen.Setup }.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (s in row) Btn(s.title, Modifier.weight(1f).height(88.dp), strong = true) { go(s) }
    }
    T("Save battery", color = Grey, modifier = Modifier.padding(top = 12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Btn("Airplane mode", Modifier.weight(1f)) { open(a, Settings.ACTION_AIRPLANE_MODE_SETTINGS) }
        Btn("Battery saver", Modifier.weight(1f)) { open(a, Settings.ACTION_BATTERY_SAVER_SETTINGS) }
    }
    Btn("Maps and backup", Modifier.fillMaxWidth()) { go(Screen.Setup) }
    T("Volume keys change the brightness. The screen goes black after 30 seconds: tap to wake it. Emergency number: 112.", 14.sp, Grey)
}

@Composable
private fun LightScreen(a: MainActivity) = Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 12.dp)) {
    var minutes by remember { mutableIntStateOf(30) }
    var pending by remember { mutableStateOf<String?>(null) }
    // The light works without this permission. It only adds the Stop button to the notification.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { pending?.let { LightService.start(a, it, minutes) }; pending = null }
    fun start(action: String) {
        if (Build.VERSION.SDK_INT >= 33 && !a.getPreferences(0).getBoolean("asked", false)) {
            a.getPreferences(0).edit().putBoolean("asked", true).apply()
            pending = action; ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else LightService.start(a, action, minutes)
    }
    T("Switch off after", color = Grey)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (m in listOf(5, 30, 60, 180)) Btn("$m min", Modifier.weight(1f), strong = m == minutes) { minutes = m }
    }
    if (LightService.running == null) {
        Btn("Start SOS", Modifier.fillMaxWidth().height(120.dp), strong = true) { start(LightService.SOS) }
        Btn("Steady light, low power", Modifier.fillMaxWidth()) { start(LightService.STEADY) }
    } else Btn("Stop ${LightService.running}", Modifier.fillMaxWidth().height(120.dp), strong = true) { LightService.stop(a) }
    LightService.error?.let { T(it) }
    T("SOS keeps flashing with the screen off until the time runs out.", 14.sp, Grey)
}

private val WINDS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
fun wind(deg: Double) = WINDS[(((deg % 360 + 360) % 360 + 22.5) / 45).toInt() % 8]

@Composable
private fun CompassScreen(a: MainActivity) {
    var available by remember { mutableStateOf(true) }
    val on = a.power.visible && !a.power.dark
    DisposableEffect(on) { if (on) available = a.power.startCompass(); onDispose { a.power.stopCompass() } }
    if (!available) { T("This phone has no compass sensor."); return }
    val h = a.power.heading
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        T(if (h == null) "…" else "$h° ${wind(h.toDouble())}", 56.sp)
        Box(Modifier.size(260.dp), contentAlignment = Alignment.TopCenter) {
            Canvas(Modifier.fillMaxSize()) {
                rotate(-(h ?: 0).toFloat()) {
                    for (i in 0 until 36) rotate(i * 10f) {
                        val long = i % 9 == 0
                        drawLine(if (long) White else Grey, Offset(center.x, 0f), Offset(center.x, (if (long) 28 else 14).dp.toPx()), if (long) 6f else 2f)
                    }
                    drawLine(White, center, Offset(center.x, 40.dp.toPx()), 10f)
                }
            }
        }
        T("The thick line points north. Hold the phone flat.", 14.sp, Grey, Modifier.padding(top = 12.dp))
        T(if (a.power.fix == null) "Magnetic north. Get a GPS fix on the map for true north." else "True north, corrected for your position.", 14.sp, Grey)
        if (a.power.compassPoor) T("Low accuracy. Move the phone in a figure 8, away from metal.")
    }
}

@Composable
private fun NotesScreen(a: MainActivity) {
    var notes by remember { mutableStateOf(a.store.notes()) }
    var editing by remember { mutableStateOf(false) }
    var id by remember { mutableStateOf<Long?>(null) }
    var text by remember { mutableStateOf("") }
    fun close() { editing = false; id = null; text = ""; notes = a.store.notes() }
    BackHandler(editing) { close() }
    if (editing) Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Saved on every change, so nothing is lost if the battery dies.
        Input(text, "Write here. Saved as you type.", a, Modifier.fillMaxWidth().weight(1f), single = false, focus = id == null) { text = it; id = a.store.saveNote(id, it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            Btn("Done", Modifier.weight(1f), strong = true) { close() }
            Btn("Delete") { id?.let(a.store::deleteNote); close() }
        }
    } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Btn("New note", Modifier.fillMaxWidth(), strong = true) { editing = true }
        LazyColumn { items(notes, key = { it.id }) { n ->
            T(n.text.lineSequence().first().ifBlank { "Note" }, 18.sp, modifier = Modifier.fillMaxWidth().clickable { id = n.id; text = n.text; editing = true }.padding(vertical = 14.dp))
        } }
    }
}

@Composable
private fun ListsScreen(a: MainActivity) {
    var items by remember { mutableStateOf(a.store.items()) }
    var list by remember { mutableStateOf<String?>(null) }
    var new by remember { mutableStateOf("") }
    BackHandler(list != null) { list = null; new = "" }
    fun reload() { items = a.store.items() }
    val open = list
    if (open == null) Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
        for ((name, all) in items.groupBy { it.list }) Btn("$name  ${all.count { it.done }}/${all.size}", Modifier.fillMaxWidth()) { list = name; new = "" }
        Input(new, "Name of a new list", a, Modifier.fillMaxWidth()) { new = it }
        if (new.isNotBlank()) Btn("Create list", Modifier.fillMaxWidth(), strong = true) { list = new.trim(); new = "" }
    } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        T(open, 18.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Input(new, "Add an item", a, Modifier.weight(1f)) { new = it }
            Btn("Add") { if (new.isNotBlank()) { a.store.addItem(open, new.trim()); new = ""; reload() } }
        }
        LazyColumn { items(items.filter { it.list == open }, key = { it.id }) { i ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                T((if (i.done) "[x]  " else "[  ]  ") + i.text, color = if (i.done) Grey else White, done = i.done,
                    modifier = Modifier.weight(1f).clickable { a.store.setDone(i.id, !i.done); reload() }.padding(vertical = 14.dp))
                T("Delete", 13.sp, Grey, Modifier.clickable { a.store.deleteItem(i.id); reload() }.padding(14.dp))
            }
        } }
    }
}

@Composable
private fun GuidesScreen(a: MainActivity) {
    val files = remember { a.assets.list("guides").orEmpty().sorted() }
    var guide by remember { mutableStateOf<String?>(null) }
    BackHandler(guide != null) { guide = null }
    fun title(f: String) = f.removeSuffix(".txt").substringAfter('_').replace('_', ' ')
    Column(Modifier.fillMaxSize().verticalScroll(remember(guide) { androidx.compose.foundation.ScrollState(0) }), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val g = guide
        if (g == null) for (f in files) Btn(title(f), Modifier.fillMaxWidth()) { guide = f }
        else {
            val lines = remember(g) { a.assets.open("guides/$g").bufferedReader().readLines() }
            for (l in lines) if (l.startsWith("# ")) T(l.drop(2), 20.sp, modifier = Modifier.padding(top = 12.dp)) else if (l.isNotBlank()) T(l)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SetupScreen(a: MainActivity) {
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf(a.packs.installed()) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Uri?>(null) }
    BackHandler(busy) { status = "Wait until the copy is finished" }

    val pickMaps = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            busy = true; a.power.keepAwake(true)
            try {
                for (u in uris) {
                    val label = withContext(Dispatchers.IO) { a.packs.import(u) { p -> scope.launch { if (busy) status = "Copying: $p%" } } }
                    status = "$label is ready"
                }
            } catch (e: Exception) { status = e.message ?: "The copy failed" }
            finally { busy = false; a.power.keepAwake(false); installed = a.packs.installed() }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u ->
        if (u != null) status = try {
            a.contentResolver.openOutputStream(u, "wt")!!.use { it.write(a.store.export().toByteArray()) }; "Backup saved"
        } catch (_: Exception) { "The backup could not be saved" }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { confirm = it }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        T("Map packs on this phone", 18.sp)
        if (installed.isEmpty()) T("None yet", color = Grey)
        for ((label, size) in installed) T("$label, ${size / 1_000_000} MB", color = Grey)
        if (!busy) Btn("Add map packs", Modifier.fillMaxWidth(), strong = true) { pickMaps.launch(arrayOf("*/*")) }
        status?.let { T(it) }
        T("Download the files first, then pick them here. You can select several. After that you can delete the downloaded copies.", 14.sp, Grey)
        T("Notes, lists and points", 18.sp, modifier = Modifier.padding(top = 16.dp))
        Btn("Save a backup file", Modifier.fillMaxWidth()) { save.launch("survival-backup.json") }
        Btn("Restore from a backup", Modifier.fillMaxWidth()) { load.launch(arrayOf("*/*")) }
        confirm?.let { u ->
            T("This replaces all notes, lists and points now in the app.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("Replace", Modifier.weight(1f), strong = true) {
                    status = try {
                        a.store.restore(a.contentResolver.openInputStream(u)!!.use { it.readBytes().decodeToString() }); "Backup restored"
                    } catch (_: Exception) { "This is not a valid backup. Nothing was changed." }
                    confirm = null
                }
                Btn("Cancel", Modifier.weight(1f)) { confirm = null }
            }
        }
        T("Map data © OpenStreetMap contributors (openstreetmap.org/copyright), tiles by Protomaps. Contour lines from Copernicus DEM GLO-30, © DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH 2014-2018, provided under COPERNICUS by the European Union and ESA. Map engine: MapLibre.", 12.sp, Grey, Modifier.padding(vertical = 16.dp))
    }
}

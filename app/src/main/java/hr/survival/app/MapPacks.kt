package hr.survival.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.Normalizer

data class Place(val name: String, val kind: String, val lat: Double, val lon: Double)

/** Map files on the phone, and the black and white style that draws them. */
class MapPacks(private val context: Context) {
    val dir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "maps").apply { mkdirs() }
    private fun pack(name: String) = File(dir, name).takeIf { it.isFile && it.length() > 0 }

    fun installed(): List<Pair<String, Long>> = NAMES.mapNotNull { (file, label) -> pack(file)?.let { label to it.length() } }

    /** Copies one picked file in. Returns its label, or throws with a message for the user. */
    fun import(uri: Uri, progress: (Int) -> Unit): String {
        val (name, size) = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) null else {
                val s = c.getColumnIndex(OpenableColumns.SIZE)
                c.getString(c.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) to (if (s >= 0 && !c.isNull(s)) c.getLong(s) else -1L)
            }
        } ?: throw IOException("Can't read this file")
        val label = NAMES[name] ?: throw IOException("$name is not a map pack. Expected: ${NAMES.keys.joinToString()}")
        if (size > 0 && dir.usableSpace < size + 200_000_000L) throw IOException("Not enough free space for $name")
        val part = File(dir, "$name.part")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Can't open $name")
            var copied = 0L; var last = -1
            input.use { i -> part.outputStream().use { o ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val n = i.read(buf); if (n < 0) break
                    o.write(buf, 0, n); copied += n
                    if (size > 0) { val p = (copied * 100 / size).toInt(); if (p != last) { last = p; progress(p) } }
                }
            } }
            if (size > 0 && copied != size) throw IOException("$name was not copied completely")
            if (!part.renameTo(File(dir, name))) throw IOException("Can't save $name")
        } finally { part.delete() }
        return label
    }

    // ---- search ----

    fun canSearch() = pack(SEARCH) != null

    fun search(text: String): List<Place> {
        val file = pack(SEARCH) ?: return emptyList()
        val words = normalise(text).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery(
                "SELECT p.name,p.kind,p.lat,p.lon FROM place p WHERE p.id IN (SELECT docid FROM place_fts WHERE place_fts MATCH ? LIMIT 5000) ORDER BY p.rank,length(p.name) LIMIT 40",
                arrayOf(words.joinToString(" ") { "$it*" }),
            ).use { c -> buildList { while (c.moveToNext()) add(Place(c.getString(0), c.getString(1), c.getDouble(2), c.getDouble(3))) } }
        }
    }

    // ---- style ----

    fun style(): String {
        val sources = JSONObject(); val layers = JSONArray(); val labels = JSONArray()
        layers.put(JSONObject("""{"id":"bg","type":"background","paint":{"background-color":"#000"}}"""))
        for ((id, file) in listOf("eu" to EUROPE, "hr" to CROSLO)) pack(file)?.let {
            sources.put(id, source(it)); baseLayers(id, layers); baseLabels(id, labels)
        }
        pack(CONTOURS)?.let {
            sources.put("ct", source(it))
            layers.put(JSONObject("""{"id":"ct-line","type":"line","source":"ct","source-layer":"contours","minzoom":12,
              "paint":{"line-color":["case",["==",["%",["get","ele"],100],0],"#4a4a4a","#2a2a2a"],"line-width":0.7}}"""))
            labels.put(JSONObject("""{"id":"ct-text","type":"symbol","source":"ct","source-layer":"contours","minzoom":13,
              "filter":["==",["%",["get","ele"],100],0],
              "layout":{"symbol-placement":"line","text-field":["to-string",["get","ele"]],"text-font":["NotoSansRegular"],"text-size":10},
              "paint":{"text-color":"#8a8a8a","text-halo-color":"#000","text-halo-width":1}}"""))
        }
        pack(OUTDOOR)?.let {
            sources.put("od", source(it))
            layers.put(JSONObject("""{"id":"od-dot","type":"circle","source":"od","source-layer":"outdoor","minzoom":11,
              "paint":{"circle-radius":3,"circle-color":["match",["get","group"],"water","#fff","#000"],"circle-stroke-color":"#fff","circle-stroke-width":1.2}}"""))
            labels.put(JSONObject("""{"id":"od-text","type":"symbol","source":"od","source-layer":"outdoor","minzoom":12,
              "layout":{"text-field":["get","label"],"text-font":["NotoSansRegular"],"text-size":11,"text-anchor":"top","text-offset":[0,0.5],"text-max-width":9},
              "paint":{"text-color":"#e0e0e0","text-halo-color":"#000","text-halo-width":1.2}}"""))
        }
        for (i in 0 until labels.length()) layers.put(labels.get(i))
        val empty = JSONObject("""{"type":"FeatureCollection","features":[]}""")
        for (id in listOf("points", "me")) sources.put(id, JSONObject().put("type", "geojson").put("data", empty))
        layers.put(JSONObject("""{"id":"points","type":"circle","source":"points","paint":{"circle-radius":5,"circle-color":"#000","circle-stroke-color":"#fff","circle-stroke-width":2.5}}"""))
        layers.put(JSONObject("""{"id":"points-text","type":"symbol","source":"points",
          "layout":{"text-field":["get","name"],"text-font":["NotoSansRegular"],"text-size":13,"text-anchor":"top","text-offset":[0,0.7]},
          "paint":{"text-color":"#fff","text-halo-color":"#000","text-halo-width":1.5}}"""))
        layers.put(JSONObject("""{"id":"me","type":"circle","source":"me","paint":{"circle-radius":7,"circle-color":"#fff","circle-stroke-color":"#000","circle-stroke-width":2}}"""))
        return JSONObject().put("version", 8).put("glyphs", "asset://glyphs/{fontstack}/{range}.pbf")
            .put("sources", sources).put("layers", layers).toString()
    }

    private fun source(f: File) = JSONObject().put("type", "vector").put("url", "pmtiles://file://${f.path}")

    private fun baseLayers(s: String, out: JSONArray) {
        fun fill(id: String, layer: String, color: String, extra: String = "") =
            out.put(JSONObject("""{"id":"$s-$id","type":"fill","source":"$s","source-layer":"$layer",$extra "paint":{"fill-color":"$color","fill-antialias":false}}"""))
        fun line(id: String, layer: String, filter: String, color: String, width: String, min: Int, dash: String = "") =
            out.put(JSONObject("""{"id":"$s-$id","type":"line","source":"$s","source-layer":"$layer","minzoom":$min,"filter":$filter,
              "paint":{"line-color":"$color","line-width":$width $dash}}"""))
        // The black land also hides the Europe pack under the detailed one.
        fill("earth", "earth", "#000000")
        fill("water", "water", "#1c1c1c", """"filter":["in","Polygon",["geometry-type"]],""")
        line("coast", "earth", """["in","Polygon",["geometry-type"]]""", "#6a6a6a", "0.8", 0)
        line("river", "water", """["all",["in","LineString",["geometry-type"]],["in",["get","kind_detail"],["literal",["river","canal"]]]]""", "#555555", "1.2", 8)
        line("stream", "water", """["all",["in","LineString",["geometry-type"]],["==",["get","kind_detail"],"stream"]]""", "#444444", "0.8", 13)
        line("border", "boundaries", """["<=",["get","kind_detail"],2]""", "#8a8a8a", "1", 0, ""","line-dasharray":[4,3]""")
        fill("house", "buildings", "#333333", """"minzoom":13,"filter":["!=",["get","kind"],"address"],""")
        line("path", "roads", """["==",["get","kind"],"path"]""", "#9a9a9a", "1", 12, ""","line-dasharray":[3,2]""")
        line("rail", "roads", """["==",["get","kind"],"rail"]""", "#5a5a5a", "1", 10, ""","line-dasharray":[6,2]""")
        line("minor", "roads", """["==",["get","kind"],"minor_road"]""", "#8a8a8a", """["interpolate",["linear"],["zoom"],11,0.4,16,2.5]""", 11)
        line("major", "roads", """["==",["get","kind"],"major_road"]""", "#c4c4c4", """["interpolate",["linear"],["zoom"],7,0.5,16,4]""", 7)
        line("motorway", "roads", """["==",["get","kind"],"highway"]""", "#ffffff", """["interpolate",["linear"],["zoom"],4,0.6,16,5]""", 4)
    }

    private fun baseLabels(s: String, out: JSONArray) {
        fun text(id: String, layer: String, min: Int, filter: String, field: String, size: String, color: String, more: String = "") =
            out.put(JSONObject("""{"id":"$s-$id","type":"symbol","source":"$s","source-layer":"$layer","minzoom":$min,"filter":$filter,
              "layout":{"text-field":$field,"text-font":["NotoSansRegular"],"text-size":$size $more},
              "paint":{"text-color":"$color","text-halo-color":"#000","text-halo-width":1.4}}"""))
        text("number", "buildings", 17, """["==",["get","kind"],"address"]""", """["get","addr_housenumber"]""", "10", "#9a9a9a")
        text("street", "roads", 14, """["has","name"]""", """["get","name"]""", "11", "#bdbdbd", ""","symbol-placement":"line"""")
        text("peak", "pois", 11, """["==",["get","kind"],"peak"]""", """["get","name"]""", "11", "#c8c8c8")
        text("place", "places", 3, """["==",["get","kind"],"locality"]""", """["get","name"]""",
            """["interpolate",["linear"],["zoom"],4,11,12,16]""", "#ffffff",
            ""","symbol-sort-key":["-",0,["coalesce",["get","population_rank"],0]],"text-max-width":8""")
        text("country", "places", 2, """["==",["get","kind"],"country"]""", """["get","name"]""", "13", "#8a8a8a")
    }

    companion object {
        const val CROSLO = "croatia-slovenia.pmtiles"
        const val OUTDOOR = "outdoor.pmtiles"
        const val CONTOURS = "contours.pmtiles"
        const val SEARCH = "search.db"
        const val EUROPE = "europe.pmtiles"
        val NAMES = linkedMapOf(
            CROSLO to "Croatia and Slovenia", OUTDOOR to "Water, huts and shelters", CONTOURS to "Contour lines",
            SEARCH to "Place search", EUROPE to "Europe",
        )

        /** Must match norm() in scripts/pack_osm.py. */
        fun normalise(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "").replace('đ', 'd')
    }
}

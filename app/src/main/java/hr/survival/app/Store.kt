package hr.survival.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

data class Note(val id: Long, val text: String)
data class Item(val id: Long, val list: String, val text: String, val done: Boolean)
data class Point(val id: Long, val name: String, val lat: Double, val lon: Double)

/** Notes, checklists and saved points. Everything stays in one small database on the phone. */
class Store(context: Context) : SQLiteOpenHelper(context, "survival.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE note(id INTEGER PRIMARY KEY, text TEXT NOT NULL)")
        db.execSQL("CREATE TABLE item(id INTEGER PRIMARY KEY, list TEXT NOT NULL, text TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE point(id INTEGER PRIMARY KEY, name TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL)")
        for ((list, items) in DEFAULT_LISTS) for (text in items) {
            db.insert("item", null, ContentValues().apply { put("list", list); put("text", text) })
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit

    fun notes(): List<Note> = readableDatabase.rawQuery("SELECT id,text FROM note ORDER BY id DESC", null).use { c ->
        buildList { while (c.moveToNext()) add(Note(c.getLong(0), c.getString(1))) }
    }

    /** Returns the note's id. A blank note is removed. */
    fun saveNote(id: Long?, text: String): Long? {
        if (text.isBlank()) { id?.let(::deleteNote); return null }
        val v = ContentValues().apply { put("text", text) }
        if (id == null) return writableDatabase.insert("note", null, v)
        writableDatabase.update("note", v, "id=?", arrayOf("$id"))
        return id
    }

    fun deleteNote(id: Long) { writableDatabase.delete("note", "id=?", arrayOf("$id")) }

    fun items(): List<Item> = readableDatabase.rawQuery("SELECT id,list,text,done FROM item ORDER BY id", null).use { c ->
        buildList { while (c.moveToNext()) add(Item(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3) == 1)) }
    }

    fun addItem(list: String, text: String) {
        writableDatabase.insert("item", null, ContentValues().apply { put("list", list); put("text", text) })
    }

    fun setDone(id: Long, done: Boolean) {
        writableDatabase.update("item", ContentValues().apply { put("done", if (done) 1 else 0) }, "id=?", arrayOf("$id"))
    }

    fun deleteItem(id: Long) { writableDatabase.delete("item", "id=?", arrayOf("$id")) }

    fun points(): List<Point> = readableDatabase.rawQuery("SELECT id,name,lat,lon FROM point ORDER BY id DESC", null).use { c ->
        buildList { while (c.moveToNext()) add(Point(c.getLong(0), c.getString(1), c.getDouble(2), c.getDouble(3))) }
    }

    fun addPoint(name: String, lat: Double, lon: Double) {
        writableDatabase.insert("point", null, ContentValues().apply { put("name", name); put("lat", lat); put("lon", lon) })
    }

    fun deletePoint(id: Long) { writableDatabase.delete("point", "id=?", arrayOf("$id")) }

    fun export(): String = JSONObject()
        .put("notes", JSONArray(notes().map { it.text }))
        .put("items", JSONArray(items().map { JSONObject().put("list", it.list).put("text", it.text).put("done", it.done) }))
        .put("points", JSONArray(points().map { JSONObject().put("name", it.name).put("lat", it.lat).put("lon", it.lon) }))
        .toString(2)

    /** Replaces everything with the backup. A broken file changes nothing. */
    fun restore(json: String) {
        val o = JSONObject(json)
        val notes = o.getJSONArray("notes"); val items = o.getJSONArray("items"); val points = o.getJSONArray("points")
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (t in listOf("note", "item", "point")) db.delete(t, null, null)
            for (i in notes.length() - 1 downTo 0) saveNote(null, notes.getString(i))
            for (i in 0 until items.length()) items.getJSONObject(i).let {
                db.insert("item", null, ContentValues().apply {
                    put("list", it.getString("list")); put("text", it.getString("text")); put("done", if (it.getBoolean("done")) 1 else 0)
                })
            }
            for (i in points.length() - 1 downTo 0) points.getJSONObject(i).let {
                addPoint(it.getString("name"), it.getDouble("lat"), it.getDouble("lon"))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    companion object {
        val DEFAULT_LISTS = linkedMapOf(
            "Go bag" to listOf("Water, 3 l per person per day", "Water filter or tablets", "Food that needs no cooking", "First aid kit and own medicines",
                "Headlamp and batteries", "Power bank and cable", "Lighter and matches, kept dry", "Knife or multitool", "Warm layer and rain jacket",
                "Emergency blanket", "Whistle", "Paper map and compass", "Copies of documents", "Cash in small notes"),
            "Before a trip" to listOf("Someone knows the route and return time", "Phone charged to 100%", "Map opens in airplane mode",
                "Weather checked", "Own position tested on the map"),
            "If you are lost" to listOf("Stop, sit down, drink", "Check injuries and treat them", "Get one GPS fix and save the point",
                "Call or text 112 if there is signal", "Switch on airplane mode and battery saver", "Put on dry, warm clothes",
                "Find shelter before dark", "Stay in one place and make yourself visible"),
        )
    }
}

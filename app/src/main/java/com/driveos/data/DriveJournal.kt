package com.driveos.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class TracePoint(val lat: Double, val lon: Double, val time: Long, val stopped: Boolean)
data class Replay(val points: List<TracePoint>, val tag: String)
data class MileageKey(val driver: String, val date: String)

/** Private to this tablet. Coordinates are excluded from Android backups and CSV. */
object DriveJournal {
    private lateinit var database: SQLiteDatabase

    fun init(context: Context) {
        database = SQLiteDatabase.openOrCreateDatabase(File(context.noBackupFilesDir, "journal.db"), null)
        database.execSQL("CREATE TABLE IF NOT EXISTS trace(trip INTEGER, t INTEGER, lat REAL, lon REAL, stopped INTEGER, PRIMARY KEY(trip,t))")
        database.execSQL("CREATE TABLE IF NOT EXISTS shares(trip INTEGER, driver TEXT, day TEXT, miles REAL, PRIMARY KEY(trip,driver,day))")
        database.execSQL("CREATE TABLE IF NOT EXISTS labels(trip INTEGER PRIMARY KEY, label TEXT)")
    }

    fun checkpoint(id: Long, points: List<TracePoint>, shares: Map<MileageKey, Double>) {
        if (id < 0) return
        database.beginTransaction()
        try {
            for (p in points) database.execSQL("INSERT OR REPLACE INTO trace VALUES(?,?,?,?,?)",
                arrayOf(id, p.time, p.lat, p.lon, if (p.stopped) 1 else 0))
            for ((key, miles) in shares) database.execSQL("INSERT OR REPLACE INTO shares VALUES(?,?,?,?)",
                arrayOf(id, key.driver, key.date, miles))
            database.setTransactionSuccessful()
        } finally { database.endTransaction() }
    }

    fun today(driver: String): Double = database.rawQuery(
        "SELECT SUM(miles) FROM shares WHERE driver=? AND day=?", arrayOf(driver, LocalDate.now().toString())
    ).use { if (it.moveToFirst()) it.getDouble(0) else 0.0 }

    fun load(id: Long): Replay {
        val args = arrayOf(id.toString())
        val points = database.rawQuery("SELECT lat,lon,t,stopped FROM trace WHERE trip=? ORDER BY t",args).use { c ->
            buildList { while (c.moveToNext()) add(TracePoint(c.getDouble(0),c.getDouble(1),c.getLong(2),c.getInt(3)==1)) }
        }
        val tag = database.rawQuery("SELECT label FROM labels WHERE trip=?",args).use { if (it.moveToFirst()) it.getString(0) else "" }
        return Replay(points,tag)
    }

    fun label(id: Long, tag: String) = database.execSQL("INSERT OR REPLACE INTO labels VALUES(?,?)", arrayOf(id,tag))
    fun erase(id: Long) = database.execSQL("DELETE FROM trace WHERE trip=?",arrayOf(id))
}

/** Only accepted moving intervals accrue mileage. Discard everything if the drive never qualifies. */
class DriveLog {
    val shares = mutableMapOf<MileageKey,Double>()
    val pending = mutableListOf<TracePoint>()
    var driver: Driver? = null
        private set
    private var sampleAt = 0L
    private var record = true

    fun move(prev: Fix, f: Fix, delta: Double, who: Driver, enabled: Boolean) {
        driver = who
        val day = Instant.ofEpochMilli(f.time).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val key = MileageKey(who.id,day)
        shares[key] = (shares[key] ?: 0.0) + delta
        if (!enabled) record = false
        if (!record) return
        if (sampleAt == 0L) mark(prev)
        if (f.time - sampleAt >= 4_000) mark(f)
    }

    fun mark(f: Fix, stop: Boolean = false) {
        if (!record) return
        pending.add(TracePoint(f.lat,f.lon,f.time,stop))
        sampleAt = f.time
    }
}

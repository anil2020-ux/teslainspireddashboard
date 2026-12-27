package com.driveos.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Calendar

data class Trip(
    val id: Long,
    val start: Long,
    val end: Long,
    val miles: Double,
    val maxMph: Double,
    val movingSec: Long,
)

data class DayMiles(val label: String, val miles: Double)

data class TripSummary(
    val today: Double = 0.0,
    val week: Double = 0.0,
    val month: Double = 0.0,
    val last7: List<DayMiles> = emptyList(),
    val recent: List<Trip> = emptyList(),
    val monthDriveSec: Long = 0,
    val totalMiles: Double = 0.0,
)

private class TripDb(context: Context) : SQLiteOpenHelper(context, "trips.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE trips (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "start INTEGER NOT NULL, " +
                "end_time INTEGER NOT NULL, " +
                "miles REAL NOT NULL, " +
                "max_mph REAL NOT NULL, " +
                "moving_sec INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX trips_start ON trips(start)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
}

/** Trip log on the unit, plus day/week/month totals for the Trips screen. */
object TripsRepo {
    private lateinit var db: TripDb
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _summary = MutableStateFlow(TripSummary())
    val summary: StateFlow<TripSummary> = _summary

    @Volatile private var total = 0.0
    private var unsaved = 0.0

    fun init(context: Context) {
        db = TripDb(context.applicationContext)
        total = Prefs.totalMiles()
        refresh()
    }

    val totalMiles: Double get() = total

    fun addMiles(m: Double) {
        total += m
        unsaved += m
        if (unsaved > 0.05) {
            Prefs.setTotalMiles(total)
            unsaved = 0.0
        }
    }

    fun flushTotal() = Prefs.setTotalMiles(total)

    fun insert(start: Long): Long {
        val v = ContentValues().apply {
            put("start", start); put("end_time", start); put("miles", 0.0); put("max_mph", 0.0); put("moving_sec", 0L)
        }
        return db.writableDatabase.insert("trips", null, v)
    }

    fun update(id: Long, end: Long, miles: Double, maxMph: Double, movingSec: Long) {
        val v = ContentValues().apply {
            put("end_time", end); put("miles", miles); put("max_mph", maxMph); put("moving_sec", movingSec)
        }
        db.writableDatabase.update("trips", v, "id = ?", arrayOf(id.toString()))
    }

    fun delete(id: Long) {
        db.writableDatabase.delete("trips", "id = ?", arrayOf(id.toString()))
    }

    fun all(): List<Trip> = query("SELECT * FROM trips ORDER BY start DESC", emptyArray())

    fun refresh() {
        io.launch {
            val now = System.currentTimeMillis()
            val dayStart = startOfDay(now)
            val weekStart = Calendar.getInstance().apply {
                timeInMillis = dayStart
                set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
                if (timeInMillis > dayStart) add(Calendar.WEEK_OF_YEAR, -1)
            }.timeInMillis
            val monthStart = Calendar.getInstance().apply {
                timeInMillis = dayStart
                set(Calendar.DAY_OF_MONTH, 1)
            }.timeInMillis

            val days = (6 downTo 0).map { back ->
                val cal = Calendar.getInstance().apply { timeInMillis = dayStart; add(Calendar.DAY_OF_YEAR, -back) }
                val from = cal.timeInMillis
                cal.add(Calendar.DAY_OF_YEAR, 1)
                val label = if (back == 0) "Today" else
                    java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault()).format(from)
                DayMiles(label, milesBetween(from, cal.timeInMillis))
            }

            _summary.value = TripSummary(
                today = milesBetween(dayStart, Long.MAX_VALUE),
                week = milesBetween(weekStart, Long.MAX_VALUE),
                month = milesBetween(monthStart, Long.MAX_VALUE),
                last7 = days,
                recent = query("SELECT * FROM trips ORDER BY start DESC LIMIT 20", emptyArray()),
                monthDriveSec = secondsBetween(monthStart, Long.MAX_VALUE),
                totalMiles = total,
            )
        }
    }

    private fun milesBetween(from: Long, to: Long): Double =
        db.readableDatabase.rawQuery(
            "SELECT IFNULL(SUM(miles), 0) FROM trips WHERE start >= ? AND start < ?",
            arrayOf(from.toString(), to.toString())
        ).use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }

    private fun secondsBetween(from: Long, to: Long): Long =
        db.readableDatabase.rawQuery(
            "SELECT IFNULL(SUM(moving_sec), 0) FROM trips WHERE start >= ? AND start < ?",
            arrayOf(from.toString(), to.toString())
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    private fun query(sql: String, args: Array<String>): List<Trip> =
        db.readableDatabase.rawQuery(sql, args).use { c ->
            val out = ArrayList<Trip>()
            while (c.moveToNext()) {
                out += Trip(
                    id = c.getLong(c.getColumnIndexOrThrow("id")),
                    start = c.getLong(c.getColumnIndexOrThrow("start")),
                    end = c.getLong(c.getColumnIndexOrThrow("end_time")),
                    miles = c.getDouble(c.getColumnIndexOrThrow("miles")),
                    maxMph = c.getDouble(c.getColumnIndexOrThrow("max_mph")),
                    movingSec = c.getLong(c.getColumnIndexOrThrow("moving_sec")),
                )
            }
            out
        }

    private fun startOfDay(t: Long): Long = Calendar.getInstance().apply {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}

/** Odometer and fuel estimates worked out from logged miles. */
object VehicleMath {
    fun odometer(s: AppSettings, total: Double): Double? =
        if (s.odometerBase <= 0f) null else s.odometerBase + (total - s.odometerBaseTotal)

    fun milesSinceFill(s: AppSettings, total: Double): Double = (total - s.fillTotal.coerceAtLeast(0f)).coerceAtLeast(0.0)

    // Older installs only recorded mileage at a full tank.
    fun rangeMiles(s: AppSettings, total: Double): Double {
        val gallons = if (s.fuelGal < 0f) s.tankGal else s.fuelGal.coerceAtMost(s.tankGal)
        return (gallons * s.mpg - milesSinceFill(s, total)).coerceAtLeast(0.0)
    }

    fun recordFuel(s: AppSettings, total: Double, gallons: Float) = s.copy(
        previousFillTotal = s.fillTotal,
        previousFuelGal = s.fuelGal,
        fillTotal = total.toFloat(),
        fuelGal = gallons.coerceIn(0f, s.tankGal),
    )

    fun gallonsLeft(s: AppSettings, total: Double): Double =
        if (s.mpg <= 0f) 0.0 else rangeMiles(s, total) / s.mpg
}

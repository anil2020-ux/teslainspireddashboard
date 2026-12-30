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

/** Publish each accepted GPS increment without re-querying the trip history. */
internal class LiveMileage(private val save: (Double) -> Unit) {
    private val total = MutableStateFlow(0.0)
    val readings: StateFlow<Double> = total
    private var unsaved = 0.0

    fun restore(miles: Double) {
        total.value = miles
        unsaved = 0.0
    }

    fun add(miles: Double) {
        if (!miles.isFinite() || miles <= 0) return
        total.value += miles
        unsaved += miles
        if (unsaved >= 0.05) flush()
    }

    fun flush() {
        if (unsaved <= 0) return
        save(total.value)
        unsaved = 0.0
    }
}

data class Trip(
    val id: Long,
    val start: Long,
    val end: Long,
    val miles: Double,
    val maxMph: Double,
    val movingSec: Long,
    val gallons: Double,
) {
    val elapsedSec get() = ((end - start) / 1000).coerceAtLeast(0)
}

data class DayMiles(val label: String, val miles: Double)

data class TripSummary(
    val today: Double = 0.0,
    val week: Double = 0.0,
    val month: Double = 0.0,
    val last7: List<DayMiles> = emptyList(),
    val weekGallons: Double = 0.0,
    val monthGallons: Double = 0.0,
    val weekDriveSec: Long = 0,
    val monthDriveSec: Long = 0,
    val totalMiles: Double = 0.0,
)

private class TripDb(context: Context) : SQLiteOpenHelper(context, "trips.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE trips (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "start INTEGER NOT NULL, " +
                "end_time INTEGER NOT NULL, " +
                "miles REAL NOT NULL, " +
                "max_mph REAL NOT NULL, " +
                "moving_sec INTEGER NOT NULL, gallons REAL)"
        )
        db.execSQL("CREATE INDEX trips_start ON trips(start)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE trips ADD COLUMN gallons REAL")
    }
}

/** Trip log on the unit, plus day/week/month totals for the Trips screen. */
object TripsRepo {
    private lateinit var db: TripDb
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _summary = MutableStateFlow(TripSummary())
    val summary: StateFlow<TripSummary> = _summary

    private val mileage = LiveMileage(Prefs::setTotalMiles)
    val liveMiles: StateFlow<Double> get() = mileage.readings
    val totalMiles: Double get() = liveMiles.value

    fun init(context: Context) {
        db = TripDb(context.applicationContext)
        mileage.restore(Prefs.totalMiles())
        refresh()
    }

    fun addMiles(m: Double) = mileage.add(m)
    fun flushTotal() = mileage.flush()

    fun checkpoint(id: Long, start: Long, end: Long, miles: Double, maxMph: Double,
                   movingSec: Long, gallons: Double): Long {
        flushTotal()
        val values = ContentValues().apply {
            put("start", start)
            put("end_time", end)
            put("miles", miles)
            put("max_mph", maxMph)
            put("moving_sec", movingSec)
            put("gallons", gallons)
        }
        val database = db.writableDatabase
        if (id < 0) return database.insert("trips", null, values)
        database.update("trips", values, "id = ?", arrayOf(id.toString()))
        return id
    }

    fun all(): List<Trip> = query("SELECT * FROM trips WHERE miles > 0 ORDER BY start DESC", emptyArray())

    fun onDay(day: java.time.LocalDate): List<Trip> {
        val zone = java.time.ZoneId.systemDefault()
        fun midnight(d: java.time.LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli().toString()
        return query("SELECT * FROM trips WHERE miles > 0 AND start >= ? AND start < ? ORDER BY start DESC",
            arrayOf(midnight(day), midnight(day.plusDays(1))))
    }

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
                weekGallons = gallonsSince(weekStart),
                monthGallons = gallonsSince(monthStart),
                weekDriveSec = secondsBetween(weekStart, Long.MAX_VALUE),
                monthDriveSec = secondsBetween(monthStart, Long.MAX_VALUE),
                totalMiles = this@TripsRepo.totalMiles,
            )
        }
    }

    private fun milesBetween(from: Long, to: Long): Double =
        db.readableDatabase.rawQuery(
            "SELECT IFNULL(SUM(miles), 0) FROM trips WHERE start >= ? AND start < ?",
            arrayOf(from.toString(), to.toString())
        ).use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }

    private fun gallonsSince(from: Long): Double =
        db.readableDatabase.rawQuery(
            "SELECT SUM(COALESCE(gallons, miles / CAST(? AS REAL))) FROM trips WHERE start >= ?",
            arrayOf(Prefs.settings.value.mpg.coerceAtLeast(1f).toString(), from.toString())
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
                    gallons = c.getColumnIndexOrThrow("gallons").let { column ->
                        if (c.isNull(column)) c.getDouble(c.getColumnIndexOrThrow("miles")) /
                            Prefs.settings.value.mpg.coerceAtLeast(1f)
                        else c.getDouble(column)
                    },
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

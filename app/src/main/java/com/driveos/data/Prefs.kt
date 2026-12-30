package com.driveos.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Every user setting in one place. Saved to SharedPreferences on each change. */
data class AppSettings(
    // Display
    val fullScreen: Boolean = true,
    val brightness: Int = 0,          // 0 = follow the device
    val dimAtNight: Boolean = true,
    val voiceNav: Boolean = true,
    val useTolls: Boolean = false,
    val statusIcons: Boolean = true,
    val recordUnplugged: Boolean = true,  // log miles and gas when the car moves with the tablet unplugged
    val clock24: Boolean = false,
    val metric: Boolean = false,
    val accent: Long = 0xFF3E8BFF,

    // Speed alerts
    val speedWarn: Boolean = true,
    val jamCard: Boolean = true,
    val incidentSigns: Boolean = true,
    val incidentSound: Boolean = true,
    val closureDetours: Boolean = true,
    val jamVoice: Boolean = true,
    val schoolCard: Boolean = true,
    val schoolChime: Boolean = true,
    val tolerance: Int = 5,
    val sound: String = "Ding",       // Ding, Chime, Voice
    val repeatSec: Int = 15,          // 0 = once
    val warnVolume: Int = 80,
    val duck: Boolean = true,
    val showSign: Boolean = true,

    // Map & marker
    val markerShape: String = "Car",  // Car, Arrow, Dot
    val markerColor: Long = 0xFFE5484D,
    val markerSize: Int = 110,
    val headingUp: Boolean = true,
    val nightLook: String = "Black",    // Black, Carbon, Midnight, Graphite, Ocean
    val mapTheme: String = "Auto",    // Day, Night, Auto
    val zoomWithSpeed: Boolean = true,
    val immersiveNavigation: Boolean = false,
    val driverView: Boolean = true,      // the road seen from the driver's seat
    val mapZoom: Float = 0f,          // set with the + and - buttons on the map
    val traffic: Boolean = false,
    val tomtomKey: String = "",
    val aiProvider: String = "Claude",  // who retells trip facts: Claude, ChatGPT, DeepSeek or Gemini
    val aiKey: String = "",             // one API key each, so switching keeps them
    val openaiKey: String = "",
    val deepseekKey: String = "",
    val geminiKey: String = "",

    // Vehicle
    val vehicleName: String = "2013 Toyota Corolla",
    val tankGal: Float = 13.2f,
    val mpg: Float = 29f,
    val odometerBase: Float = 0f,       // dash reading the user entered
    val odometerBaseTotal: Float = 0f,  // logged miles at the moment they entered it
    val previousFillTotal: Float = -1f,
    val previousFuelGal: Float = -1f,
    val fuelGal: Float = -1f,
    val fillTotal: Float = -1f,         // logged miles at fuel reading, -1 = never set
    val lowFuelAlert: Boolean = true,
    val showRange: Boolean = true,      // miles left on the dashboard
    val showMpg: Boolean = true,        // the car's mpg on the dashboard
    val screenWithPower: Boolean = false, // screen on and off with the car charger
    val musicWithPower: Boolean = true,   // music starts and stops with the car charger
    val alertsOnly: Boolean = false,    // speak warnings but not each turn
    val showOdo: Boolean = true,        // the car's total miles on the dashboard
    val landmarks: Boolean = true,      // mark something easy to see at turns
    val tripFacts: Boolean = true,      // tell about places on longer drives
    val briefing: Boolean = true,
    val farewell: Boolean = true,
    val recordReplay: Boolean = true,
    val driveTesting: Boolean = false,  // unlocks Settings and updates while moving
    val calmHome: Boolean = true,       // a softer drive back home

    // Android Auto / CarPlay
    val projectionPackage: String = "",
    val returnGuard: Boolean = false,
    val carX: Int = 0,                      // where the car sits: -100 left .. 100 right, 0 is the middle
    val carY: Int = 0,                      // -100 higher .. 100 lower
    val musicSource: String = "BitChord",   // BitChord (on this unit) or Phone (over Bluetooth)
)

object Prefs {
    private lateinit var sp: SharedPreferences   // the car, and the owner's own settings
    private lateinit var me: SharedPreferences   // whoever is driving
    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings

    fun init(context: Context) {
        sp = context.getSharedPreferences("driveos", Context.MODE_PRIVATE)
        me = sp
        Drivers.init(context)
    }

    private fun file(id: String) = "driveos_$id"

    fun openDriver(context: Context, id: String) {
        me = if (id == "owner") sp else context.getSharedPreferences(file(id), Context.MODE_PRIVATE)
        _settings.value = load()
    }

    fun farewellEnabled(context: Context, id: String): Boolean {
        val profile = if (id == "owner") sp else context.getSharedPreferences(file(id), Context.MODE_PRIVATE)
        return profile.getBoolean("farewell", true)
    }

    fun deleteDriver(context: Context, id: String) { if (id != "owner") context.deleteSharedPreferences(file(id)) }

    fun car(key: String, default: String): String = sp.getString(key, default) ?: default
    fun setCar(key: String, value: String) { sp.edit().putString(key, value).apply() }
    fun mediaVolume(): Int = me.getInt("media_volume", -1)
    fun setMediaVolume(percent: Int) { me.edit().putInt("media_volume", percent).apply() }

    fun update(change: (AppSettings) -> AppSettings) {
        val next = change(_settings.value)
        _settings.value = next
        save(next)
    }

    // ---- Logged miles, written often, kept apart from settings ----
    fun totalMiles(): Double = sp.getFloat("total_miles", 0f).toDouble()
    fun setTotalMiles(v: Double) { sp.edit().putFloat("total_miles", v.toFloat()).apply() }

    // Store only per-driver overrides of the phone's starred contact rows.
    fun favorite(id: Long, starred: Boolean) = me.getBoolean("favorite_$id", starred)
    fun setFavorite(id: Long, favorite: Boolean) { me.edit().putBoolean("favorite_$id", favorite).apply() }

    fun recentPlaces(): String = me.getString("recent_places", "[]") ?: "[]"
    fun setRecentPlaces(json: String) { me.edit().putString("recent_places", json).apply() }

    // ---- Speed limits the user set by hand, per OpenStreetMap road id ----
    fun limitOverrides(): Map<Long, Int> =
        (sp.getString("limit_overrides", "") ?: "")
            .split(',')
            .mapNotNull { e ->
                val p = e.split(':')
                if (p.size == 2) p[0].toLongOrNull()?.let { id -> p[1].toIntOrNull()?.let { id to it } } else null
            }.toMap()

    fun setLimitOverride(wayId: Long, mph: Int?) {
        val m = limitOverrides().toMutableMap()
        if (mph == null) m.remove(wayId) else m[wayId] = mph
        sp.edit().putString("limit_overrides", m.entries.joinToString(",") { "${it.key}:${it.value}" }).apply()
    }

    private fun load(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            fullScreen = me.getBoolean("fullScreen", d.fullScreen),
            brightness = me.getInt("brightness", d.brightness),
            dimAtNight = me.getBoolean("dimAtNight", d.dimAtNight),
            voiceNav = me.getBoolean("voiceNav", d.voiceNav),
            useTolls = me.getBoolean("useTolls", d.useTolls),
            statusIcons = me.getBoolean("statusIcons", d.statusIcons),
            recordUnplugged = me.getBoolean("recordUnplugged", d.recordUnplugged),
            clock24 = me.getBoolean("clock24", d.clock24),
            metric = me.getBoolean("metric", d.metric),
            accent = me.getLong("accent", d.accent),
            speedWarn = me.getBoolean("speedWarn", d.speedWarn),
            jamCard = me.getBoolean("jamCard", d.jamCard),
            incidentSigns = me.getBoolean("incidentSigns", d.incidentSigns),
            incidentSound = me.getBoolean("incidentSound", d.incidentSound),
            closureDetours = me.getBoolean("closureDetours", d.closureDetours),
            jamVoice = me.getBoolean("jamVoice", d.jamVoice),
            schoolCard = me.getBoolean("schoolCard", d.schoolCard),
            schoolChime = me.getBoolean("schoolChime", d.schoolChime),
            tolerance = me.getInt("tolerance", d.tolerance),
            sound = (me.getString("sound", d.sound) ?: d.sound).let { if (it == "Beep") "Ding" else it },
            repeatSec = me.getInt("repeatSec", d.repeatSec),
            warnVolume = me.getInt("warnVolume", d.warnVolume),
            duck = me.getBoolean("duck", d.duck),
            showSign = me.getBoolean("showSign", d.showSign),
            markerShape = me.getString("markerShape", d.markerShape) ?: d.markerShape,
            markerColor = me.getLong("markerColor", d.markerColor),
            markerSize = me.getInt("markerSize", d.markerSize),
            headingUp = me.getBoolean("headingUp", d.headingUp),
            nightLook = me.getString("mapLook2", d.nightLook) ?: d.nightLook,
            mapTheme = me.getString("mapTheme2", d.mapTheme) ?: d.mapTheme,
            zoomWithSpeed = me.getBoolean("zoomWithSpeed", d.zoomWithSpeed),
            immersiveNavigation = me.getBoolean("immersiveNavigation", d.immersiveNavigation),
            driverView = me.getBoolean("driverView", d.driverView),
            mapZoom = me.getFloat("mapZoom", d.mapZoom),
            traffic = me.getBoolean("traffic", !sp.getString("tomtomKey", "").isNullOrBlank()),
            tomtomKey = sp.getString("tomtomKey", d.tomtomKey) ?: d.tomtomKey,
            aiKey = sp.getString("aiKey", d.aiKey) ?: d.aiKey,
            aiProvider = sp.getString("aiProvider", d.aiProvider) ?: d.aiProvider,
            openaiKey = sp.getString("openaiKey", "").orEmpty(),
            deepseekKey = sp.getString("deepseekKey", "").orEmpty(),
            geminiKey = sp.getString("geminiKey", "").orEmpty(),
            vehicleName = sp.getString("vehicleName", d.vehicleName) ?: d.vehicleName,
            tankGal = sp.getFloat("tankGal", d.tankGal),
            mpg = sp.getFloat("mpg", d.mpg),
            odometerBase = sp.getFloat("odometerBase", d.odometerBase),
            odometerBaseTotal = sp.getFloat("odometerBaseTotal", d.odometerBaseTotal),
            previousFillTotal = sp.getFloat("previousFillTotal", d.previousFillTotal),
            previousFuelGal = sp.getFloat("previousFuelGal", d.previousFuelGal),
            fuelGal = sp.getFloat("fuelGal", d.fuelGal),
            fillTotal = sp.getFloat("fillTotal", d.fillTotal),
            lowFuelAlert = me.getBoolean("lowFuelAlert", d.lowFuelAlert),
            showRange = me.getBoolean("showRange", d.showRange),
            showMpg = me.getBoolean("showMpg", d.showMpg),
            showOdo = me.getBoolean("showOdo", d.showOdo),
            alertsOnly = me.getBoolean("alertsOnly", d.alertsOnly),
            screenWithPower = me.getBoolean("screenWithPower", d.screenWithPower),
            musicWithPower = me.getBoolean("musicWithPower", d.musicWithPower),
            landmarks = me.getBoolean("landmarks", d.landmarks),
            tripFacts = me.getBoolean("tripFacts", d.tripFacts),
            briefing = me.getBoolean("briefing", d.briefing),
            farewell = me.getBoolean("farewell", d.farewell),
            recordReplay = me.getBoolean("recordReplay", d.recordReplay),
            driveTesting = me.getBoolean("driveTesting", d.driveTesting),
            calmHome = me.getBoolean("calmHome", d.calmHome),
            projectionPackage = sp.getString("projectionPackage", d.projectionPackage) ?: d.projectionPackage,
            returnGuard = sp.getBoolean("returnGuard", d.returnGuard),
            carX = me.getInt("carX", d.carX),
            carY = me.getInt("carY", d.carY),
            musicSource = me.getString("musicSource", d.musicSource) ?: d.musicSource,
        )
    }

    private fun save(s: AppSettings) {
        me.edit()
            .putBoolean("fullScreen", s.fullScreen)
            .putInt("brightness", s.brightness)
            .putBoolean("dimAtNight", s.dimAtNight)
            .putBoolean("voiceNav", s.voiceNav)
            .putBoolean("useTolls", s.useTolls)
            .putBoolean("statusIcons", s.statusIcons)
            .putBoolean("recordUnplugged", s.recordUnplugged)
            .putBoolean("clock24", s.clock24)
            .putBoolean("metric", s.metric)
            .putLong("accent", s.accent)
            .putBoolean("speedWarn", s.speedWarn)
            .putBoolean("jamCard", s.jamCard)
            .putBoolean("incidentSigns", s.incidentSigns)
            .putBoolean("incidentSound", s.incidentSound)
            .putBoolean("closureDetours", s.closureDetours)
            .putBoolean("jamVoice", s.jamVoice)
            .putBoolean("schoolCard", s.schoolCard)
            .putBoolean("schoolChime", s.schoolChime)
            .putInt("tolerance", s.tolerance)
            .putString("sound", s.sound)
            .putInt("repeatSec", s.repeatSec)
            .putInt("warnVolume", s.warnVolume)
            .putBoolean("duck", s.duck)
            .putBoolean("showSign", s.showSign)
            .putString("markerShape", s.markerShape)
            .putLong("markerColor", s.markerColor)
            .putInt("markerSize", s.markerSize)
            .putBoolean("headingUp", s.headingUp)
            .putString("mapLook2", s.nightLook)
            .putString("mapTheme2", s.mapTheme)
            .putBoolean("zoomWithSpeed", s.zoomWithSpeed)
            .putBoolean("immersiveNavigation", s.immersiveNavigation)
            .putBoolean("driverView", s.driverView)
            .putFloat("mapZoom", s.mapZoom)
            .putBoolean("traffic", s.traffic)
            .putString("musicSource", s.musicSource)
            .putInt("carX", s.carX)
            .putInt("carY", s.carY)
            .putBoolean("lowFuelAlert", s.lowFuelAlert)
            .putBoolean("showRange", s.showRange)
            .putBoolean("showMpg", s.showMpg)
            .putBoolean("showOdo", s.showOdo).putBoolean("alertsOnly", s.alertsOnly)
            .putBoolean("screenWithPower", s.screenWithPower)
            .putBoolean("musicWithPower", s.musicWithPower)
            .putBoolean("briefing", s.briefing).putBoolean("farewell", s.farewell)
            .putBoolean("recordReplay", s.recordReplay)
            .putBoolean("driveTesting", s.driveTesting)
            .putBoolean("landmarks", s.landmarks).putBoolean("tripFacts", s.tripFacts).putBoolean("calmHome", s.calmHome)
            .apply()
        // Belongs to the car, shared by every driver
        sp.edit()
            .putString("tomtomKey", s.tomtomKey)
            .putString("aiKey", s.aiKey).putString("aiProvider", s.aiProvider)
            .putString("openaiKey", s.openaiKey).putString("deepseekKey", s.deepseekKey).putString("geminiKey", s.geminiKey)
            .putString("vehicleName", s.vehicleName)
            .putFloat("tankGal", s.tankGal)
            .putFloat("mpg", s.mpg)
            .putFloat("odometerBase", s.odometerBase)
            .putFloat("odometerBaseTotal", s.odometerBaseTotal)
            .putFloat("previousFillTotal", s.previousFillTotal)
            .putFloat("previousFuelGal", s.previousFuelGal)
            .putFloat("fuelGal", s.fuelGal)
            .putFloat("fillTotal", s.fillTotal)
            .putString("projectionPackage", s.projectionPackage)
            .putBoolean("returnGuard", s.returnGuard)
            .apply()
    }
}

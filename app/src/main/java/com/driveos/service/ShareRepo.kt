package com.driveos.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.location.Geocoder
import android.util.Base64
import com.driveos.data.DriveState
import com.driveos.data.Drivers
import com.driveos.data.Fix
import com.driveos.data.Prefs
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Live share: one named link per person, through a small relay. Everything personal is encrypted
 * with a key that exists only in the link, so the relay can't read where the car is.
 */
object ShareRepo {
    private const val API = "https://driveos-live-share.acharyanil2018.workers.dev/rpc/"
    private const val PAGE = "https://anil2020-ux.github.io/teslainspireddashboard/"
    private const val DRIVE_GAP_MS = 10 * 60_000L
    private const val B64 = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP

    /** [drive] is the drive the driver said yes to. A later drive needs a new yes. */
    data class Link(val id: String, val key: String, val token: String, val name: String, val driver: String, val drive: Int, val off: Boolean = false) {
        val url get() = "$PAGE#$id.$key"
    }
    data class Status(val watching: Boolean = false, val requested: Boolean = false, val lat: Double? = null, val lon: Double? = null, val online: Boolean = true)

    val links = MutableStateFlow<List<Link>>(emptyList())
    val status = MutableStateFlow<Map<String, Status>>(emptyMap())
    val drive = MutableStateFlow(1)
    /** A viewer's spot the map should show. */
    val focus = MutableStateFlow<Pair<Double, Double>?>(null)

    private var app: Context? = null
    private val random = SecureRandom()
    private val answers = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var address = ""
    private var addressAt: Fix? = null

    private fun store() = app!!.getSharedPreferences("share", Context.MODE_PRIVATE)

    /** The driver's face for their friends: a tiny square JPEG, kept as text. */
    val photo = MutableStateFlow<String?>(null)
    private var stoppedAt = 0L

    fun loadPhoto(driver: String) { photo.value = app?.let { store().getString("photo_$driver", null) } }

    fun removePhoto(driver: String) {
        store().edit().remove("photo_$driver").apply()
        photo.value = null
    }

    suspend fun setPhoto(driver: String, uri: Uri) = withContext(Dispatchers.IO) {
        runCatching {
            val from = app!!.contentResolver
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            from.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, size) }
            var sample = 1
            while (minOf(size.outWidth, size.outHeight) / (sample * 2) >= 96) sample *= 2
            val full = from.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }!!
            // Phone photos are often stored sideways, with a note saying which way is up
            val turn = runCatching {
                from.openInputStream(uri)!!.use {
                    when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
                }
            }.getOrDefault(0f)
            val side = minOf(full.width, full.height)
            val square = Bitmap.createBitmap(full, (full.width - side) / 2, (full.height - side) / 2, side, side, Matrix().apply { postRotate(turn) }, true)
            val out = ByteArrayOutputStream()
            Bitmap.createScaledBitmap(square, 96, 96, true).compress(Bitmap.CompressFormat.JPEG, 70, out)
            val text = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            store().edit().putString("photo_$driver", text).apply()
            photo.value = text
        }.isSuccess
    }

    fun init(context: Context) {
        if (app != null) return
        app = context.applicationContext
        drive.value = store().getInt("drive", 1)
        links.value = runCatching {
            val a = JSONArray(store().getString("links", "[]"))
            (0 until a.length()).map { a.getJSONObject(it) }.map {
                Link(it.getString("id"), it.getString("key"), it.getString("token"), it.getString("name"), it.getString("driver"), it.getInt("drive"), it.optBoolean("off"))
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized private fun change(edit: (List<Link>) -> List<Link>) {
        links.value = edit(links.value)
        val a = JSONArray()
        links.value.forEach {
            a.put(JSONObject().put("id", it.id).put("key", it.key).put("token", it.token).put("name", it.name)
                .put("driver", it.driver).put("drive", it.drive).put("off", it.off))
        }
        store().edit().putString("links", a.toString()).apply()
    }

    private fun secret(bytes: Int) = Base64.encodeToString(ByteArray(bytes).also(random::nextBytes), B64)

    fun create(name: String) {
        val clean = name.trim().take(24).ifEmpty { return }
        change { it + Link(secret(16), secret(32), secret(32), clean, Drivers.active.value.id, drive.value) }
    }

    /** Kept, marked off, until the relay has really forgotten it, so cutting off works without signal too. */
    fun cutOff(link: Link) = change { all -> all.map { if (it.id == link.id) it.copy(off = true) else it } }

    fun allow(link: Link) {
        change { all -> all.map { if (it.id == link.id) it.copy(drive = drive.value) else it } }
        answers[link.id] = "allow"
        status.value = status.value + (link.id to (status.value[link.id] ?: Status()).copy(requested = false))
    }

    fun deny(link: Link) {
        change { all -> all.map { if (it.id == link.id) it.copy(drive = 0) else it } }
        answers[link.id] = "deny"
        status.value = status.value + (link.id to (status.value[link.id] ?: Status()).copy(requested = false))
    }

    private fun seal(key: String, value: JSONObject): String {
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(Base64.decode(key, B64), "AES"), GCMParameterSpec(128, iv))
        return Base64.encodeToString(iv + cipher.doFinal(value.toString().toByteArray()), B64)
    }

    private fun open(key: String, blob: String): JSONObject? = runCatching {
        val all = Base64.decode(blob, B64)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(Base64.decode(key, B64), "AES"), GCMParameterSpec(128, all, 0, 12))
        JSONObject(String(cipher.doFinal(all, 12, all.size - 12)))
    }.getOrNull()

    private fun call(name: String, body: JSONObject): String {
        val c = URL(API + name).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 8_000
            c.readTimeout = 8_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    @Suppress("DEPRECATION")
    private fun street(f: Fix): String {
        val last = addressAt
        if (last != null) {
            val moved = FloatArray(1)
            android.location.Location.distanceBetween(last.lat, last.lon, f.lat, f.lon, moved)
            if (moved[0] < 60f && address.isNotEmpty()) return address
        }
        runCatching { Geocoder(app!!).getFromLocation(f.lat, f.lon, 1)?.firstOrNull()?.getAddressLine(0) }
            .getOrNull()?.let { address = it; addressAt = f }
        return address
    }

    /** When the car was last seen rolling, so sharing can carry on with the tablet unplugged. */
    private var movedAt = 0L
    // Long enough for a red light or a queue; after that a parked, unplugged tablet says nothing
    private const val STILL_MS = 3 * 60_000L
    private const val ROLLING_MPS = 3.6f

    /** Runs with the drive service. Nothing leaves the tablet unless a link exists and the car is powered or moving. */
    suspend fun run() {
        while (true) {
            runCatching { withContext(Dispatchers.IO) { tick() } }
            delay(4_000)
        }
    }

    private fun tick() {
        val context = app ?: return
        for (link in links.value.filter { it.off }) runCatching {
            call("car_remove", JSONObject().put("p_id", link.id).put("p_token", link.token))
            change { all -> all.filter { it.id != link.id } }
        }
        val now = System.currentTimeMillis()
        DriveState.fix.value?.let { if (now - it.time < 15_000 && it.speedMps > ROLLING_MPS && it.accuracy <= 35f) movedAt = it.time }
        if (!ParkSense.charging(context) && now - movedAt > STILL_MS) return
        // Quiet for more than ten minutes means this is a new drive
        val seen = store().getLong("powered", now)
        if (now - seen > DRIVE_GAP_MS) {
            drive.value += 1
            store().edit().putInt("drive", drive.value).putLong("started", now).apply()
        }
        var started = store().getLong("started", 0L)
        if (started == 0L) { started = now; store().edit().putLong("started", now).apply() }
        store().edit().putLong("powered", now).apply()

        val driver = Drivers.active.value
        val fix = DriveState.fix.value?.takeIf { now - it.time < 60_000 }
        if (fix != null) stoppedAt = if (fix.mph > 2) 0L else if (stoppedAt == 0L) now else stoppedAt
        val face = store().getString("photo_${driver.id}", null)
        val color = "#%06X".format(Prefs.settings.value.markerColor and 0xFFFFFF)
        for (link in links.value.filter { !it.off && it.driver == driver.id }) {
            val result = runCatching {
                val hello = JSONObject().put("to", link.name).put("from", driver.name)
                if (face != null) hello.put("pic", face)
                val body = JSONObject().put("p_id", link.id).put("p_token", link.token).put("p_hello", seal(link.key, hello))
                if (link.drive == drive.value && fix != null) body.put("p_car", seal(link.key, JSONObject()
                    .put("lat", fix.lat).put("lon", fix.lon).put("hd", if (fix.hasBearing) fix.bearing.toDouble() else 0.0)
                    .put("mph", fix.mph.roundToInt()).put("color", color).put("at", street(fix)).put("tz", java.util.TimeZone.getDefault().id)
                    .put("on", started).put("stop", stoppedAt)))
                val answer = answers[link.id]
                if (answer != null) body.put("p_answer", answer)
                val reply = JSONObject(call("car_put", body))
                if (answer != null) answers.remove(link.id, answer)
                val there = if (reply.isNull("viewer")) null else open(link.key, reply.getString("viewer"))
                Status(reply.optBoolean("watching"), reply.optBoolean("requested") && link.drive != drive.value,
                    there?.optDouble("lat"), there?.optDouble("lon"))
            }.getOrElse { (status.value[link.id] ?: Status()).copy(online = false) }
            status.value = status.value + (link.id to result)
        }
    }
}

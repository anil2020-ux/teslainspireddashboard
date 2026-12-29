package com.driveos.service

import android.location.Location
import com.driveos.data.DriveState
import com.driveos.data.Fix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Which state the car is in, asked again every few kilometers, so road signs match it. */
object StateWatch {
    private var lat = 0.0
    private var lon = 0.0
    private var askedAt = 0L

    private val codes = ("Alabama AL,Alaska AK,Arizona AZ,Arkansas AR,California CA,Colorado CO,Connecticut CT,Delaware DE," +
        "District of Columbia DC,Florida FL,Georgia GA,Hawaii HI,Idaho ID,Illinois IL,Indiana IN,Iowa IA,Kansas KS,Kentucky KY," +
        "Louisiana LA,Maine ME,Maryland MD,Massachusetts MA,Michigan MI,Minnesota MN,Mississippi MS,Missouri MO,Montana MT," +
        "Nebraska NE,Nevada NV,New Hampshire NH,New Jersey NJ,New Mexico NM,New York NY,North Carolina NC,North Dakota ND," +
        "Ohio OH,Oklahoma OK,Oregon OR,Pennsylvania PA,Rhode Island RI,South Carolina SC,South Dakota SD,Tennessee TN,Texas TX," +
        "Utah UT,Vermont VT,Virginia VA,Washington WA,West Virginia WV,Wisconsin WI,Wyoming WY")
        .split(",").associate { it.dropLast(3) to it.takeLast(2) }

    fun onFix(fix: Fix, scope: CoroutineScope) {
        val now = System.currentTimeMillis()
        if (now - askedAt < 60_000) return
        val moved = FloatArray(1).also { Location.distanceBetween(lat, lon, fix.lat, fix.lon, it) }[0]
        if (moved < 5_000) return
        askedAt = now
        scope.launch(Dispatchers.IO) {
            runCatching {
                val c = URL("https://photon.komoot.io/reverse?lang=en&lat=${fix.lat}&lon=${fix.lon}").openConnection() as HttpURLConnection
                c.connectTimeout = 8_000; c.readTimeout = 10_000
                c.setRequestProperty("User-Agent", "DriveOS")
                try {
                    val p = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                        .getJSONArray("features").getJSONObject(0).getJSONObject("properties")
                    codes[p.optString("state")]?.let { DriveState.stateCode.value = it }
                    lat = fix.lat; lon = fix.lon
                } finally { c.disconnect() }
            }
        }
    }
}

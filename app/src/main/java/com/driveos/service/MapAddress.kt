package com.driveos.service

import com.driveos.data.Prefs
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

internal data class MapPin(val name: String, val lat: Double, val lon: Double) {
    val coordinates get() = "%.5f, %.5f".format(Locale.US,lat,lon)
    fun distance(y: Double, x: Double) = hypot((lat-y)*110540, (lon-x)*111320*cos(Math.toRadians(lat)))
}

internal object MapAddress {
    val selected = MutableStateFlow<MapPin?>(null)
    private fun normalized(s: String) = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
    private fun encode(s: String) = URLEncoder.encode(s,"UTF-8").replace("+","%20")
    private fun join(vararg parts: String) = parts.filter { it.isNotBlank() }.distinct().joinToString(", ")

    internal data class Result(val name: String, val address: String, val meters: Double, val numbered: Boolean)
    internal fun choose(pin: MapPin, candidates: List<Result>): String? {
        val close = candidates.filter { it.address.isNotBlank() && it.meters <= 100 }
        val key = normalized(pin.name)
        val match = close.filter { key.isNotEmpty() && normalized(it.name) == key && it.numbered }.minByOrNull { it.meters }
        if (match != null) return match.address
        val nearby = close.filter { it.meters <= 50 }.minByOrNull { it.meters } ?: return null
        return "Near · ${nearby.address}"
    }

    internal fun photon(pin: MapPin, raw: String): List<Result> {
        val features = JSONObject(raw).getJSONArray("features")
        return (0 until features.length()).mapNotNull { i ->
            val feature = features.getJSONObject(i)
            val p = feature.getJSONObject("properties")
            val pos = feature.getJSONObject("geometry").getJSONArray("coordinates")
            val number = p.optString("housenumber")
            val street = p.optString("street").ifBlank {
                if (p.optString("type") == "street") p.optString("name") else ""
            }
            if (street.isBlank()) return@mapNotNull null
            val address = join("$number $street".trim(), p.optString("city").ifBlank { p.optString("district") },
                (p.optString("state")+" "+p.optString("postcode")).trim(),p.optString("country"))
            Result(p.optString("name"),address,pin.distance(pos.getDouble(1),pos.getDouble(0)),number.isNotBlank())
        }
    }

    internal fun tomtom(pin: MapPin, raw: String): List<Result> {
        val json = JSONObject(raw)
        val list = json.optJSONArray("results") ?: json.getJSONArray("addresses")
        return (0 until list.length()).mapNotNull { i ->
            val row = list.getJSONObject(i)
            val addr = row.optJSONObject("address") ?: return@mapNotNull null
            val pos = row.optJSONObject("position")
            val pair = row.optString("position").split(',')
            val lat = pos?.optDouble("lat") ?: pair.firstOrNull()?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = pos?.optDouble("lon") ?: pair.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
            val number = addr.optString("streetNumber")
            val street = addr.optString("streetName")
            val address = addr.optString("freeformAddress").ifBlank {
                join("$number $street".trim(),addr.optString("municipality"),addr.optString("countrySubdivision"),addr.optString("postalCode"))
            }
            Result(row.optJSONObject("poi")?.optString("name").orEmpty(),address,pin.distance(lat,lon),
                number.isNotBlank() && street.isNotBlank())
        }
    }

    fun lookup(pin: MapPin): String {
        val hits = mutableListOf<Result>()
        if (OfflineAreas.online()) {
            val key = Prefs.settings.value.tomtomKey.trim()
            val center = "lat=${pin.lat}&lon=${pin.lon}"
            val words = encode(pin.name)
            if (key.isNotEmpty()) {
                val path = if (pin.name.isBlank()) "reverseGeocode/${pin.lat},${pin.lon}.json?radius=50"
                    else "poiSearch/$words.json?$center&radius=100&limit=6"
                runCatching { tomtom(pin,NavRepo.get("https://api.tomtom.com/search/2/$path&key=${encode(key)}",4500)) }
                    .getOrNull()?.let { hits.addAll(it) }
                choose(pin,hits)?.takeUnless { it.startsWith("Near ·") }?.let { return it }
            }
            if (pin.name.isNotBlank()) {
                runCatching { photon(pin,NavRepo.get("https://photon.komoot.io/api/?$center&q=$words&limit=8",4500)) }
                    .getOrNull()?.let { hits.addAll(it) }
                choose(pin,hits)?.takeUnless { it.startsWith("Near ·") }?.let { return it }
            }
            runCatching { photon(pin,NavRepo.get("https://photon.komoot.io/reverse?$center&limit=6",4500)) }
                .getOrNull()?.let { hits.addAll(it) }
        }
        hits.addAll(OfflineAreas.addresses(pin))
        return choose(pin,hits) ?: "Address unavailable · ${pin.coordinates}"
    }
}

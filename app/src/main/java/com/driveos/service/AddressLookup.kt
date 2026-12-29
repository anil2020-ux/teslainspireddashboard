package com.driveos.service

import android.content.Context
import android.location.Geocoder

/**
 * Street addresses with a house number, from the tablet's own address service (Google's on
 * most Android devices). The free map search often doesn't have the number. No key needed.
 */
internal object AddressLookup {
    private var app: Context? = null

    fun init(context: Context) {
        app = context.applicationContext
    }

    private val street = Regex("^\\s*\\d+[A-Za-z]?\\s+\\S+.*")

    @Suppress("DEPRECATION")
    fun find(query: String): List<Place> {
        val context = app ?: return emptyList()
        if (!street.matches(query) || !Geocoder.isPresent()) return emptyList()
        return try {
            Geocoder(context).getFromLocationName(query.trim(), 3).orEmpty()
                // A town or a whole zip code is not the address that was typed
                .filter { it.hasLatitude() && it.hasLongitude() && it.thoroughfare != null }
                .map { a ->
                    val name = listOfNotNull(a.subThoroughfare, a.thoroughfare).joinToString(" ")
                    val detail = listOfNotNull(a.locality, a.adminArea, a.postalCode).joinToString(", ")
                    Place(name, detail, a.latitude, a.longitude)
                }.distinctBy { it.name + it.detail }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

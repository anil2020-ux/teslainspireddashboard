package com.driveos.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import org.json.JSONArray
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Logos for well-known places. Each chain's own site icon is fetched once on the tablet
 * and cached; nothing is bundled with the app. Places not listed keep their dot.
 */
internal object BrandLogos {
    private class Brand(val domain: String, vararg val names: String)

    private val brands = listOf(
        Brand("pnc.com", "PNC Bank", "PNC"), Brand("bankofamerica.com", "Bank of America"),
        Brand("chase.com", "Chase", "Chase Bank"), Brand("wellsfargo.com", "Wells Fargo", "Wells Fargo Bank"),
        Brand("citi.com", "Citibank"), Brand("frostbank.com", "Frost Bank", "Frost"),
        Brand("capitalone.com", "Capital One", "Capital One Bank", "Capital One Café"),
        Brand("ibc.com", "IBC Bank"), Brand("plainscapital.com", "Plains Capital Bank", "PlainsCapital Bank"),
        Brand("regions.com", "Regions Bank", "Regions"),
        Brand("heb.com", "H-E-B", "H-E-B plus!", "H-E-B Plus"), Brand("walmart.com", "Walmart", "Walmart Supercenter", "Walmart Neighborhood Market"),
        Brand("target.com", "Target"), Brand("kroger.com", "Kroger"), Brand("costco.com", "Costco", "Costco Wholesale"),
        Brand("wholefoodsmarket.com", "Whole Foods Market", "Whole Foods"), Brand("traderjoes.com", "Trader Joe's"),
        Brand("aldi.us", "ALDI", "Aldi"), Brand("samsclub.com", "Sam's Club"),
        Brand("shell.us", "Shell"), Brand("exxon.com", "Exxon"), Brand("chevron.com", "Chevron"),
        Brand("valero.com", "Valero"), Brand("texaco.com", "Texaco"), Brand("circlek.com", "Circle K"),
        Brand("7-eleven.com", "7-Eleven"), Brand("buc-ees.com", "Buc-ee's"), Brand("murphyusa.com", "Murphy USA"),
        Brand("chargepoint.com", "ChargePoint"), Brand("tesla.com", "Tesla Supercharger"),
        Brand("mcdonalds.com", "McDonald's"), Brand("chick-fil-a.com", "Chick-fil-A"),
        Brand("whataburger.com", "Whataburger"), Brand("starbucks.com", "Starbucks", "Starbucks Coffee"),
        Brand("tacobell.com", "Taco Bell"), Brand("burgerking.com", "Burger King"), Brand("wendys.com", "Wendy's"),
        Brand("subway.com", "Subway"), Brand("sonicdrivein.com", "Sonic", "Sonic Drive-In"),
        Brand("chipotle.com", "Chipotle", "Chipotle Mexican Grill"), Brand("raisingcanes.com", "Raising Cane's", "Raising Cane's Chicken Fingers"),
        Brand("dominos.com", "Domino's", "Domino's Pizza"), Brand("pizzahut.com", "Pizza Hut"),
        Brand("popeyes.com", "Popeyes"), Brand("kfc.com", "KFC"), Brand("dunkindonuts.com", "Dunkin'", "Dunkin' Donuts"),
        Brand("arbys.com", "Arby's"), Brand("wienerschnitzel.com", "Wienerschnitzel"), Brand("sweetgreen.com", "Sweetgreen", "sweetgreen"),
        Brand("in-n-out.com", "In-N-Out Burger"), Brand("jackinthebox.com", "Jack in the Box"),
        Brand("dairyqueen.com", "Dairy Queen"), Brand("pandaexpress.com", "Panda Express"),
        Brand("panerabread.com", "Panera Bread"), Brand("cvs.com", "CVS", "CVS Pharmacy"),
        Brand("walgreens.com", "Walgreens"), Brand("homedepot.com", "The Home Depot", "Home Depot"),
        Brand("lowes.com", "Lowe's"),
    )

    /** Downloads (once) and frames every logo. Blocking; call off the main thread. */
    fun load(context: Context, density: Float): Map<String, Bitmap> {
        val dir = File(context.cacheDir, "brands").apply { mkdirs() }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        return try {
            brands.map { b -> b.domain to pool.submit<Bitmap?> { icon(dir, b.domain)?.let { frame(it, density) } } }
                .mapNotNull { (domain, f) -> runCatching { f.get() }.getOrNull()?.let { domain to it } }.toMap()
        } finally {
            pool.shutdownNow()
        }
    }

    private fun icon(dir: File, domain: String): Bitmap? {
        val file = File(dir, "$domain.png")
        if (!file.exists()) runCatching {
            val c = URL("https://www.google.com/s2/favicons?domain=$domain&sz=128").openConnection() as HttpURLConnection
            c.connectTimeout = 5000
            c.readTimeout = 5000
            try {
                if (c.responseCode == 200) {
                    val bytes = c.inputStream.use { it.readBytes() }
                    file.writeBytes(bytes)
                }
            } finally {
                c.disconnect()
            }
        }
        // A tiny icon would only be a blur on the map, so the dot stays instead
        return BitmapFactory.decodeFile(file.path)?.takeIf { it.width >= 32 }
    }

    private fun frame(logo: Bitmap, density: Float): Bitmap {
        val size = (26 * density).toInt().coerceAtLeast(26)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), size * 0.26f, size * 0.26f, paint)
        val pad = (size * 0.11f).toInt()
        canvas.drawBitmap(logo, null, Rect(pad, pad, size - pad, size - pad), paint)
        return out
    }

    /** Adds the logos that loaded as their own layer, sitting just above each place's dot. */
    fun show(style: Style, logos: Map<String, Bitmap>) {
        val found = brands.filter { it.domain in logos }
        if (found.isEmpty() || style.getLayer("brand-logos") != null) return
        logos.forEach { (domain, bitmap) -> style.addImage("brand-$domain", bitmap) }
        val icon = JSONArray().put("match").put(JSONArray("""["get","name"]"""))
        val names = JSONArray()
        found.forEach { b ->
            icon.put(JSONArray(b.names.toList())).put("brand-${b.domain}")
            b.names.forEach { names.put(it) }
        }
        icon.put("")
        val known = JSONArray().put("match").put(JSONArray("""["get","name"]""")).put(names).put(true).put(false)
        style.addLayer(SymbolLayer("brand-logos", "omt").apply {
            sourceLayer = "poi"
            minZoom = 15f
            setFilter(Expression.raw(known.toString()))
        }.withProperties(
            PropertyFactory.iconImage(Expression.raw(icon.toString())),
            PropertyFactory.iconAnchor("bottom"),
            PropertyFactory.iconPadding(2f),
            // The name under the dot must still show
            PropertyFactory.iconIgnorePlacement(true),
        ))
    }
}

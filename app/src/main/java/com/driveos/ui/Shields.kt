package com.driveos.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp

/** Road number signs drawn the way they look beside a Texas road. */
internal enum class ShieldKind { INTERSTATE, US, STATE, LOOP, SPUR, FARM, RANCH, COUNTY }

/** [state] is the two letters, for the signs that differ by state. */
internal class RoadNumber(val kind: ShieldKind, val number: String, val heading: String, val state: String = "TX")

// Capitals only, so ordinary words like "in" or "or" aren't taken for Indiana or Oregon
private val pattern = Regex(
    "\\b(I|IH|US|SR|SH|FM|RM|LOOP|Loop|SL|SPUR|Spur|CR|M|K|" + STATE_SIGNS.keys.joinToString("|") + ")[- ]?(\\d+[A-Z]?)(?:\\s+(N|S|E|W)\\b)?",
)

/** "US-290 E", "I 35", "CA 99" and the like. [here] is the state being driven in, for "SR 1". Null when it isn't one of these. */
internal fun roadNumber(text: String, here: String = "TX"): RoadNumber? {
    val m = pattern.find(text) ?: return null
    val prefix = m.groupValues[1].uppercase()
    var state = here
    val kind = when (prefix) {
        "I", "IH" -> ShieldKind.INTERSTATE
        "US" -> ShieldKind.US
        "FM" -> ShieldKind.FARM
        "RM" -> ShieldKind.RANCH
        "LOOP", "SL" -> ShieldKind.LOOP
        "SPUR" -> ShieldKind.SPUR
        "CR" -> ShieldKind.COUNTY
        "SR", "SH" -> ShieldKind.STATE
        "M" -> ShieldKind.STATE.also { state = "MI" }
        "K" -> ShieldKind.STATE.also { state = "KS" }
        else -> ShieldKind.STATE.also { state = prefix }
    }
    val heading = mapOf("N" to "NORTH", "S" to "SOUTH", "E" to "EAST", "W" to "WEST")[m.groupValues[3].uppercase()].orEmpty()
    return RoadNumber(kind, m.groupValues[2], heading, state)
}

/** A state's own sign. Texas is drawn in [shieldBitmap], with its name across the bottom. */
internal fun stateBitmap(context: Context, state: String, number: String, px: Int): Bitmap? {
    val sign = STATE_SIGNS[state] ?: return null
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val s = px / 100f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    var area = RectF(0f, 0f, px.toFloat(), px.toFloat())
    if (sign.shape == SignShape.IMAGE) {
        val name = if (number.length > 2) "${state}3" else state
        val art = runCatching { context.assets.open("shields/$name.png").use { BitmapFactory.decodeStream(it) } }.getOrNull() ?: return null
        val fit = minOf(px.toFloat() / art.width, px.toFloat() / art.height)
        val w = art.width * fit; val h = art.height * fit
        area = RectF((px - w) / 2, (px - h) / 2, (px + w) / 2, (px + h) / 2)
        c.drawBitmap(art, null, area, Paint(Paint.FILTER_BITMAP_FLAG))
    } else {
        fun poly(vararg p: Float) = Path().apply {
            moveTo(p[0] * s, p[1] * s)
            for (i in 2 until p.size step 2) lineTo(p[i] * s, p[i + 1] * s)
            close()
        }
        val outline = when (sign.shape) {
            SignShape.DIAMOND -> poly(50f, 3f, 97f, 50f, 50f, 97f, 3f, 50f)
            SignShape.TRAPEZOID -> poly(3f, 16f, 97f, 16f, 82f, 86f, 18f, 86f)
            SignShape.ESCUTCHEON -> poly(8f, 8f, 92f, 8f, 92f, 52f, 74f, 80f, 50f, 95f, 26f, 80f, 8f, 52f)
            SignShape.TRIANGLE -> poly(50f, 5f, 97f, 90f, 3f, 90f)
            SignShape.OVAL -> Path().apply { addOval(RectF(3 * s, 14 * s, 97 * s, 86 * s), Path.Direction.CW) }
            SignShape.PILL -> Path().apply { addRoundRect(RectF(3 * s, 17 * s, 97 * s, 83 * s), 33 * s, 33 * s, Path.Direction.CW) }
            else -> Path().apply { addRoundRect(RectF(5 * s, 9 * s, 95 * s, 91 * s), 12 * s, 12 * s, Path.Direction.CW) }
        }
        paint.style = Paint.Style.FILL; paint.color = sign.fill.toInt(); c.drawPath(outline, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 5 * s; paint.color = sign.ink.toInt(); c.drawPath(outline, paint)
        paint.style = Paint.Style.FILL
    }
    if (number.isNotEmpty()) {
        val left = area.left + sign.left * area.width(); val right = area.right - sign.right * area.width()
        val top = area.top + sign.top * area.height(); val bottom = area.bottom - sign.bottom * area.height()
        paint.color = sign.ink.toInt()
        paint.textSize = minOf((bottom - top) * 0.82f, 46 * s)
        val wide = paint.measureText(number)
        val room = (right - left) * 0.92f
        if (wide > room) paint.textSize *= room / wide
        c.drawText(number, (left + right) / 2, (top + bottom) / 2 - (paint.ascent() + paint.descent()) / 2, paint)
    }
    return bmp
}

/** An empty [number] draws the blank sign, for the map to write on. */
internal fun shieldBitmap(kind: ShieldKind, number: String, px: Int, state: String = "TX"): Bitmap {
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val s = px / 100f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    fun color(v: Long) { paint.color = v.toInt() }
    fun write(t: String, y: Float, size: Float, ink: Long, room: Float = 76f) {
        color(ink); paint.textSize = size * s
        val wide = paint.measureText(t)
        if (wide > room * s) paint.textSize *= room * s / wide
        c.drawText(t, 50 * s, y * s, paint)
    }
    fun box(inset: Float, round: Float, v: Long) {
        color(v); c.drawRoundRect(inset * s, inset * s, (100 - inset) * s, (100 - inset) * s, round * s, round * s, paint)
    }
    // The pointed badge both federal signs use; [g] shrinks it for the border inside
    fun badge(g: Float) = Path().apply {
        fun x(v: Float) = (50 + (v - 50) * g) * s
        fun y(v: Float) = (50 + (v - 50) * g) * s
        moveTo(x(20f), y(6f))
        quadTo(x(35f), y(13f), x(50f), y(6f))
        quadTo(x(65f), y(13f), x(80f), y(6f))
        quadTo(x(85f), y(18f), x(96f), y(24f))
        cubicTo(x(88f), y(40f), x(108f), y(76f), x(50f), y(96f))
        cubicTo(x(-8f), y(76f), x(12f), y(40f), x(4f), y(24f))
        quadTo(x(15f), y(18f), x(20f), y(6f))
        close()
    }
    when (kind) {
        ShieldKind.INTERSTATE -> {
            color(0xFFFFFFFF); c.drawPath(badge(1f), paint)
            c.save(); c.clipPath(badge(0.9f))
            color(0xFF003F87); c.drawRect(0f, 0f, px.toFloat(), px.toFloat(), paint)
            color(0xFFBF2033); c.drawRect(0f, 0f, px.toFloat(), 29 * s, paint)
            color(0xFFFFFFFF); c.drawRect(0f, 29 * s, px.toFloat(), 32 * s, paint)
            c.restore()
            write("INTERSTATE", 24f, 12f, 0xFFFFFFFF, 64f)
            write(number, 72f, 44f, 0xFFFFFFFF, 66f)
        }
        ShieldKind.US -> {
            box(0f, 8f, 0xFF000000)
            color(0xFFFFFFFF); c.drawPath(badge(0.92f), paint)
            write(number, 68f, 46f, 0xFF000000, 68f)
        }
        ShieldKind.FARM, ShieldKind.RANCH -> {
            box(0f, 8f, 0xFF000000); box(7f, 4f, 0xFFFFFFFF)
            write(if (kind == ShieldKind.FARM) "FARM" else "RANCH", 26f, 17f, 0xFF000000)
            write(number, 65f, 42f, 0xFF000000)
            write("ROAD", 85f, 17f, 0xFF000000)
        }
        ShieldKind.COUNTY -> {
            val p = Path().apply {
                moveTo(50 * s, 3 * s); lineTo(97 * s, 38 * s); lineTo(80 * s, 96 * s); lineTo(20 * s, 96 * s); lineTo(3 * s, 38 * s); close()
            }
            color(0xFF003F87); c.drawPath(p, paint)
            write("COUNTY", 42f, 14f, 0xFFFFCD00, 60f)
            write(number, 76f, 34f, 0xFFFFCD00, 56f)
        }
        else -> {
            box(0f, 8f, 0xFF000000); box(5f, 5f, 0xFFFFFFFF)
            val top = when (kind) { ShieldKind.LOOP -> "LOOP"; ShieldKind.SPUR -> "SPUR"; else -> "" }
            if (top.isNotEmpty()) write(top, 28f, 18f, 0xFF000000)
            write(number, if (top.isEmpty()) 57f else 65f, 46f, 0xFF000000)
            if (state == "TX") write("TEXAS", 85f, 17f, 0xFF000000)
        }
    }
    return bmp
}

@Composable
internal fun RoadShield(road: RoadNumber, size: Dp) {
    val context = LocalContext.current
    val image = remember(road.kind, road.number, road.state) {
        val own = if (road.kind == ShieldKind.STATE && road.state != "TX") stateBitmap(context, road.state, road.number, 192) else null
        (own ?: shieldBitmap(road.kind, road.number, 192, road.state)).asImageBitmap()
    }
    Image(image, "Road ${road.number}", Modifier.size(size))
}

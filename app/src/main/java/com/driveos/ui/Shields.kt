package com.driveos.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp

/** Road number signs drawn the way they look beside a Texas road. */
internal enum class ShieldKind { INTERSTATE, US, STATE, LOOP, SPUR, FARM, RANCH }

internal class RoadNumber(val kind: ShieldKind, val number: String, val heading: String)

private val pattern = Regex("\\b(I|IH|US|TX|SH|FM|RM|LOOP|SL|SPUR)[- ]?(\\d+[A-Z]?)(?:\\s+(N|S|E|W)\\b)?", RegexOption.IGNORE_CASE)

/** "US-290 E", "I 35", "FM 973" and the like. Null when it isn't one of these. */
internal fun roadNumber(text: String): RoadNumber? {
    val m = pattern.find(text) ?: return null
    val kind = when (m.groupValues[1].uppercase()) {
        "I", "IH" -> ShieldKind.INTERSTATE
        "US" -> ShieldKind.US
        "FM" -> ShieldKind.FARM
        "RM" -> ShieldKind.RANCH
        "LOOP", "SL" -> ShieldKind.LOOP
        "SPUR" -> ShieldKind.SPUR
        else -> ShieldKind.STATE
    }
    val heading = mapOf("N" to "NORTH", "S" to "SOUTH", "E" to "EAST", "W" to "WEST")[m.groupValues[3].uppercase()].orEmpty()
    return RoadNumber(kind, m.groupValues[2], heading)
}

/** An empty [number] draws the blank sign, for the map to write on. */
internal fun shieldBitmap(kind: ShieldKind, number: String, px: Int): Bitmap {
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
        else -> {
            box(0f, 8f, 0xFF000000); box(5f, 5f, 0xFFFFFFFF)
            val top = when (kind) { ShieldKind.LOOP -> "LOOP"; ShieldKind.SPUR -> "SPUR"; else -> "" }
            if (top.isNotEmpty()) write(top, 28f, 18f, 0xFF000000)
            write(number, if (top.isEmpty()) 57f else 65f, 46f, 0xFF000000)
            write("TEXAS", 85f, 17f, 0xFF000000)
        }
    }
    return bmp
}

@Composable
internal fun RoadShield(road: RoadNumber, size: Dp) {
    val image = remember(road.kind, road.number) { shieldBitmap(road.kind, road.number, 192).asImageBitmap() }
    Image(image, "Road ${road.number}", Modifier.size(size))
}

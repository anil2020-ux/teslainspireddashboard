package com.driveos.ui

import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.driveos.R
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object C {
    val dock = Color(0xFF000000)
    val panel = Color(0xFF121212)
    val line = Color(0xFF262626)
    val tile = Color(0x12FFFFFF)     // see-through, so panels read as one sheet of glass
    val button = Color(0x1CFFFFFF)
    val text = Color(0xFFF2F4F6)
    val dim = Color(0xFFB4BCC6)
    val onAccent = Color(0xFF04122B)
    val green = Color(0xFF5EE09A)
    val amber = Color(0xFFF7C46C)
    val red = Color(0xFFFF6B61)
}

val LocalAccent = staticCompositionLocalOf { Color(0xFF3E8BFF) }

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

/** Inter with fixed-width digits, so speed and clock don't jiggle. */
val BaseText = TextStyle(fontFamily = Inter, fontFeatureSettings = "tnum")

private val glassFill = Brush.verticalGradient(listOf(Color(0xF0141414), Color(0xF0080808)))
private val glassEdge = Brush.verticalGradient(listOf(Color(0x26FFFFFF), Color(0x08FFFFFF)))

fun Modifier.glass(shape: Shape): Modifier = this.clip(shape).background(glassFill).border(1.dp, glassEdge, shape)

/** A tap that gently presses in, used by every button in the app. */
@Composable
fun Modifier.tap(label: String? = null, role: Role = Role.Button, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, spring(dampingRatio = 0.6f, stiffness = 700f), label = "press")
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (pressed) 0.8f else 1f }
        .clickable(interactionSource = source, indication = null, role = role, onClick = onClick)
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
}

/** Line icons drawn on a 24x24 grid. */
object Ic {
    val expand by lazy { line("expand", "M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5") }
    val shrink by lazy { line("shrink", "M9 4v5H4M20 9h-5V4M15 20v-5h5M4 15h5v5") }
    private fun line(name: String, d: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = addPathNodes(d),
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()

    private fun solid(name: String, d: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(pathData = addPathNodes(d), fill = SolidColor(Color.White)).build()

    val car = line("car", "M4 17v-4l2-6h12l2 6v4zM4 13h16M6 17v2M18 17v2")
    val map = line("map", "M9 4L3 6v14l6-2l6 2l6-2V4l-6 2zM9 4v14M15 6v14")
    val phone = line("phone", "M5 4h4l2 5l-2.5 1.5a11 11 0 0 0 5 5L15 13l5 2v4a2 2 0 0 1-2 2A16 16 0 0 1 3 6a2 2 0 0 1 2-2")
    val music = line("music", "M9 18V5l12-2v13M9 18a3 3 0 1 1-6 0a3 3 0 0 1 6 0zM21 16a3 3 0 1 1-6 0a3 3 0 0 1 6 0z")
    val bluetooth = line("bluetooth", "M7 8l10 8l-5 4V4l5 4l-10 8")
    val apps = line("apps", "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z")
    val settings = line("settings", "M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1M15 4v4M9 10v4M17 16v4")
    val projection = line("projection", "M3 5h12v10H3zM6 19h6M18 8h3v11h-3z")
    val trips = line("trips", "M4 20V10M10 20V4M16 20v-7M21 20H3")
    val target = line("target", "M8 12a4 4 0 1 0 8 0a4 4 0 1 0-8 0M12 2v3M12 19v3M2 12h3M19 12h3")
    val search = line("search", "M4 11a7 7 0 1 0 14 0a7 7 0 1 0-14 0M20 20l-4-4")
    val close = line("close", "M6 6l12 12M18 6L6 18")
    val plus = line("plus", "M12 5v14M5 12h14")
    val minus = line("minus", "M5 12h14")
    val sound = line("sound", "M4 9v6h4l5 4V5L8 9zM17 9a4 4 0 0 1 0 6")
    val muted = line("muted", "M4 9v6h4l5 4V5L8 9zM17 10l4 4M21 10l-4 4")
    val odo = line("odo", "M4 18a9 9 0 1 1 16 0M12 14l4-4M12 14h.01")
    val fuel = line("fuel", "M4 21V5a2 2 0 0 1 2-2h6a2 2 0 0 1 2 2v16M3 21h12M4 11h10M14 8h3l2 2v7a1.5 1.5 0 0 0 3 0V9l-3-3")
    val mic = line("mic", "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3M5 11a7 7 0 0 0 14 0M12 18v3")
    val person = line("person", "M8 8a4 4 0 1 0 8 0a4 4 0 1 0-8 0M4 21a8 8 0 0 1 16 0")
    val key = line("key", "M3 15a5 5 0 1 0 10 0a5 5 0 1 0-10 0M11.5 11.5L20 3M16 7l3 3")
    val info = line("info", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M12 11v5M12 8h0.01")
    val share = line("share", "M6 12a3 3 0 1 0 0.1 0zM18 6a3 3 0 1 0 0.1 0zM18 18a3 3 0 1 0 0.1 0zM8.6 10.6l6.8-3.4M8.6 13.4l6.8 3.4")
    val check = line("check", "M5 12l5 5l9-10")
    val pin = line("pin", "M9 10a3 3 0 1 0 6 0a3 3 0 1 0-6 0M12 21s7-6 7-11a7 7 0 0 0-14 0c0 5 7 11 7 11z")
    val wifi = line("wifi", "M2 9a15 15 0 0 1 20 0M5 13a10 10 0 0 1 14 0M8.5 16.5a5 5 0 0 1 7 0M12 20h0.01")
    val back = line("back", "M20 5H9l-6 7l6 7h11zM12 9l6 6M18 9l-6 6")
    val sun = line("sun", "M8 12a4 4 0 1 0 8 0a4 4 0 1 0-8 0M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4")
    val cloud = line("cloud", "M7 18h10a4 4 0 0 0 0-8a6 6 0 0 0-11 2a3 3 0 0 0 1 6")
    val rain = line("rain", "M7 15h10a4 4 0 0 0 0-8a6 6 0 0 0-11 2a3 3 0 0 0 1 6M8 18v3M12 18v3M16 18v3")
    val hangup = line("hangup", "M3 14c5-5 13-5 18 0l-2 3l-4-1.5v-3a10 10 0 0 0-6 0v3L5 17z")
    val turnRight = line("turnRight", "M6 21V12a4 4 0 0 1 4-4h9M15 4l4 4l-4 4")
    val turnLeft = line("turnLeft", "M18 21V12a4 4 0 0 0-4-4H5M9 4L5 8l4 4")
    val slightRight = line("slightRight", "M8 21v-7l9-9M10 5h7v7")
    val slightLeft = line("slightLeft", "M16 21v-7L7 5M14 5H7v7")
    val straight = line("straight", "M12 21V4M6 10l6-6l6 6")
    val uturn = line("uturn", "M18 21V9a5 5 0 0 0-10 0v7M4 12l4 4l4-4")
    val roundabout = line("roundabout", "M7 12a5 5 0 1 0 10 0a5 5 0 1 0-10 0M12 21v-4M17 12h4M19 9l3 3l-3 3")
    val play = solid("play", "M7 4v16l13-8z")
    val pause = solid("pause", "M6 5h4v14H6zM14 5h4v14h-4z")
    val next = solid("next", "M5 4l10 8l-10 8zM17 5h3v14h-3z")
    val prev = solid("prev", "M19 4L9 12l10 8zM4 5h3v14H4z")
}

fun weatherIcon(code: Int): ImageVector = when (code) {
    0, 1 -> Ic.sun
    2, 3, 45, 48 -> Ic.cloud
    else -> Ic.rain
}

@Composable
fun T(
    text: String,
    size: Int = 15,
    color: Color = C.text,
    weight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier,
    align: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = size.sp,
        lineHeight = (size * 1.3f).sp,
        fontWeight = weight,
        textAlign = align,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        style = BaseText,
    )
}

@Composable
fun Glyph(icon: ImageVector, size: Dp = 24.dp, tint: Color = C.text) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(size), tint = tint)
}

fun Modifier.card(): Modifier = this.glass(RoundedCornerShape(28.dp))

/** Swallows taps so they don't fall through a panel onto the map. */
@Composable
fun Modifier.blockTouches(): Modifier = this.clickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = null,
    onClick = {},
)

@Composable
fun IconBtn(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    iconSize: Dp = 24.dp,
    background: Color = Color.Transparent,
    tint: Color = C.text,
    corner: Dp = 28.dp,
    glass: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .size(size)
            .tap(label, onClick = onClick)
            .then(if (glass) Modifier.glass(RoundedCornerShape(corner)) else Modifier.clip(RoundedCornerShape(corner)).background(background)),
        contentAlignment = Alignment.Center,
    ) { Glyph(icon, iconSize, tint) }
}

@Composable
fun Btn(
    text: String,
    modifier: Modifier = Modifier,
    background: Color = C.button,
    color: Color = C.text,
    height: Dp = 48.dp,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .heightIn(min = height)
            .tap(onClick = onClick)
            .clip(RoundedCornerShape(16.dp))
            .background(background)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { T(text, 15, color, FontWeight.Medium, align = TextAlign.Center) }
}

@Composable
fun Toggle(on: Boolean, label: String, onChange: (Boolean) -> Unit) {
    val track by animateColorAsState(if (on) LocalAccent.current else Color(0x38FFFFFF), label = "track")
    val knob by animateDpAsState(if (on) 24.dp else 0.dp, spring(dampingRatio = 0.75f, stiffness = 500f), label = "knob")
    Box(
        Modifier
            .size(width = 60.dp, height = 36.dp)
            .clip(CircleShape)
            .background(track)
            .clickable(role = Role.Switch) { onChange(!on) }
            .semantics { contentDescription = "$label, ${if (on) "on" else "off"}" }
            .padding(4.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Box(Modifier.offset(x = knob).size(28.dp).clip(CircleShape).background(Color.White)) }
}

/** One choice out of a few, as a single segmented control. */
@Composable
fun <V> Pills(options: List<Pair<String, V>>, selected: V, onPick: (V) -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0x14FFFFFF)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { (label, v) ->
            val on = v == selected
            val bg by animateColorAsState(if (on) LocalAccent.current else Color.Transparent, label = "segment")
            Box(
                Modifier.heightIn(min = 42.dp).tap { onPick(v) }.clip(RoundedCornerShape(11.dp)).background(bg).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { T(label, 14, if (on) C.onAccent else C.dim, if (on) FontWeight.SemiBold else FontWeight.Medium) }
        }
    }
}

private val LocalInSection = compositionLocalOf { false }

/** A titled card that holds related settings. */
@Composable
fun Section(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        if (title != null) T(title.uppercase(), 12, C.dim, FontWeight.SemiBold, Modifier.padding(start = 6.dp, bottom = 8.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0x0FFFFFFF)).padding(horizontal = 18.dp)) {
            CompositionLocalProvider(LocalInSection provides true) {
                // Rows draw their line on top; this tucks the first one out of sight
                Column(
                    Modifier.fillMaxWidth().layout { measurable, constraints ->
                        val placed = measurable.measure(constraints)
                        val line = 1.dp.roundToPx()
                        layout(placed.width, (placed.height - line).coerceAtLeast(0)) { placed.place(0, -line) }
                    },
                    content = content,
                )
            }
        }
    }
}

@Composable
fun SettingRow(title: String, note: String? = null, control: @Composable () -> Unit) {
    val inSection = LocalInSection.current
    val line: @Composable () -> Unit = { Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x14FFFFFF))) }
    Column {
        if (inSection) line()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 11.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                T(title, 16, weight = FontWeight.Medium)
                if (note != null) T(note, 13, C.dim)
            }
            control()
        }
        if (!inSection) line()
    }
}

/** Text box that saves when you press Done/Save. */
@Composable
fun Field(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    numeric: Boolean = false,
    onSave: (String) -> Unit,
) {
    var text by remember(value) { mutableStateOf(value) }
    val focus = LocalFocusManager.current
    val commit = { onSave(text.trim()); focus.clearFocus() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        T(label, 13, C.dim)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = BaseText.copy(color = C.text, fontSize = 16.sp),
                cursorBrush = SolidColor(C.text),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { commit() }),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(C.tile)
                            .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { inner() }
                },
            )
            if (text.trim() != value) {
                Btn("Save", Modifier.width(76.dp), LocalAccent.current, C.onAccent, 46.dp) { commit() }
            }
        }
    }
}

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

fun Context.open(intent: Intent, failMessage: String = "This unit doesn't have that screen") {
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        toast(failMessage)
    }
}

/** Rounded tab strip. */
@Composable
fun Tabs(labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(Color(0x14FFFFFF)).padding(4.dp)) {
        labels.forEachIndexed { i, l ->
            val bg by animateColorAsState(if (i == selected) Color(0x33FFFFFF) else Color.Transparent, label = "tab")
            Box(
                Modifier.weight(1f).height(42.dp).tap(onClick = { onPick(i) }).clip(CircleShape).background(bg),
                contentAlignment = Alignment.Center,
            ) { T(l, 15, if (i == selected) C.text else C.dim, FontWeight.Medium) }
        }
    }
}

/** Plain text box that reports every keystroke. */
@Composable
fun Input(value: String, hint: String, modifier: Modifier = Modifier, password: Boolean = false, onDone: () -> Unit = {}, onChange: (String) -> Unit) {
    // Hide the keyboard but keep focus: clearing it would let the Enter key press another button
    val keyboard = LocalSoftwareKeyboardController.current
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = true, modifier = modifier,
        textStyle = BaseText.copy(color = C.text, fontSize = 17.sp), cursorBrush = SolidColor(C.text),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); onDone() }),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(16.dp)).background(C.button).padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) { if (value.isEmpty()) T(hint, 17, C.dim); inner() }
        },
    )
}

package com.driveos.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.asImageBitmap
import com.driveos.data.Driver
import kotlinx.coroutines.launch
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.Drivers
import com.driveos.data.MapUi
import com.driveos.service.ShareRepo
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

@Composable
fun SharePanel() {
    val context = LocalContext.current
    val all by ShareRepo.links.collectAsStateWithLifecycle()
    val status by ShareRepo.status.collectAsStateWithLifecycle()
    val drive by ShareRepo.drive.collectAsStateWithLifecycle()
    val driver by Drivers.active.collectAsStateWithLifecycle()
    val moving = carMoving()
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf<ShareRepo.Link?>(null) }
    var cutting by remember { mutableStateOf<String?>(null) }
    val mine = all.filter { !it.off && it.driver == driver.id }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        T("Share my drive", 22, weight = FontWeight.SemiBold)
        if (!moving && code == null) ShownAs(driver)
        val shown = code?.takeIf { c -> mine.any { it.id == c.id } }
        if (shown != null) {
            T("${shown.name}'s link. Scan it with your phone, then send it on.", 14, C.dim)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { QrCode(shown.url) }
            Btn("Done", Modifier.fillMaxWidth()) { code = null }
            return@Column
        }
        if (moving) T("Park to make a new link.", 14, C.dim)
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Input(name, "Who is it for?", Modifier.weight(1f)) { name = it }
            Btn("Create link", height = 50.dp) { if (name.isNotBlank()) { ShareRepo.create(name); name = "" } }
        }
        if (mine.isEmpty()) T("Each person gets their own link. It shows your car only while it is on, and for 10 minutes after.", 14, C.dim)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(mine, key = { it.id }) { link ->
                val s = status[link.id] ?: ShareRepo.Status()
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.tile).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T(link.name, 17, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
                        T(
                            when {
                                !s.online -> "No internet"
                                link.drive != drive -> if (s.requested) "Asking to see you" else "Not sharing this drive"
                                s.watching -> "Watching now"
                                else -> "Can see you"
                            },
                            13, if (s.watching) C.green else C.dim,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Btn("Show code", Modifier.weight(1f), height = 44.dp) { code = link }
                        Btn("Send", Modifier.weight(1f), height = 44.dp) { send(context, link) }
                        Btn(if (cutting == link.id) "Sure?" else "Cut off", Modifier.weight(1f), height = 44.dp) {
                            if (cutting == link.id) { ShareRepo.cutOff(link); cutting = null } else cutting = link.id
                        }
                    }
                    if (link.drive != drive) Btn("Share this drive with ${link.name}", Modifier.fillMaxWidth(), height = 44.dp) { ShareRepo.allow(link) }
                    val lat = s.lat; val lon = s.lon
                    if (lat != null && lon != null) Btn("Show ${link.name} on the map", Modifier.fillMaxWidth(), height = 44.dp) {
                        MapUi.follow.value = false
                        ShareRepo.focus.value = lat to lon
                    }
                }
            }
        }
    }
}

/** The name and face your friends see. */
@Composable
private fun ShownAs(driver: Driver) {
    val photo by ShareRepo.photo.collectAsStateWithLifecycle()
    var typed by remember(driver.id) { mutableStateOf(if (driver.name == "Owner") "" else driver.name) }
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch { ShareRepo.setPhoto(driver.id, uri) }
    }
    LaunchedEffect(driver.id) { ShareRepo.loadPhoto(driver.id) }
    val face = remember(photo) {
        photo?.let { runCatching { Base64.decode(it, Base64.NO_WRAP).let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) }.asImageBitmap() }.getOrNull() }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (face != null) Image(face, "Your photo", Modifier.size(50.dp).clip(CircleShape))
        Input(typed, "Your name", Modifier.weight(1f)) {
            typed = it
            if (it.isNotBlank()) Drivers.change(driver.copy(name = it.trim().take(20)))
        }
        Btn(if (face == null) "Add photo" else "Change", height = 50.dp) { runCatching { pick.launch("image/*") } }
        if (face != null) Btn("Remove", height = 50.dp) { ShareRepo.removePhoto(driver.id) }
    }
}

private fun send(context: Context, link: ShareRepo.Link) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("DriveOS link", link.url))
    val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link.url)
    runCatching { context.startActivity(Intent.createChooser(share, "Send ${link.name}'s link (also copied)")) }
}

@Composable
private fun QrCode(text: String) {
    val bits = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0) }
    Canvas(Modifier.size(300.dp).clip(RoundedCornerShape(16.dp)).background(Color.White)) {
        val cell = size.width / bits.width
        for (x in 0 until bits.width) for (y in 0 until bits.height) if (bits.get(x, y))
            drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
    }
}

/** "Sam wants to see you", wherever you are in the app. One tap answers. */
@Composable
fun ShareRequest(modifier: Modifier = Modifier) {
    val all by ShareRepo.links.collectAsStateWithLifecycle()
    val status by ShareRepo.status.collectAsStateWithLifecycle()
    val link = all.firstOrNull { !it.off && status[it.id]?.requested == true } ?: return
    Column(modifier.width(380.dp).card().blockTouches().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        T("${link.name} wants to see you", 20, weight = FontWeight.SemiBold)
        T("They would see your car until this drive ends.", 14, C.dim)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn("Not now", Modifier.weight(1f), height = 56.dp) { ShareRepo.deny(link) }
            Btn("Allow", Modifier.weight(1f), LocalAccent.current, C.onAccent, 56.dp) { ShareRepo.allow(link) }
        }
    }
}

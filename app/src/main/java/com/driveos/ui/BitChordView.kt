package com.driveos.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.service.BitChordBridge
import com.driveos.service.BitChordLibrary
import com.driveos.service.CarFeaturesRepo
import com.driveos.service.MediaRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

/** BitChord's search and library, drawn by DriveOS. */
@Composable
fun BitChordView(base: Color, onClose: () -> Unit) {
    val context = LocalContext.current
    val s by BitChordLibrary.state.collectAsStateWithLifecycle()
    var q by rememberSaveable { mutableStateOf(BitChordLibrary.state.value.query) }
    LaunchedEffect(Unit) { BitChordLibrary.connect(context) }
    val voice by CarFeaturesRepo.voiceMusic.collectAsStateWithLifecycle()
    LaunchedEffect(voice) { voice?.let { q = it; CarFeaturesRepo.voiceMusic.value = null } }
    LaunchedEffect(q, s.connected) { if (s.connected) BitChordLibrary.search(q) }
    val folder = s.path.lastOrNull()
    BackHandler(true) { if (q.isNotEmpty()) q = "" else if (folder != null) BitChordLibrary.back() else onClose() }

    Column(Modifier.fillMaxSize().background(base).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (q.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (folder != null) IconBtn(Ic.back, "Back", size = 56.dp, background = C.button, corner = 28.dp) { BitChordLibrary.back() }
            T(folder?.title ?: "BitChord", 24, weight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 6.dp))
            IconBtn(Ic.close, "Back to the player", size = 56.dp, background = C.button, corner = 28.dp) { onClose() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Input(q, "Search songs, artists, albums", Modifier.weight(1f)) { q = it }
            if (q.isNotEmpty()) IconBtn(Ic.close, "Clear search", size = 50.dp, background = C.button, corner = 16.dp) { q = "" }
        }
        if (s.failed) {
            T("DriveOS couldn't connect to BitChord. Open BitChord once, sign in, then try again.", 15, C.dim)
            Btn("Try again", Modifier.fillMaxWidth(), LocalAccent.current, C.onAccent, 56.dp) { BitChordLibrary.connect(context) }
            Btn("Open BitChord", Modifier.fillMaxWidth()) { BitChordBridge.open(context) }
            if (q.isNotBlank()) Btn("Play \"${q.trim()}\" in BitChord", Modifier.fillMaxWidth()) { BitChordBridge.search(context, q) }
        } else {
            if (s.loading) T("Loading", 15, C.dim)
            else if (s.items.isEmpty()) T(if (q.isEmpty()) "Nothing here yet" else "No results", 15, C.dim)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(s.items) { item ->
                    val md = item.mediaMetadata
                    val folderRow = md.isBrowsable == true
                    Row(
                        Modifier.fillMaxWidth().tap("${md.title}") {
                            if (folderRow) { q = ""; BitChordLibrary.open(item) }
                            else { MediaRepo.pauseOthers(BitChordBridge.PACKAGE); BitChordLibrary.play(item); onClose() }
                        }.clip(RoundedCornerShape(18.dp)).background(C.tile).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Cover(null, md.artworkData, md.artworkUri)
                        Column(Modifier.weight(1f)) {
                            T(md.title?.toString() ?: "Untitled", 18, weight = FontWeight.Medium, maxLines = 1)
                            val by = (md.artist ?: md.subtitle)?.toString()
                            if (!by.isNullOrBlank()) T(by, 14, C.dim, maxLines = 1)
                        }
                        if (folderRow) T("›", 24, C.dim)
                    }
                }
            }
        }
    }
}

/** A song's picture, from whatever the music app hands over. */
@Composable
fun Cover(bitmap: Bitmap?, data: ByteArray?, uri: Uri?) {
    val context = LocalContext.current
    val art by produceState(bitmap, bitmap, data, uri) {
        if (bitmap == null) value = withContext(Dispatchers.IO) { runCatching { load(context, data, uri) }.getOrNull() }
    }
    Box(Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(C.button), contentAlignment = Alignment.Center) {
        val cover = art
        if (cover != null) Image(cover.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Glyph(Ic.music, 22.dp, C.dim)
    }
}

private fun load(context: Context, data: ByteArray?, uri: Uri?): Bitmap? {
    val small = BitmapFactory.Options().apply { inSampleSize = 2 }
    data?.let { return BitmapFactory.decodeByteArray(it, 0, it.size, small) }
    if (uri == null) return null
    val stream = if (uri.scheme?.startsWith("http") == true) URL(uri.toString()).openStream() else context.contentResolver.openInputStream(uri)
    return stream?.use { BitmapFactory.decodeStream(it, null, small) }
}

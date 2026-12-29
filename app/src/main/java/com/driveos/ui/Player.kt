package com.driveos.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.service.Lyrics
import com.driveos.service.MediaRepo
import com.driveos.service.NowPlaying

private val Soft = Color(0xD9FFFFFF)

/** The cover, blown up soft behind everything. Shrinking it first gives the blur on any Android. */
@Composable
internal fun PlayerBackdrop(art: Bitmap?, base: Color) {
    val soft = remember(art) {
        art?.let {
            runCatching {
                val a = if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it
                Bitmap.createScaledBitmap(a, 12, 12, true).asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.fillMaxSize().background(base)) {
        if (soft != null) Image(soft, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.High, alpha = 0.75f)
        else Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0x552A5A8C), Color.Transparent), radius = 900f)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x66000000), 1f to Color(0xD90A0C10))))
    }
}

@Composable
internal fun BigCover(art: Bitmap?, size: Dp) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        Modifier.size(size).shadow(28.dp, shape).clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xFF263445), Color(0xFF12161C)))),
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) Image(remember(art) { art.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Glyph(Ic.music, size * 0.34f, Color(0xB3FFFFFF))
    }
}

@Composable
internal fun SongProgress(n: NowPlaying, position: Long) {
    if (n.durationMs <= 0) return
    val pos = position.coerceIn(0, n.durationMs)
    Column {
        // Tap anywhere on the line to jump there
        Box(
            Modifier.fillMaxWidth().height(28.dp).pointerInput(n.durationMs) {
                detectTapGestures { MediaRepo.seekTo((it.x / size.width * n.durationMs).toLong()) }
            },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color(0x38FFFFFF)))
            Box(Modifier.fillMaxWidth(pos.toFloat() / n.durationMs).height(6.dp).clip(CircleShape).background(LocalAccent.current))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            T(mmss(pos), 12, Soft); T(mmss(n.durationMs), 12, Soft)
        }
    }
}

@Composable
internal fun Transport(playing: Boolean) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(30.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(Ic.prev, "Previous track", size = 68.dp, iconSize = 32.dp, background = Color(0x1FFFFFFF), corner = 34.dp) { MediaRepo.previous() }
        IconBtn(
            if (playing) Ic.pause else Ic.play, if (playing) "Pause" else "Play",
            size = 86.dp, iconSize = 38.dp, background = Color.White, tint = C.dock, corner = 43.dp,
        ) { MediaRepo.playPause() }
        IconBtn(Ic.next, "Next track", size = 68.dp, iconSize = 32.dp, background = Color(0x1FFFFFFF), corner = 34.dp) { MediaRepo.next() }
    }
}

/** The words, big, with the line being sung lit up. Tap a line to jump to it. */
@Composable
internal fun LyricsPane(n: NowPlaying, position: Long, modifier: Modifier) {
    val l by Lyrics.state.collectAsStateWithLifecycle()
    LaunchedEffect(n.title, n.artist, n.durationMs) {
        val title = n.title ?: return@LaunchedEffect
        Lyrics.load(title, n.artist.orEmpty(), n.durationMs)
    }
    val now = l.lines.indexOfLast { it.atMs != null && it.atMs <= position + 300 }
    val list = rememberLazyListState()
    LaunchedEffect(l.song, l.lines.size) { list.scrollToItem(0) }
    LaunchedEffect(now) { if (now >= 0) list.animateScrollToItem((now - 2).coerceAtLeast(0)) }
    BoxWithConstraints(modifier) {
        if (l.lines.isEmpty()) T(l.note, 20, Soft, modifier = Modifier.align(Alignment.Center), align = TextAlign.Center)
        else LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            itemsIndexed(l.lines) { i, line ->
                val at = line.atMs
                val color = when {
                    at == null -> Soft
                    i == now -> Color.White
                    else -> Color(0x66FFFFFF)
                }
                T(
                    line.words.ifBlank { "\u266a" }, if (i == now) 32 else 26, color, FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().then(if (at != null) Modifier.tap { MediaRepo.seekTo(at) } else Modifier),
                )
            }
        }
    }
}

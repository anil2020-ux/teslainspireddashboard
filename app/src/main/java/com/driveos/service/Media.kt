package com.driveos.service

import android.net.Uri
import com.driveos.data.Prefs
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow

/** Exists only so Android lets DriveOS see and control music players (notification access). */
class MediaListener : NotificationListenerService() {
    override fun onListenerConnected() { MediaRepo.start(applicationContext) }
}

data class NowPlaying(
    val title: String?,
    val artist: String?,
    val art: Bitmap?,
    val durationMs: Long,
    val positionMs: Long,
    val positionAt: Long,
    val speed: Float,
    val playing: Boolean,
    val appPackage: String?,
    val sourceName: String?,
    val queue: List<QueueTrack>,                    // still to come
    val all: List<QueueTrack> = queue,              // the whole list, for searching
    val canSearch: Boolean = false,                 // the music app can play a song by name
)

data class QueueTrack(val id: Long, val title: String, val subtitle: String?, val art: Bitmap? = null, val artUri: Uri? = null)

/** Follows whatever music app is playing (Bluetooth from the phone, Spotify, radio app...). */
object MediaRepo {
    val nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val hasAccess = MutableStateFlow(false)
    /** When music was last heard playing, and when the driver last paused it here (time since boot). */
    @Volatile var playedAt = 0L
        private set
    @Volatile var pausedByHandAt = 0L
        private set

    private var controller: MediaController? = null
    private var controllerContext: Context? = null
    private var listener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private val main = Handler(Looper.getMainLooper())

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) = publish()
        override fun onSessionDestroyed() { controller = null; publish() }
    }

    /** Reads the setting fresh each time. The helper library's copy can be out of date right after you allow it. */
    fun allowed(context: Context): Boolean {
        val raw = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        return raw.split(':').any { ComponentName.unflattenFromString(it)?.packageName == context.packageName }
    }

    /** Safe to call again and again. Called until Android really hands over the music sessions. */
    fun start(context: Context) {
        controllerContext = context.applicationContext
        val ok = allowed(context)
        hasAccess.value = ok
        if (!ok) return
        val msm = context.getSystemService(MediaSessionManager::class.java) ?: return
        val cn = ComponentName(context, MediaListener::class.java)
        try {
            if (listener == null) {
                val l = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list) }
                msm.addOnActiveSessionsChangedListener(l, cn)
                listener = l
            }
            pick(msm.getActiveSessions(cn))
        } catch (_: SecurityException) {
            // Allowed, but Android hasn't connected us yet. Ask it to, and the next call will work.
            try { NotificationListenerService.requestRebind(cn) } catch (_: Exception) {}
        }
    }

    private fun pick(list: List<MediaController>?) {
        // BitChord goes first when nothing is playing
        val wanted = list?.filter { fromSource(it.packageName) }?.sortedBy { it.packageName != BitChordBridge.PACKAGE }
        val c = wanted?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: wanted?.firstOrNull()
        if (c?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = c
            c?.registerCallback(callback, main)
        }
        publish()
    }

    /** Is this app the source picked in the music player? Without BitChord, any app on the unit counts. */
    private fun fromSource(pkg: String): Boolean {
        val phone = listOf("bluetooth", "btmusic", ".bt.").any { pkg.contains(it) }
        if (Prefs.settings.value.musicSource == "Phone") return phone
        return !phone
    }

    /** Before playing something from BitChord, so two apps never play at once. */
    fun pauseOthers(keep: String) { if (controller?.packageName != keep) controller?.transportControls?.pause() }

    /** Switching source stops the one you were hearing. */
    fun switchSource(context: Context, source: String) {
        if (source == Prefs.settings.value.musicSource) return
        controller?.transportControls?.pause()
        Prefs.update { it.copy(musicSource = source) }
        start(context)
    }

    private fun publish() {
        val c = controller
        if (c == null) { nowPlaying.value = null; return }
        val m = c.metadata
        val st = c.playbackState
        if (st?.state == PlaybackState.STATE_PLAYING) playedAt = android.os.SystemClock.elapsedRealtime()
        val source = try {
            val ctx = controllerContext
            if (ctx == null) null else ctx.packageManager.getApplicationLabel(
                ctx.packageManager.getApplicationInfo(c.packageName, 0),
            ).toString()
        } catch (_: Exception) { null }
        nowPlaying.value = NowPlaying(
            title = m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
            artist = m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
            art = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON),
            durationMs = m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            positionMs = st?.position ?: 0L,
            positionAt = st?.lastPositionUpdateTime ?: 0L,
            speed = st?.playbackSpeed ?: 1f,
            playing = st?.state == PlaybackState.STATE_PLAYING,
            appPackage = c.packageName,
            sourceName = source,
            // Only what is still to come: many players keep the songs already played in the same list
            queue = c.queue.orEmpty().let { q ->
                val at = q.indexOfFirst { it.queueId == st?.activeQueueItemId }
                if (at < 0) q else q.drop(at + 1)
            }.map(::track),
            all = c.queue.orEmpty().map(::track),
            canSearch = (st?.actions ?: 0L) and PlaybackState.ACTION_PLAY_FROM_SEARCH != 0L,
        )
    }

    private fun track(item: MediaSession.QueueItem) = QueueTrack(
        id = item.queueId,
        title = item.description.title?.toString() ?: "Untitled",
        subtitle = item.description.subtitle?.toString() ?: item.description.description?.toString(),
        art = item.description.iconBitmap,
        artUri = item.description.iconUri,
    )

    /** Ask the music app to find a song or artist and play it. */
    fun playSearch(text: String) { controller?.transportControls?.playFromSearch(text, null) }

    fun playPause() {
        val c = controller
        if (c == null) { if (Prefs.settings.value.musicSource != "Phone") BitChordLibrary.resume(); return }
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) {
            pausedByHandAt = android.os.SystemClock.elapsedRealtime()
            c.transportControls.pause()
        } else c.transportControls.play()
    }

    /** Unlike the play button, these never flip the other way. */
    fun play() {
        val c = controller
        if (c == null) { if (Prefs.settings.value.musicSource != "Phone") BitChordLibrary.resume(); return }
        if (c.playbackState?.state != PlaybackState.STATE_PLAYING) c.transportControls.play()
    }

    fun pause() { controller?.transportControls?.pause() }

    fun seekTo(ms: Long) { controller?.transportControls?.seekTo(ms) }
    fun next() { controller?.transportControls?.skipToNext() }
    fun previous() { controller?.transportControls?.skipToPrevious() }
    fun playQueueItem(id: Long) { controller?.transportControls?.skipToQueueItem(id) }
}

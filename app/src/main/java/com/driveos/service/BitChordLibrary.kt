package com.driveos.service

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class Folder(val id: String, val title: String)

data class LibraryState(
    val connected: Boolean = false,
    val failed: Boolean = false,
    val loading: Boolean = false,
    val path: List<Folder> = emptyList(),
    val items: List<MediaItem> = emptyList(),
    val query: String = "",
)

/**
 * BitChord's songs, searched and played from inside DriveOS, the same way Android Auto reads them.
 * BitChord lets DriveOS in because DriveOS has notification access.
 */
object BitChordLibrary {
    private const val SERVICE = "${BitChordBridge.PACKAGE}.playback.PlaybackService"

    val state = MutableStateFlow(LibraryState())
    private var browser: MediaBrowser? = null
    private var connecting = false
    private var rootId = ""
    private val main = Handler(Looper.getMainLooper())

    private val listener = object : MediaBrowser.Listener {
        override fun onSearchResultChanged(browser: MediaBrowser, query: String, itemCount: Int, params: MediaLibraryService.LibraryParams?) {
            if (query != state.value.query) return
            whenDone(browser.getSearchResult(query, 0, 40, null)) { result ->
                if (query == state.value.query) state.update { it.copy(items = result?.value?.toList().orEmpty(), loading = false) }
            }
        }

        override fun onDisconnected(controller: MediaController) {
            browser = null
            state.value = LibraryState()
        }
    }

    private lateinit var app: Context

    private fun <T> whenDone(future: ListenableFuture<T>, block: (T?) -> Unit) {
        future.addListener({ block(runCatching { future.get() }.getOrNull()) }, ContextCompat.getMainExecutor(app))
    }

    fun connect(context: Context) {
        app = context.applicationContext
        if (browser?.isConnected == true || connecting) return
        connecting = true
        state.update { it.copy(failed = false, loading = true) }
        try {
            val token = SessionToken(app, ComponentName(BitChordBridge.PACKAGE, SERVICE))
            val future = MediaBrowser.Builder(app, token).setListener(listener).buildAsync()
            whenDone(future) { b ->
                connecting = false
                browser = b
                if (b == null) state.update { it.copy(failed = true, loading = false) }
                else whenDone(b.getLibraryRoot(null)) { root ->
                    rootId = root?.value?.mediaId.orEmpty()
                    state.update { it.copy(connected = true) }
                    load()
                }
            }
        } catch (_: Exception) {
            connecting = false
            state.update { it.copy(failed = true, loading = false) }
        }
    }

    /** Shows the folder we are in, or the top of the library. */
    private fun load() {
        val b = browser ?: return
        val folder = state.value.path.lastOrNull()?.id ?: rootId
        state.update { it.copy(loading = true, items = emptyList()) }
        whenDone(b.getChildren(folder, 0, 100, null)) { result ->
            val now = state.value
            if (now.query.isEmpty() && (now.path.lastOrNull()?.id ?: rootId) == folder) {
                state.update { it.copy(items = result?.value?.toList().orEmpty(), loading = false) }
            }
        }
    }

    fun search(text: String) {
        val query = text.trim()
        if (query == state.value.query) return
        state.update { it.copy(query = query) }
        if (query.isEmpty()) return load()
        state.update { it.copy(loading = true, items = emptyList()) }
        // A moment after the last letter, so each keystroke isn't its own search
        main.removeCallbacksAndMessages(null)
        main.postDelayed({ if (state.value.query == query) browser?.search(query, null) }, 450)
    }

    fun open(item: MediaItem) {
        val folder = Folder(item.mediaId, item.mediaMetadata.title?.toString() ?: "Folder")
        state.update { it.copy(path = it.path + folder, query = "") }
        load()
    }

    fun back() {
        state.update { it.copy(path = it.path.dropLast(1), query = "") }
        load()
    }

    fun play(item: MediaItem) {
        val b = browser ?: return
        b.setMediaItem(item)
        b.prepare()
        b.play()
    }

    /** Play button before anything has been picked: carry on where BitChord left off. */
    fun resume() { browser?.let { it.prepare(); it.play() } }
}

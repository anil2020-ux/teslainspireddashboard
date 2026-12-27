package com.driveos.service

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.provider.MediaStore

/** Best-effort bridge to BitChord's documented Android media/search entry points. */
object BitChordBridge {
    const val PACKAGE = "com.music.bitchord"

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getApplicationInfo(PACKAGE, 0)
        true
    } catch (_: Exception) { false }

    fun search(context: Context, query: String): Boolean {
        val text = query.trim()
        if (text.isEmpty()) return open(context)
        val search = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            setPackage(PACKAGE)
            putExtra(SearchManager.QUERY, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (search.resolveActivity(context.packageManager) != null) {
            context.startActivity(search)
            return true
        }
        return open(context)
    }

    fun open(context: Context): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(PACKAGE) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return true
    }
}

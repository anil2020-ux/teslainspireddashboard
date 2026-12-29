package com.driveos.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.driveos.data.Fix
import kotlinx.coroutines.flow.MutableStateFlow

object GuidanceSignal {
    val online = MutableStateFlow(true)
    val weak = MutableStateFlow(false)
    private var lastGood = 0L

    fun update(context: Context, fix: Fix?) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        online.value = cm?.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        if (!usable(fix, System.currentTimeMillis())) {
            weak.value = true
            lastGood = 0L
        }
    }

    internal fun usable(fix: Fix?, now: Long) =
        fix != null && fix.accuracy in 0f..35f && now - fix.time in 0L..8_000L

    // After signal loss, require two distinct reliable readings before advancing instructions.
    fun accept(fix: Fix, now: Long): Boolean {
        if (!usable(fix, now)) {
            weak.value = true
            lastGood = 0L
            return false
        }
        val recovering = weak.value && (lastGood == 0L || fix.time - lastGood !in 1..8_000L)
        lastGood = fix.time
        weak.value = recovering
        return !recovering
    }
}

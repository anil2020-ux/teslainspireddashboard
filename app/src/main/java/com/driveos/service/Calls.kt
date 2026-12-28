package com.driveos.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import androidx.core.content.ContextCompat
import com.driveos.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow

data class CallInfo(val name: String, val number: String, val ringing: Boolean, val status: String, val since: Long)
data class Person(val name: String, val number: String, val id: Long, val starred: Boolean)
data class Recent(val name: String, val number: String, val type: Int, val time: Long)

/** Android hands every call to this service while DriveOS is the phone app. */
class CallService : InCallService() {
    override fun onCallAdded(call: Call) {
        PhoneRepo.service = this
        PhoneRepo.add(call)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
    override fun onCallRemoved(call: Call) = PhoneRepo.remove(call)
    @Deprecated("Deprecated in Java")
    override fun onCallAudioStateChanged(state: CallAudioState) = PhoneRepo.audio(state)
    override fun onDestroy() { PhoneRepo.service = null; super.onDestroy() }
}

object PhoneRepo {
    val call = MutableStateFlow<CallInfo?>(null)
    val muted = MutableStateFlow(false)
    val speaker = MutableStateFlow(false)
    /** A number another app asked DriveOS to dial. */
    val dialRequest = MutableStateFlow<String?>(null)

    var service: CallService? = null
    private val calls = ArrayList<Call>()
    private var app: Context? = null

    private val callback = object : Call.Callback() {
        override fun onStateChanged(c: Call, state: Int) = publish()
        override fun onDetailsChanged(c: Call, details: Call.Details) = publish()
    }

    fun add(c: Call) { app = service?.applicationContext; calls += c; c.registerCallback(callback); publish() }
    fun remove(c: Call) { c.unregisterCallback(callback); calls -= c; publish() }
    @Suppress("DEPRECATION")
    fun audio(s: CallAudioState) { muted.value = s.isMuted; speaker.value = s.route == CallAudioState.ROUTE_SPEAKER }

    @Suppress("DEPRECATION")
    private fun main(): Call? = calls.firstOrNull { it.state == Call.STATE_RINGING } ?: calls.firstOrNull { it.state == Call.STATE_ACTIVE } ?: calls.lastOrNull()

    @Suppress("DEPRECATION")
    private fun publish() {
        val c = main()
        if (c == null) { call.value = null; return }
        val number = Uri.decode(c.details?.handle?.schemeSpecificPart ?: "")
        val name = c.details?.callerDisplayName?.takeIf { it.isNotBlank() } ?: app?.let { lookup(it, number) } ?: number.ifBlank { "Unknown caller" }
        call.value = CallInfo(
            name, number, c.state == Call.STATE_RINGING,
            when (c.state) {
                Call.STATE_RINGING -> "Incoming call"
                Call.STATE_DIALING, Call.STATE_CONNECTING -> "Calling"
                Call.STATE_HOLDING -> "On hold"
                Call.STATE_DISCONNECTED, Call.STATE_DISCONNECTING -> "Call ended"
                else -> ""
            },
            c.details?.connectTimeMillis ?: 0L,
        )
    }

    fun answer() { main()?.answer(VideoProfile.STATE_AUDIO_ONLY) }
    @Suppress("DEPRECATION")
    fun hangUp() { main()?.let { if (it.state == Call.STATE_RINGING) it.reject(false, null) else it.disconnect() } }
    fun tone(k: Char) { main()?.let { it.playDtmfTone(k); it.stopDtmfTone() } }
    fun toggleMute() { service?.setMuted(!muted.value) }
    @Suppress("DEPRECATION")
    fun toggleSpeaker() { service?.setAudioRoute(if (speaker.value) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER) }

    fun isPhoneApp(c: Context) = c.getSystemService(TelecomManager::class.java)?.defaultDialerPackage == c.packageName

    /** The Android prompt that makes DriveOS the phone app, or null if this device has no calling of its own. */
    fun setupIntent(c: Context): Intent? {
        if (!c.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return null
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = c.getSystemService(RoleManager::class.java) ?: return null
            return if (rm.isRoleAvailable(RoleManager.ROLE_DIALER)) rm.createRequestRoleIntent(RoleManager.ROLE_DIALER) else null
        }
        return Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, c.packageName)
    }

    val permissions = arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS, Manifest.permission.READ_CALL_LOG)
    fun has(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun dial(c: Context, number: String): Boolean = try {
        c.getSystemService(TelecomManager::class.java)!!.placeCall(Uri.fromParts("tel", number, null), Bundle())
        true
    } catch (_: Exception) { false }

    private fun lookup(c: Context, number: String): String? {
        if (number.isBlank() || !has(c, Manifest.permission.READ_CONTACTS)) return null
        return try {
            c.contentResolver.query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: Exception) { null }
    }

    fun contacts(c: Context): List<Person> {
        if (!has(c, Manifest.permission.READ_CONTACTS)) return emptyList()
        val p = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val out = ArrayList<Person>()
        c.contentResolver.query(
            p, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone._ID, ContactsContract.CommonDataKinds.Phone.STARRED), null, null,
            "${ContactsContract.CommonDataKinds.Phone.STARRED} DESC, ${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} COLLATE NOCASE ASC",
        )?.use { while (it.moveToNext()) out += Person(it.getString(0) ?: continue, it.getString(1) ?: continue, it.getLong(2), it.getInt(3) != 0) }
        return out.distinctBy { it.name + it.number.filter(Char::isDigit) }
    }

    fun recents(c: Context): List<Recent> {
        if (!has(c, Manifest.permission.READ_CALL_LOG)) return emptyList()
        val out = ArrayList<Recent>()
        c.contentResolver.query(
            CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE),
            null, null, "${CallLog.Calls.DATE} DESC",
        )?.use {
            while (it.moveToNext() && out.size < 60) {
                val n = it.getString(1).orEmpty()
                out += Recent(it.getString(0)?.takeIf(String::isNotBlank) ?: n.ifBlank { "Unknown" }, n, it.getInt(2), it.getLong(3))
            }
        }
        return out
    }
}

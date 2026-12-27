package com.driveos.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.driveos.data.AppSettings
import java.util.Locale

/** Warns with a sound when you stay over the limit. Waits 2 s, resets 2 mph under, ducks music. */
class SpeedAlertManager(context: Context) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val duckFocus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs).build()

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var overSince = 0L
    private var lastAlert = 0L
    private var alertedThisTime = false
    var over = false
        private set

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.US
                tts?.setAudioAttributes(attrs)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { audio.abandonAudioFocusRequest(duckFocus) }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) { audio.abandonAudioFocusRequest(duckFocus) }
                })
            }
        }
    }

    /** Returns true while over the limit + tolerance. */
    fun update(mph: Float, limit: Int?, s: AppSettings, muted: Boolean): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (limit == null) { reset(); over = false; return false }
        val threshold = limit + s.tolerance
        when {
            mph > threshold -> {
                if (overSince == 0L) overSince = now
                over = true
                val held = now - overSince >= 2000
                val due = if (s.repeatSec == 0) !alertedThisTime else now - lastAlert >= s.repeatSec * 1000L
                if (s.speedWarn && !muted && held && due) {
                    lastAlert = now
                    alertedThisTime = true
                    play(limit, s)
                }
            }
            mph < threshold - 2 -> { reset(); over = false }
        }
        return over
    }

    private fun reset() { overSince = 0L; lastAlert = 0L; alertedThisTime = false }

    private fun play(limit: Int, s: AppSettings) {
        if (s.duck) audio.requestAudioFocus(duckFocus)
        if (s.sound == "Voice" && ttsReady) {
            val p = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, s.warnVolume / 100f) }
            tts?.speak("Speed limit $limit", TextToSpeech.QUEUE_FLUSH, p, "speed_alert")
        } else {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, s.warnVolume.coerceIn(0, 100))
            val type = if (s.sound == "Chime") ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP2
            tone.startTone(type, 450)
            main.postDelayed({
                tone.release()
                if (s.duck) audio.abandonAudioFocusRequest(duckFocus)
            }, 700)
        }
    }

    /** Settings > Speed alerts > Play */
    fun test(s: AppSettings) = play(45, s)

    fun release() {
        tts?.shutdown()
        tts = null
        audio.abandonAudioFocusRequest(duckFocus)
    }
}

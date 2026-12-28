package com.driveos.service

import android.media.SoundPool
import com.driveos.R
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

    private val sounds = SoundPool.Builder().setMaxStreams(2).setAudioAttributes(attrs).build()
    private val ding = sounds.load(context, R.raw.ding, 1)
    private val chime = sounds.load(context, R.raw.chime, 1)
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
            val v = s.warnVolume / 100f
            sounds.play(if (s.sound == "Chime") chime else ding, v, v, 1, 0, 1f)
            main.postDelayed({ if (s.duck) audio.abandonAudioFocusRequest(duckFocus) }, 1300)
        }
    }

    /** Settings > Speed alerts > Play */
    fun incident(volume: Int) {
        val v = volume / 180f
        sounds.play(ding, v, v, 1, 0, 1f)
    }

    private var lastSchool = -1L

    fun schoolZone(inside: Boolean, muted: Boolean, volume: Int) {
        if (!inside) return
        val now = SystemClock.elapsedRealtime()
        if (!muted && volume > 0 && (lastSchool < 0 || now - lastSchool > 90_000)) {
            val v = volume / 250f
            sounds.play(chime, v, v, 1, 0, 1f)
        }
        lastSchool = now
    }

    fun test(s: AppSettings) = play(45, s)

    /** Turn-by-turn voice. */
    fun say(text: String) {
        if (!ttsReady) return
        audio.requestAudioFocus(duckFocus)
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "nav")
    }

    fun release() {
        sounds.release()
        tts?.shutdown()
        tts = null
        audio.abandonAudioFocusRequest(duckFocus)
    }
}

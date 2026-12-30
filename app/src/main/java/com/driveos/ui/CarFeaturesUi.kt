package com.driveos.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.AppSettings
import com.driveos.data.DriveState
import com.driveos.data.Drivers
import com.driveos.data.VehicleMath
import com.driveos.service.CarFeaturesRepo
import com.driveos.service.NavRepo
import com.driveos.service.Place
import com.driveos.service.SavedPlaceSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun slotName(slot: SavedPlaceSlot) = when (slot) { SavedPlaceSlot.HOME -> "Home"; SavedPlaceSlot.WORK -> "Work"; else -> "Favorite" }

/** Home, Work and Favorite buttons. An empty one asks you to search for the place to put in it. */
@Composable
fun CarSavedPlaces(saving: SavedPlaceSlot?, onSaving: (SavedPlaceSlot?) -> Unit, onGo: (Place) -> Unit) {
    val context = LocalContext.current
    val driver by Drivers.active.collectAsStateWithLifecycle()
    val parked by CarFeaturesRepo.parked.collectAsStateWithLifecycle()
    var changing by remember { mutableStateOf(false) }
    val slots = remember(driver.id, saving) { SavedPlaceSlot.entries.associateWith { CarFeaturesRepo.get(context, it) } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SavedPlaceSlot.entries.forEach { slot ->
                val place = slots[slot]
                Btn(
                    slotName(slot),
                    Modifier.weight(1f),
                    background = if (place == null) C.button else LocalAccent.current.copy(alpha = 0.3f),
                ) { if (place != null && !changing) onGo(place) else { changing = false; onSaving(slot) } }
            }
        }
        when {
            saving != null -> Btn("Cancel saving ${slotName(saving)}", Modifier.fillMaxWidth(), height = 40.dp) { onSaving(null) }
            changing -> T("Tap the one you want to change", 13, C.dim)
            slots.values.any { it != null } -> Btn("Change a saved place", Modifier.fillMaxWidth(), Color.Transparent, C.dim, 36.dp) { changing = true }
        }
        parked?.let { Btn("Parked car", Modifier.fillMaxWidth()) { onGo(it) } }
    }
}

/** Mic button. Says where to go, or "play ..." for music. */
@Composable
fun CarVoiceSearch(onNavigation: (String) -> Unit, onMusic: (String) -> Unit, onNote: (String?) -> Unit) {
    val context = LocalContext.current
    var listening by remember { mutableStateOf(false) }
    val available = remember { SpeechRecognizer.isRecognitionAvailable(context) }
    val recognizer = remember { if (!available) null else SpeechRecognizer.createSpeechRecognizer(context) }
    DisposableEffect(recognizer) {
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                listening = false
                onNote(null)
                val text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                if (text.isBlank()) return
                val play = Regex("(?i)^(play|listen to)\\s+").find(text)
                if (play != null) onMusic(text.substring(play.value.length))
                else onNavigation(text.replaceFirst(Regex("(?i)^(take me to|navigate to|drive to|directions to|go to)\\s+"), ""))
            }
            override fun onError(error: Int) { listening = false; onNote("Couldn't hear that. Try again.") }
            override fun onReadyForSpeech(params: Bundle?) { onNote("Listening") }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { listening = false }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        onDispose { recognizer?.destroy() }
    }
    IconBtn(Ic.mic, "Voice search", size = 50.dp, background = C.button, corner = 16.dp, tint = if (listening) LocalAccent.current else C.text) {
        if (recognizer == null) onNote("This device has no speech recognition")
        else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) onNote("Allow the microphone for DriveOS first")
        else {
            listening = true
            recognizer.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM),
            )
        }
    }
}

@Composable
fun GasSuggestion(s: AppSettings, modifier: Modifier = Modifier) {
    val fix by DriveState.fix.collectAsStateWithLifecycle()
    val total by com.driveos.data.TripsRepo.liveMiles.collectAsStateWithLifecycle()
    val range = VehicleMath.rangeMiles(s, total)
    val low = s.showRange && s.lowFuelAlert && s.fillTotal >= 0f && range < 40
    var station by remember { mutableStateOf<Place?>(null) }
    val nav by NavRepo.nav.collectAsStateWithLifecycle()
    LaunchedEffect(low, fix?.lat?.times(50)?.toInt(), fix?.lon?.times(50)?.toInt()) {
        if (low) station = withContext(Dispatchers.IO) { CarFeaturesRepo.nearestGas() } else station = null
    }
    if (low && station != null && nav?.dest != station) {
        Column(modifier.padding(start = 16.dp, bottom = 8.dp).width(276.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            T("Low fuel", 13, C.amber, weight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Btn("Navigate to ${station!!.name}", Modifier.fillMaxWidth(), background = LocalAccent.current, color = C.onAccent) {
                NavRepo.start(station!!)
            }
        }
    }
}

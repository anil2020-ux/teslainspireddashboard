package com.driveos.ui

import android.Manifest
import android.content.Context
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
import com.driveos.data.VehicleMath
import com.driveos.service.BitChordLibrary
import com.driveos.service.CarFeaturesRepo
import com.driveos.service.NavRepo
import com.driveos.service.Place
import com.driveos.service.SavedPlaceSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun CarSavedPlaces(s: AppSettings, selected: Place?, onGo: (Place) -> Unit) {
    val context = LocalContext.current
    CarFeaturesRepo.loadParked(context)
    var slots by remember { mutableStateOf(SavedPlaceSlot.entries.associateWith { CarFeaturesRepo.get(context, it) }) }
    LaunchedEffect(selected) { slots = SavedPlaceSlot.entries.associateWith { CarFeaturesRepo.get(context, it) } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SavedPlaceSlot.entries.forEach { slot ->
                val place = slots[slot]
                Btn(
                    when (slot) { SavedPlaceSlot.HOME -> "Home"; SavedPlaceSlot.WORK -> "Work"; else -> "Favorite" },
                    Modifier.weight(1f),
                    background = if (place == null) C.button else LocalAccent.current.copy(alpha = 0.28f),
                ) { if (place != null) onGo(place) else if (selected != null) { CarFeaturesRepo.save(context, slot, selected); slots = slots + (slot to selected) } }
            }
        }
        if (selected != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SavedPlaceSlot.entries.forEach { slot ->
                    Btn("Set ${when (slot) { SavedPlaceSlot.HOME -> "Home"; SavedPlaceSlot.WORK -> "Work"; else -> "Favorite" }}", Modifier.weight(1f), height = 36.dp) {
                        CarFeaturesRepo.save(context, slot, selected)
                        slots = slots + (slot to selected)
                    }
                }
            }
            T("Using the first search result: ${selected.name}", 12, C.dim)
        }
        CarFeaturesRepo.parked.value?.let { parked ->
            Btn("Parked car", Modifier.fillMaxWidth(), background = Color(0x332FBF71)) { onGo(parked) }
        }
    }
}

@Composable
fun CarVoiceSearch(onNavigation: (String) -> Unit, onMusic: () -> Unit) {
    val context = LocalContext.current
    var listening by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val available = remember { SpeechRecognizer.isRecognitionAvailable(context) }
    val recognizer = remember(available) {
        if (!available) null else SpeechRecognizer.createSpeechRecognizer(context)
    }
    DisposableEffect(recognizer) {
        if (recognizer == null) return@DisposableEffect onDispose { }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                listening = false
                val text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isBlank()) return
                val lower = text.lowercase()
                if (lower.startsWith("play ") || lower.startsWith("listen to ") || lower.contains("music")) {
                    val q = text.replaceFirst(Regex("(?i)^(play|listen to)\\s+"), "").replace(Regex("(?i)\\s+music$"), "").trim()
                    BitChordLibrary.connect(context)
                    BitChordLibrary.search(q)
                    onMusic()
                } else onNavigation(text)
            }
            override fun onError(error: Int) { listening = false; note = if (!available) "Speech recognition is unavailable on this device" else "Couldn't hear that. Try again." }
            override fun onReadyForSpeech(params: Bundle?) { note = null }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { listening = false }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        onDispose { recognizer.destroy() }
    }
    Column(Modifier.width(120.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Btn(if (listening) "Listening…" else "Voice search", Modifier.fillMaxWidth(), height = 44.dp) {
            if (!available) note = "Speech recognition is unavailable on this device"
            else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) note = "Microphone permission is required"
            else {
                listening = true
                recognizer?.startListening(IntentFactory.voice())
            }
        }
        note?.let { T(it, 12, C.dim) }
    }
}

private object IntentFactory {
    fun voice() = RecognizerIntentBuilder.intent()
}

private object RecognizerIntentBuilder {
    fun intent() = android.content.Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PROMPT, "Where should we go?")
    }
}

@Composable
fun GasSuggestion(s: AppSettings, modifier: Modifier = Modifier) {
    val fix by DriveState.fix.collectAsStateWithLifecycle()
    val range = VehicleMath.rangeMiles(s, com.driveos.data.TripsRepo.totalMiles)
    val low = s.showRange && s.lowFuelAlert && s.fillTotal >= 0f && range < 40
    var station by remember { mutableStateOf<Place?>(null) }
    LaunchedEffect(low, fix?.lat?.times(100)?.toInt(), fix?.lon?.times(100)?.toInt()) {
        if (low) station = withContext(Dispatchers.IO) { CarFeaturesRepo.nearestGas() } else station = null
    }
    if (low && station != null) {
        Column(modifier.padding(start = 16.dp, bottom = 8.dp).width(276.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            T("Low fuel", 13, C.amber, weight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Btn("Navigate to ${station!!.name}", Modifier.fillMaxWidth(), background = Color(0x333E8BFF)) {
                NavRepo.start(station!!)
            }
        }
    }
}

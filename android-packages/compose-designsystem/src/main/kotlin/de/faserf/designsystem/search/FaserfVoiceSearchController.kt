// SPDX-License-Identifier: MIT
package de.faserf.designsystem.search

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

@Stable
data class FaserfVoiceSearchState(
    val listening: Boolean = false,
    val partialText: String = "",
    val rmsDb: Float = 0f,
    val errorMessage: String? = null,
)

@Stable
class FaserfVoiceSearchController internal constructor(
    private val launchBlock: () -> Unit,
    private val stopBlock: () -> Unit,
    private val stateProvider: () -> FaserfVoiceSearchState,
    private val clearErrorBlock: () -> Unit,
) {
    val state: FaserfVoiceSearchState get() = stateProvider()
    fun startListening() = launchBlock()
    fun stopListening() = stopBlock()
    fun clearError() = clearErrorBlock()
}

/**
 * Centralized native Android Voice Search controller for TV and Phone (no Hub STT fallback):
 * 1. Uses in-app [SpeechRecognizer] with live partial transcripts & RMS waveform level when available.
 * 2. Automatically falls back to [RecognizerIntent.ACTION_RECOGNIZE_SPEECH] if permission is denied,
 *    the ROM lacks a bound recognition service, or the recognizer returns a transient error.
 */
@Composable
fun rememberFaserfVoiceSearchController(
    german: Boolean,
    onResult: (String) -> Unit,
    onPartial: ((String) -> Unit)? = null,
): FaserfVoiceSearchController {
    val context = LocalContext.current
    val latestOnResult by rememberUpdatedState(onResult)
    val latestOnPartial by rememberUpdatedState(onPartial)

    var listening by remember { mutableStateOf(false) }
    var partialText by remember { mutableStateOf("") }
    var rmsDb by remember { mutableFloatStateOf(0f) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    val configuration = LocalConfiguration.current
    val localeTag = remember(german, configuration) {
        if (german) "de-DE" else configuration.locales[0]?.toLanguageTag().orEmpty().ifBlank { "en-US" }
    }

    val intentFallbackLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        listening = false
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty().trim()
            if (spoken.isNotBlank()) {
                partialText = spoken
                latestOnResult(spoken)
            }
        }
    }

    fun launchSystemIntentFallback() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, if (german) "Sprich jetzt…" else "Speak now…")
        }
        runCatching { intentFallbackLauncher.launch(intent) }.onFailure {
            listening = false
            errorMessage = if (german) "Spracheingabe auf diesem Gerät nicht verfügbar" else "Voice input unavailable on this device"
        }
    }

    fun destroyRecognizer() {
        runCatching {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    fun startInAppRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            launchSystemIntentFallback()
            return
        }
        destroyRecognizer()
        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        if (sr == null) {
            launchSystemIntentFallback()
            return
        }
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                listening = true
                errorMessage = null
                partialText = ""
            }
            override fun onBeginningOfSpeech() { listening = true }
            override fun onRmsChanged(v: Float) { rmsDb = v.coerceIn(0f, 12f) }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() { listening = false }
            override fun onError(error: Int) {
                listening = false
                destroyRecognizer()
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    -> errorMessage = if (german) "Nichts verstanden — erneut versuchen" else "Didn't catch that — try again"
                    SpeechRecognizer.ERROR_CLIENT,
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
                    -> launchSystemIntentFallback()
                    else -> errorMessage = if (german) "Spracherkennung fehlgeschlagen" else "Voice recognition failed"
                }
            }
            override fun onResults(results: Bundle?) {
                listening = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                destroyRecognizer()
                if (spoken.isNotBlank()) {
                    partialText = spoken
                    latestOnResult(spoken)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                if (p.isNotBlank()) {
                    partialText = p
                    latestOnPartial?.invoke(p)
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        errorMessage = null
        listening = true
        runCatching { sr.startListening(intent) }.onFailure {
            destroyRecognizer()
            launchSystemIntentFallback()
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startInAppRecognizer() else launchSystemIntentFallback()
    }

    DisposableEffect(Unit) {
        onDispose { destroyRecognizer() }
    }

    return remember(german, context) {
        FaserfVoiceSearchController(
            launchBlock = {
                if (listening) {
                    listening = false
                    destroyRecognizer()
                    return@FaserfVoiceSearchController
                }
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (granted) startInAppRecognizer()
                else permLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            stopBlock = {
                listening = false
                destroyRecognizer()
            },
            stateProvider = {
                FaserfVoiceSearchState(
                    listening = listening,
                    partialText = partialText,
                    rmsDb = rmsDb,
                    errorMessage = errorMessage,
                )
            },
            clearErrorBlock = { errorMessage = null },
        )
    }
}

/** Google-TV-grade live voice listening overlay with animated waveform bars and partial transcript. */
@Composable
fun FaserfVoiceListeningOverlay(
    state: FaserfVoiceSearchState,
    accent: Color,
    german: Boolean,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.listening) return
    val pulse = rememberInfiniteTransition(label = "voicePulse")
    val ringScale by pulse.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(tween(720), RepeatMode.Reverse),
        label = "voiceRing",
    )
    val ampNorm = (state.rmsDb / 10f).coerceIn(0.15f, 1.0f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xD8050912))
            .clickable(onClick = onStop),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF0F172A))
                .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(28.dp))
                .padding(horizontal = 36.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(92.dp)) {
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .scale(ringScale + ampNorm * 0.16f)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.24f)),
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(accent),
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, tint = Color(0xFF070C18), modifier = Modifier.size(30.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(0.5f, 0.85f, 1.0f, 0.85f, 0.5f).forEach { mult ->
                    Box(
                        modifier = Modifier
                            .width(5.dp)
                            .height((8f + 24f * ampNorm * mult).dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(accent),
                    )
                }
            }
            Text(
                text = state.partialText.ifBlank { if (german) "Höre zu…" else "Listening…" },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center,
                fontSize = 18.sp,
            )
            Text(
                text = if (german) "Zum Abbrechen tippen oder Zurück drücken" else "Tap or press Back to cancel",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.60f),
            )
        }
    }
}

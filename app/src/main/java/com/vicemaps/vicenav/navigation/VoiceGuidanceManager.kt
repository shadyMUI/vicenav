package com.vicemaps.vicenav.navigation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.vicemaps.vicenav.config.VoiceGuidanceMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Italian TextToSpeech manager with proper navigation AudioFocus ducking. What to say and when is
 * decided by [VoicePromptPlanner]. Completely decoupled from Compose so it can be shared with
 * Android Auto.
 */
class VoiceGuidanceManager(
    context: Context,
    private val clockMillis: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val utteranceCounter = AtomicInteger(0)

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(audioAttributes)
        .setAcceptsDelayedFocusGain(false)
        .setOnAudioFocusChangeListener { /* transient guidance prompt */ }
        .build()

    @Volatile
    private var ready = false

    @Volatile
    private var mode: VoiceGuidanceMode = VoiceGuidanceMode.FULL_VOICE

    /** Loudness of the voice relative to the media stream, 0..1. */
    @Volatile
    private var volume: Float = 1f

    private val _unavailable = MutableStateFlow(false)

    /** True when the phone has no working text-to-speech engine, so guidance cannot be spoken. */
    val unavailable: StateFlow<Boolean> = _unavailable.asStateFlow()

    private val planner = VoicePromptPlanner()
    private val pendingUtterances = PendingUtterances()
    private var lastRerouteAnnounceAtMillis: Long? = null

    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            configureLanguage()
            ready = true
        } else {
            _unavailable.value = true
        }
    }

    init {
        tts.setAudioAttributes(audioAttributes)
        tts.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) = onUtteranceEnded(utteranceId)

                override fun onStop(utteranceId: String?, interrupted: Boolean) = onUtteranceEnded(utteranceId)

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = onUtteranceEnded(utteranceId)

                override fun onError(utteranceId: String?, errorCode: Int) = onUtteranceEnded(utteranceId)
            },
        )
    }

    /** Re-applies the app language to the voice after it changes in the settings. */
    fun refreshLanguage() {
        if (ready) runCatching { configureLanguage() }
    }

    private fun configureLanguage() {
        val italianResult = tts.setLanguage(com.vicemaps.vicenav.i18n.L10n.locale)
        if (italianResult == TextToSpeech.LANG_MISSING_DATA ||
            italianResult == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            tts.setLanguage(Locale.getDefault())
        }
    }

    fun setVoiceMode(newMode: VoiceGuidanceMode) {
        mode = newMode
        if (newMode == VoiceGuidanceMode.MUTED) {
            stop()
        }
    }

    /** Voice loudness from 0 (silent) to 1 (same as the media volume), from the next sentence on. */
    fun setVolume(newVolume: Float) {
        volume = newVolume.coerceIn(0f, 1f)
    }

    /** Clears spoken prompt history when a new route starts or replaces the active one. */
    fun resetForNewRoute() = planner.reset()

    /** Evaluates speed-aware distance thresholds and speaks at most once per `(stepIndex, threshold)`. */
    fun onNavigationUpdate(update: NavigationUpdate, speedKmh: Float) {
        val prompt = planner.next(update, speedKmh, mode) ?: return
        if (speak(prompt.text)) planner.onSpoken(prompt)
    }

    /** Speaks "Ricalcolo del percorso" at most once per [REROUTE_ANNOUNCE_COOLDOWN_MILLIS]. */
    fun announceReroute() {
        if (mode == VoiceGuidanceMode.MUTED) return
        val now = clockMillis()
        val last = lastRerouteAnnounceAtMillis
        if (last != null && now - last < REROUTE_ANNOUNCE_COOLDOWN_MILLIS) return
        if (speak(ItalianManeuverFormatter.formatRerouteAnnouncement())) {
            lastRerouteAnnounceAtMillis = now
        }
    }

    /**
     * Safety alerts (speed camera, faster route): spoken in full voice and alerts-only modes,
     * queued after any instruction already being read, and read again if one cuts them.
     */
    fun announceAlert(text: String) {
        if (mode == VoiceGuidanceMode.MUTED) return
        speak(text, isAlert = true)
    }

    private var toneGenerator: ToneGenerator? = null

    /** Short double beep when driving over the limit (silent in MUTED mode). */
    fun playWarningTone() {
        if (mode == VoiceGuidanceMode.MUTED) return
        runCatching {
            val generator = toneGenerator ?: ToneGenerator(AudioManager.STREAM_MUSIC, WARNING_TONE_VOLUME).also { toneGenerator = it }
            generator.startTone(ToneGenerator.TONE_PROP_BEEP2, WARNING_TONE_MILLIS)
        }
    }

    fun stop() {
        pendingUtterances.clear()
        runCatching { tts.stop() }
        abandonAudioFocus()
    }

    fun shutdown() {
        stop()
        ready = false
        runCatching { tts.shutdown() }
        runCatching { toneGenerator?.release() }
        toneGenerator = null
    }

    /** Instructions replace what is being read; alerts wait for their turn. */
    private fun speak(text: String, isAlert: Boolean = false): Boolean {
        if (!ready || text.isBlank()) return false
        val now = clockMillis()
        if (isAlert) return enqueue(text, TextToSpeech.QUEUE_ADD, isAlert = true, createdAtMillis = now)
        val interrupted = pendingUtterances.flush(now)
        val spoken = enqueue(text, TextToSpeech.QUEUE_FLUSH, isAlert = false, createdAtMillis = now)
        if (spoken) {
            interrupted.forEach { alert ->
                enqueue(alert.text, TextToSpeech.QUEUE_ADD, isAlert = true, createdAtMillis = alert.createdAtMillis)
            }
        }
        return spoken
    }

    private fun enqueue(text: String, queue: Int, isAlert: Boolean, createdAtMillis: Long): Boolean {
        val id = "vicenav-${utteranceCounter.incrementAndGet()}"
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume) }
        // Registered first, so an utterance ending right now does not release the audio focus.
        pendingUtterances.add(id, text, isAlert, createdAtMillis)
        val accepted = audioManager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_FAILED &&
            tts.speak(text, queue, params, id) == TextToSpeech.SUCCESS
        if (!accepted) onUtteranceEnded(id)
        return accepted
    }

    /** Lets other audio return to full volume once nothing else is waiting to be read. */
    private fun onUtteranceEnded(utteranceId: String?) {
        if (utteranceId != null && pendingUtterances.remove(utteranceId)) abandonAudioFocus()
    }

    private fun abandonAudioFocus() {
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
    }

    private companion object {
        const val WARNING_TONE_VOLUME = 85
        const val WARNING_TONE_MILLIS = 450
        const val REROUTE_ANNOUNCE_COOLDOWN_MILLIS = 60_000L
    }
}

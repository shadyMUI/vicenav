package com.vicemaps.vicenav.navigation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.vicemaps.vicenav.config.VoiceGuidanceMode
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Italian TextToSpeech manager with proper navigation AudioFocus ducking and anti-spam threshold
 * tracking. Completely decoupled from Compose so it can be shared with Android Auto.
 */
class VoiceGuidanceManager(context: Context) {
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

    private val spokenKeys = HashSet<Pair<Int, Int>>()
    private var announcedArrival = false

    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            configureLanguage()
            ready = true
        }
    }

    init {
        tts.setAudioAttributes(audioAttributes)
        tts.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    abandonAudioFocus()
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    abandonAudioFocus()
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    abandonAudioFocus()
                }
            },
        )
    }

    private fun configureLanguage() {
        val italianResult = tts.setLanguage(Locale.ITALIAN)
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

    /** Clears spoken prompt history when a new route starts or replaces the active one. */
    fun resetForNewRoute() {
        spokenKeys.clear()
        announcedArrival = false
    }

    /** Evaluates distance thresholds and speaks at most once per `(stepIndex, threshold)`. */
    fun onNavigationUpdate(update: NavigationUpdate, speedKmh: Float) {
        val currentMode = mode
        if (currentMode == VoiceGuidanceMode.MUTED) return

        if (update.arrived) {
            if (!announcedArrival) {
                announcedArrival = true
                speak(ItalianManeuverFormatter.formatTtsAnnouncement(update.currentStep, thresholdMeters = null))
            }
            return
        }

        val step = update.currentStep
        val stepIndex = update.currentStepIndex
        val dist = update.distanceToNextManeuverMeters
        val stepLen = update.approachDistanceMeters

        // Threshold 50m (imminent turn): spoken in FULL_VOICE and ALERTS_ONLY.
        if (dist <= THRESHOLD_50_TRIGGER_METERS && markSpoken(stepIndex, THRESHOLD_50)) {
            val isArrive = step.maneuverType.equals("arrive", ignoreCase = true)
            if (!isArrive) {
                speak(ItalianManeuverFormatter.formatTtsAnnouncement(step, thresholdMeters = THRESHOLD_50))
            }
            return
        }

        if (currentMode != VoiceGuidanceMode.FULL_VOICE) return

        // Threshold 200m: only when the step itself is longer than 260m.
        if (dist in THRESHOLD_200_MIN_METERS..THRESHOLD_200_MAX_METERS &&
            stepLen > STEP_MIN_FOR_200_METERS &&
            markSpoken(stepIndex, THRESHOLD_200)
        ) {
            speak(ItalianManeuverFormatter.formatTtsAnnouncement(step, thresholdMeters = THRESHOLD_200))
            return
        }

        // Threshold 500m: only on longer segments (> 650m) or higher speed (> 55 km/h).
        if (dist in THRESHOLD_500_MIN_METERS..THRESHOLD_500_MAX_METERS &&
            (stepLen > STEP_MIN_FOR_500_METERS || speedKmh > SPEED_MIN_FOR_500_KMH) &&
            markSpoken(stepIndex, THRESHOLD_500)
        ) {
            speak(ItalianManeuverFormatter.formatTtsAnnouncement(step, thresholdMeters = THRESHOLD_500))
        }
    }

    fun announceReroute() {
        if (mode == VoiceGuidanceMode.MUTED) return
        speak(ItalianManeuverFormatter.formatRerouteAnnouncement())
    }

    fun stop() {
        runCatching { tts.stop() }
        abandonAudioFocus()
    }

    fun shutdown() {
        stop()
        ready = false
        runCatching { tts.shutdown() }
    }

    private fun markSpoken(stepIndex: Int, threshold: Int): Boolean =
        spokenKeys.add(stepIndex to threshold)

    private fun speak(text: String) {
        if (!ready || text.isBlank()) return
        val focusResult = audioManager.requestAudioFocus(focusRequest)
        if (focusResult == AudioManager.AUDIOFOCUS_REQUEST_FAILED) return
        val id = "vicenav-${utteranceCounter.incrementAndGet()}"
        val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        if (result != TextToSpeech.SUCCESS) {
            abandonAudioFocus()
        }
    }

    private fun abandonAudioFocus() {
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
    }

    private companion object {
        const val THRESHOLD_500 = 500
        const val THRESHOLD_200 = 200
        const val THRESHOLD_50 = 50

        const val THRESHOLD_500_MIN_METERS = 380.0
        const val THRESHOLD_500_MAX_METERS = 560.0
        const val STEP_MIN_FOR_500_METERS = 650.0
        const val SPEED_MIN_FOR_500_KMH = 55f

        const val THRESHOLD_200_MIN_METERS = 130.0
        const val THRESHOLD_200_MAX_METERS = 240.0
        const val STEP_MIN_FOR_200_METERS = 260.0

        const val THRESHOLD_50_TRIGGER_METERS = 65.0
    }
}

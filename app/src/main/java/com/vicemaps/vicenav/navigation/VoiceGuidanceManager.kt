package com.vicemaps.vicenav.navigation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.vicemaps.vicenav.config.VoiceGuidanceMode
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/**
 * Italian TextToSpeech manager with proper navigation AudioFocus ducking, speed-aware distance
 * thresholds and anti-spam tracking. Completely decoupled from Compose so it can be shared with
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

    private val spokenKeys = HashSet<Pair<Int, Int>>()
    private var announcedArrival = false
    private var lastRerouteAnnounceAtMillis: Long? = null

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

    /** Clears spoken prompt history when a new route starts or replaces the active one. */
    fun resetForNewRoute() {
        spokenKeys.clear()
        announcedArrival = false
    }

    /** Evaluates speed-aware distance thresholds and speaks at most once per `(stepIndex, threshold)`. */
    fun onNavigationUpdate(update: NavigationUpdate, speedKmh: Float) {
        val currentMode = mode
        if (currentMode == VoiceGuidanceMode.MUTED) return

        if (update.arrived) {
            if (!announcedArrival) {
                val text = ItalianManeuverFormatter.formatTtsAnnouncement(update.currentStep, thresholdMeters = null)
                if (speak(text)) {
                    announcedArrival = true
                }
            }
            return
        }

        val step = update.currentStep
        val stepIndex = update.currentStepIndex
        val dist = update.distanceToNextManeuverMeters
        val stepLen = update.approachDistanceMeters
        val speedMs = (speedKmh.coerceAtLeast(0f) / 3.6)

        // Imminent turn: time-based lead (~6.5 s at speed, min 65 m, max 240 m).
        val imminentTrigger = max(THRESHOLD_50_TRIGGER_METERS, speedMs * IMMINENT_LEAD_SECONDS)
            .coerceAtMost(IMMINENT_MAX_METERS)
        if (dist <= imminentTrigger && !isSpoken(stepIndex, THRESHOLD_50)) {
            val isArrive = step.maneuverType.equals("arrive", ignoreCase = true)
            if (isArrive) {
                markSpoken(stepIndex, THRESHOLD_50)
            } else {
                val spokenDist = if (dist >= IMMINENT_SPEAK_DISTANCE_MIN_METERS) dist else null
                val text = ItalianManeuverFormatter.formatTtsAnnouncement(
                    step = step,
                    thresholdMeters = THRESHOLD_50,
                    spokenDistanceMeters = spokenDist,
                )
                if (speak(text)) markSpoken(stepIndex, THRESHOLD_50)
            }
            return
        }

        if (currentMode != VoiceGuidanceMode.FULL_VOICE) return

        // ~200 m warning: only when the approach segment is longer than 260 m.
        if (dist in THRESHOLD_200_MIN_METERS..THRESHOLD_200_MAX_METERS &&
            stepLen > STEP_MIN_FOR_200_METERS &&
            !isSpoken(stepIndex, THRESHOLD_200)
        ) {
            val text = ItalianManeuverFormatter.formatTtsAnnouncement(
                step = step,
                thresholdMeters = THRESHOLD_200,
                spokenDistanceMeters = dist,
            )
            if (speak(text)) markSpoken(stepIndex, THRESHOLD_200)
            return
        }

        // ~500 m warning: longer segments (> 650 m) or faster roads (> 55 km/h).
        if (dist in THRESHOLD_500_MIN_METERS..THRESHOLD_500_MAX_METERS &&
            (stepLen > STEP_MIN_FOR_500_METERS || speedKmh > SPEED_MIN_FOR_500_KMH) &&
            !isSpoken(stepIndex, THRESHOLD_500)
        ) {
            val text = ItalianManeuverFormatter.formatTtsAnnouncement(
                step = step,
                thresholdMeters = THRESHOLD_500,
                spokenDistanceMeters = dist,
            )
            if (speak(text)) markSpoken(stepIndex, THRESHOLD_500)
            return
        }

        // ~1 km warning: fast roads or long approaches.
        if (dist in THRESHOLD_1000_MIN_METERS..THRESHOLD_1000_MAX_METERS &&
            (stepLen > STEP_MIN_FOR_1000_METERS || speedKmh >= SPEED_MIN_FOR_1000_KMH) &&
            !isSpoken(stepIndex, THRESHOLD_1000)
        ) {
            val text = ItalianManeuverFormatter.formatTtsAnnouncement(
                step = step,
                thresholdMeters = THRESHOLD_1000,
                spokenDistanceMeters = dist,
            )
            if (speak(text)) markSpoken(stepIndex, THRESHOLD_1000)
            return
        }

        // ~2 km warning: motorway speed on long approaches.
        if (dist in THRESHOLD_2000_MIN_METERS..THRESHOLD_2000_MAX_METERS &&
            stepLen > STEP_MIN_FOR_2000_METERS &&
            speedKmh >= SPEED_MIN_FOR_2000_KMH &&
            !isSpoken(stepIndex, THRESHOLD_2000)
        ) {
            val text = ItalianManeuverFormatter.formatTtsAnnouncement(
                step = step,
                thresholdMeters = THRESHOLD_2000,
                spokenDistanceMeters = dist,
            )
            if (speak(text)) markSpoken(stepIndex, THRESHOLD_2000)
            return
        }

        // Long straight reassurance when entering a stretch >= 2,5 km.
        val type = step.maneuverType.lowercase(Locale.ROOT)
        if (dist >= THRESHOLD_CONTINUE_MIN_METERS &&
            type !in NON_CONTINUE_TYPES &&
            !isSpoken(stepIndex, THRESHOLD_CONTINUE)
        ) {
            val text = ItalianManeuverFormatter.formatContinueAnnouncement(dist, step.displayRoad)
            if (speak(text)) markSpoken(stepIndex, THRESHOLD_CONTINUE)
        }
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
     * queued after any instruction already being read.
     */
    fun announceAlert(text: String) {
        if (mode == VoiceGuidanceMode.MUTED) return
        speak(text, queue = TextToSpeech.QUEUE_ADD)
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

    private fun isSpoken(stepIndex: Int, threshold: Int): Boolean =
        (stepIndex to threshold) in spokenKeys

    private fun markSpoken(stepIndex: Int, threshold: Int) {
        spokenKeys.add(stepIndex to threshold)
    }

    private fun speak(text: String, queue: Int = TextToSpeech.QUEUE_FLUSH): Boolean {
        if (!ready || text.isBlank()) return false
        val focusResult = audioManager.requestAudioFocus(focusRequest)
        if (focusResult == AudioManager.AUDIOFOCUS_REQUEST_FAILED) return false
        val id = "vicenav-${utteranceCounter.incrementAndGet()}"
        val result = tts.speak(text, queue, null, id)
        if (result != TextToSpeech.SUCCESS) {
            abandonAudioFocus()
            return false
        }
        return true
    }

    private fun abandonAudioFocus() {
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
    }

    private companion object {
        const val WARNING_TONE_VOLUME = 85
        const val WARNING_TONE_MILLIS = 450
        const val THRESHOLD_CONTINUE = 10_000
        const val THRESHOLD_2000 = 2000
        const val THRESHOLD_1000 = 1000
        const val THRESHOLD_500 = 500
        const val THRESHOLD_200 = 200
        const val THRESHOLD_50 = 50

        const val THRESHOLD_CONTINUE_MIN_METERS = 2_500.0
        val NON_CONTINUE_TYPES = setOf("arrive", "waypoint", "transit", "walk")

        const val THRESHOLD_2000_MIN_METERS = 1750.0
        const val THRESHOLD_2000_MAX_METERS = 2200.0
        const val STEP_MIN_FOR_2000_METERS = 2400.0
        const val SPEED_MIN_FOR_2000_KMH = 80f

        const val THRESHOLD_1000_MIN_METERS = 850.0
        const val THRESHOLD_1000_MAX_METERS = 1150.0
        const val STEP_MIN_FOR_1000_METERS = 1300.0
        const val SPEED_MIN_FOR_1000_KMH = 70f

        const val THRESHOLD_500_MIN_METERS = 380.0
        const val THRESHOLD_500_MAX_METERS = 580.0
        const val STEP_MIN_FOR_500_METERS = 650.0
        const val SPEED_MIN_FOR_500_KMH = 55f

        const val THRESHOLD_200_MIN_METERS = 130.0
        const val THRESHOLD_200_MAX_METERS = 260.0
        const val STEP_MIN_FOR_200_METERS = 260.0

        const val THRESHOLD_50_TRIGGER_METERS = 65.0
        const val IMMINENT_LEAD_SECONDS = 6.5
        const val IMMINENT_MAX_METERS = 240.0
        const val IMMINENT_SPEAK_DISTANCE_MIN_METERS = 120.0

        const val REROUTE_ANNOUNCE_COOLDOWN_MILLIS = 60_000L
    }
}

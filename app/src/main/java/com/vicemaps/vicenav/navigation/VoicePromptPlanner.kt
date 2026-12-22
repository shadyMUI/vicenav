package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.config.VoiceGuidanceMode
import java.util.Locale
import kotlin.math.max

/**
 * Sentence to read now. [key] is the `(stepIndex, threshold)` it answers; report it back with
 * [VoicePromptPlanner.onSpoken] once the voice has accepted the text.
 */
internal data class VoicePrompt(val text: String, val key: Pair<Int, Int>)

/**
 * Pure decision logic of [VoiceGuidanceManager]: which guidance sentence is due for a navigation
 * update, using speed-aware distance thresholds. Each `(stepIndex, threshold)` is spoken at most
 * once, and speaking a threshold also consumes the farther ones of the same maneuver.
 */
internal class VoicePromptPlanner {
    private val spokenKeys = HashSet<Pair<Int, Int>>()
    private var announcedArrival = false

    /** Clears spoken prompt history when a new route starts or replaces the active one. */
    fun reset() {
        spokenKeys.clear()
        announcedArrival = false
    }

    /** Marks [prompt] as spoken, so it is not repeated. */
    fun onSpoken(prompt: VoicePrompt) {
        val (stepIndex, threshold) = prompt.key
        if (threshold == ARRIVAL) announcedArrival = true else markSpoken(stepIndex, threshold)
    }

    /** The sentence due now, or null. Until [onSpoken] is called the same prompt stays due. */
    fun next(update: NavigationUpdate, speedKmh: Float, mode: VoiceGuidanceMode): VoicePrompt? {
        if (mode == VoiceGuidanceMode.MUTED) return null

        if (update.arrived) {
            if (announcedArrival) return null
            return VoicePrompt(
                ItalianManeuverFormatter.formatTtsAnnouncement(update.currentStep, thresholdMeters = null),
                update.currentStepIndex to ARRIVAL,
            )
        }

        val step = update.currentStep
        val stepIndex = update.currentStepIndex
        val dist = update.distanceToNextManeuverMeters
        val stepLen = update.approachDistanceMeters
        val speedMs = (speedKmh.coerceAtLeast(0f) / 3.6)
        val type = step.maneuverType.lowercase(Locale.ROOT)
        val isWaypoint = type == "waypoint"

        // "You have reached your stop" only at the stop itself. The step advances a few meters
        // after it, so the distance grows with speed or it could fall between two fixes.
        if (isWaypoint && dist <= max(REACHED_MIN_METERS, speedMs * REACHED_LEAD_SECONDS)) {
            if (isSpoken(stepIndex, THRESHOLD_REACHED)) return null
            return VoicePrompt(
                ItalianManeuverFormatter.formatTtsAnnouncement(step, thresholdMeters = null),
                stepIndex to THRESHOLD_REACHED,
            )
        }

        // Imminent turn: time-based lead (~6.5 s at speed, min 65 m, max 240 m).
        val imminentTrigger = max(THRESHOLD_50_TRIGGER_METERS, speedMs * IMMINENT_LEAD_SECONDS)
            .coerceAtMost(IMMINENT_MAX_METERS)
        if (dist <= imminentTrigger && !isSpoken(stepIndex, THRESHOLD_50)) {
            if (type == "arrive") {
                markSpoken(stepIndex, THRESHOLD_50)
                return null
            }
            val spokenDist = if (isWaypoint || dist >= IMMINENT_SPEAK_DISTANCE_MIN_METERS) dist else null
            return prompt(update, THRESHOLD_50, spokenDist)
        }

        if (mode != VoiceGuidanceMode.FULL_VOICE) return null

        // ~200 m warning: only when the approach segment is longer than 260 m, and not when the
        // imminent prompt (which also says the distance) would cut it a few seconds later.
        if (dist in THRESHOLD_200_MIN_METERS..THRESHOLD_200_MAX_METERS &&
            stepLen > STEP_MIN_FOR_200_METERS &&
            dist - imminentTrigger >= speedMs * PROMPT_SPACING_SECONDS &&
            !isSpoken(stepIndex, THRESHOLD_200)
        ) {
            return prompt(update, THRESHOLD_200, dist)
        }

        // ~500 m warning: longer segments (> 650 m) or faster roads (> 55 km/h).
        if (dist in THRESHOLD_500_MIN_METERS..THRESHOLD_500_MAX_METERS &&
            (stepLen > STEP_MIN_FOR_500_METERS || speedKmh > SPEED_MIN_FOR_500_KMH) &&
            !isSpoken(stepIndex, THRESHOLD_500)
        ) {
            return prompt(update, THRESHOLD_500, dist)
        }

        // ~1 km warning: fast roads or long approaches.
        if (dist in THRESHOLD_1000_MIN_METERS..THRESHOLD_1000_MAX_METERS &&
            (stepLen > STEP_MIN_FOR_1000_METERS || speedKmh >= SPEED_MIN_FOR_1000_KMH) &&
            !isSpoken(stepIndex, THRESHOLD_1000)
        ) {
            return prompt(update, THRESHOLD_1000, dist)
        }

        // ~2 km warning: motorway speed on long approaches.
        if (dist in THRESHOLD_2000_MIN_METERS..THRESHOLD_2000_MAX_METERS &&
            stepLen > STEP_MIN_FOR_2000_METERS &&
            speedKmh >= SPEED_MIN_FOR_2000_KMH &&
            !isSpoken(stepIndex, THRESHOLD_2000)
        ) {
            return prompt(update, THRESHOLD_2000, dist)
        }

        // Long straight reassurance when entering a stretch >= 2,5 km, on the road being driven.
        if (dist >= THRESHOLD_CONTINUE_MIN_METERS &&
            type !in NON_CONTINUE_TYPES &&
            !isSpoken(stepIndex, THRESHOLD_CONTINUE)
        ) {
            return VoicePrompt(
                ItalianManeuverFormatter.formatContinueAnnouncement(dist, update.currentRoad),
                stepIndex to THRESHOLD_CONTINUE,
            )
        }
        return null
    }

    private fun prompt(update: NavigationUpdate, threshold: Int, spokenDistanceMeters: Double?) = VoicePrompt(
        ItalianManeuverFormatter.formatTtsAnnouncement(
            step = update.currentStep,
            thresholdMeters = threshold,
            spokenDistanceMeters = spokenDistanceMeters,
        ),
        update.currentStepIndex to threshold,
    )

    private fun isSpoken(stepIndex: Int, threshold: Int): Boolean =
        (stepIndex to threshold) in spokenKeys

    /** Farther prompts for the same maneuver are out of date once a closer one is read. */
    private fun markSpoken(stepIndex: Int, threshold: Int) {
        ALL_THRESHOLDS.forEach { if (it >= threshold) spokenKeys.add(stepIndex to it) }
    }

    companion object {
        private const val ARRIVAL = -1
        const val THRESHOLD_REACHED = 0
        const val THRESHOLD_50 = 50
        const val THRESHOLD_200 = 200
        const val THRESHOLD_500 = 500
        const val THRESHOLD_1000 = 1000
        const val THRESHOLD_2000 = 2000
        const val THRESHOLD_CONTINUE = 10_000
        private val ALL_THRESHOLDS = intArrayOf(
            THRESHOLD_REACHED,
            THRESHOLD_50,
            THRESHOLD_200,
            THRESHOLD_500,
            THRESHOLD_1000,
            THRESHOLD_2000,
            THRESHOLD_CONTINUE,
        )

        private const val THRESHOLD_CONTINUE_MIN_METERS = 2_500.0
        private val NON_CONTINUE_TYPES = setOf("arrive", "waypoint", "transit", "walk")

        private const val THRESHOLD_2000_MIN_METERS = 1750.0
        private const val THRESHOLD_2000_MAX_METERS = 2200.0
        private const val STEP_MIN_FOR_2000_METERS = 2400.0
        private const val SPEED_MIN_FOR_2000_KMH = 80f

        private const val THRESHOLD_1000_MIN_METERS = 850.0
        private const val THRESHOLD_1000_MAX_METERS = 1150.0
        private const val STEP_MIN_FOR_1000_METERS = 1300.0
        private const val SPEED_MIN_FOR_1000_KMH = 70f

        private const val THRESHOLD_500_MIN_METERS = 380.0
        private const val THRESHOLD_500_MAX_METERS = 580.0
        private const val STEP_MIN_FOR_500_METERS = 650.0
        private const val SPEED_MIN_FOR_500_KMH = 55f

        private const val THRESHOLD_200_MIN_METERS = 130.0
        private const val THRESHOLD_200_MAX_METERS = 260.0
        private const val STEP_MIN_FOR_200_METERS = 260.0

        private const val THRESHOLD_50_TRIGGER_METERS = 65.0
        private const val IMMINENT_LEAD_SECONDS = 6.5
        private const val IMMINENT_MAX_METERS = 240.0
        private const val IMMINENT_SPEAK_DISTANCE_MIN_METERS = 120.0

        /** Time needed to read a prompt before the next one may start. */
        private const val PROMPT_SPACING_SECONDS = 5.0

        private const val REACHED_MIN_METERS = 20.0
        private const val REACHED_LEAD_SECONDS = 1.5
    }
}

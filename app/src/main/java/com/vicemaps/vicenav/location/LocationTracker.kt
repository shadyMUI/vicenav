package com.vicemaps.vicenav.location

import com.vicemaps.vicenav.core.model.VehicleState
import kotlinx.coroutines.flow.StateFlow

/**
 * Common contract for every position source. Implementations are independent from the UI so a
 * future Android Auto host can reuse them unchanged.
 */
interface LocationTracker {
    /** Latest smoothed fix, or `null` until the first fix is available. */
    val fixes: StateFlow<VehicleState?>

    /** `true` while the tracker is actively producing fixes. */
    val isRunning: StateFlow<Boolean>

    fun start()

    fun stop()
}

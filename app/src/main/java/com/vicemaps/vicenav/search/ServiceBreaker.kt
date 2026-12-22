package com.vicemaps.vicenav.search

/**
 * Remembers that a remote service should be left alone for [pauseMillis]. Uses the monotonic
 * clock, so a correction of the phone's date and time can neither extend nor cut the pause.
 */
internal class ServiceBreaker(
    pauseMillis: Long,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private val pauseNanos = pauseMillis * 1_000_000L

    /** `null` when never opened: `nanoTime` has an arbitrary origin, so 0 is not "long ago". */
    @Volatile
    private var openedAt: Long? = null

    val isOpen: Boolean
        get() {
            val since = openedAt ?: return false
            return nowNanos() - since < pauseNanos
        }

    fun open() {
        openedAt = nowNanos()
    }

    fun reset() {
        openedAt = null
    }
}

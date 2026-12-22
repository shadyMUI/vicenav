package com.vicemaps.vicenav.navigation

/** Safety alert cut by an instruction, to be read again after it. */
internal data class InterruptedAlert(val text: String, val createdAtMillis: Long)

/**
 * Utterances handed to the TextToSpeech engine and not finished yet. Audio focus is released only
 * when none is left, and alerts deleted by a flushing instruction can be queued again. Thread
 * safe: the engine reports progress on a binder thread.
 */
internal class PendingUtterances(private val maxAlertAgeMillis: Long = 5_000L) {
    private class Entry(val text: String, val isAlert: Boolean, val createdAtMillis: Long)

    private val entries = LinkedHashMap<String, Entry>()

    /** Call before handing the text to the engine, so its callbacks always find the id. */
    @Synchronized
    fun add(id: String, text: String, isAlert: Boolean, createdAtMillis: Long) {
        entries[id] = Entry(text, isAlert, createdAtMillis)
    }

    /** Utterance finished, stopped or failed; returns true when it was the last one pending. */
    @Synchronized
    fun remove(id: String): Boolean = entries.remove(id) != null && entries.isEmpty()

    /**
     * Forgets everything because the engine queue is being flushed, and returns the alerts lost
     * with it that are still recent enough to matter.
     */
    @Synchronized
    fun flush(nowMillis: Long): List<InterruptedAlert> {
        val alerts = entries.values
            .filter { it.isAlert && nowMillis - it.createdAtMillis <= maxAlertAgeMillis }
            .map { InterruptedAlert(it.text, it.createdAtMillis) }
        entries.clear()
        return alerts
    }

    /** Forgets everything (voice stopped or muted): nothing is read again. */
    @Synchronized
    fun clear() = entries.clear()
}

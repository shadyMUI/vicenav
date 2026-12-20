package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.i18n.L10n
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.util.Locale

/**
 * Open / closed state of a place at a given moment.
 *
 * @property isOpen true when the place is open now
 * @property minutesToChange minutes until it closes (when open) or opens (when closed); `null`
 *   when it never changes within a week (always open, or never open)
 * @property changeDayOffset days from today of the next change (0 = today, 1 = tomorrow...)
 * @property changeMinuteOfDay time of the next change, minutes after midnight
 */
data class OpeningStatus(
    val isOpen: Boolean,
    val minutesToChange: Int?,
    val changeDayOffset: Int = 0,
    val changeMinuteOfDay: Int = 0,
) {
    /** Short Italian label, e.g. "Aperto · chiude alle 23:00" or "Chiuso · apre lun alle 12:00". */
    val label: String
        get() {
            if (L10n.isEnglish) return englishLabel
            val time = String.format(Locale.ITALIAN, "%02d:%02d", changeMinuteOfDay / 60, changeMinuteOfDay % 60)
            val day = when (changeDayOffset) {
                0 -> ""
                1 -> "domani "
                else -> "${OpeningHours.DAY_SHORT_IT[(todayIndexHint + changeDayOffset) % 7]} "
            }
            return when {
                isOpen && minutesToChange == null -> "Aperto 24 ore su 24"
                isOpen -> "Aperto · chiude ${day}alle $time"
                minutesToChange == null -> "Chiuso"
                else -> "Chiuso · apre ${day}alle $time"
            }
        }

    private val englishLabel: String
        get() {
            val time = String.format(Locale.UK, "%02d:%02d", changeMinuteOfDay / 60, changeMinuteOfDay % 60)
            val day = when (changeDayOffset) {
                0 -> ""
                1 -> " tomorrow"
                else -> " ${OpeningHours.DAY_SHORT_EN[(todayIndexHint + changeDayOffset) % 7]}"
            }
            return when {
                isOpen && minutesToChange == null -> "Open 24 hours"
                isOpen -> "Open · closes$day at $time"
                minutesToChange == null -> "Closed"
                else -> "Closed · opens$day at $time"
            }
        }

    /** Day index (Mo = 0) of "today" when the status was computed, used for day names. */
    internal var todayIndexHint: Int = 0
}

/**
 * Parser for the common subset of the OpenStreetMap `opening_hours` syntax used by shops and
 * restaurants: weekday ranges and lists (`Mo-Fr`, `We-Mo`, `Sa,Su`), several time ranges per
 * day (`12:00-14:30,19:00-23:00`), ranges past midnight (`18:00-02:00`, `24:00`), `off` /
 * `closed`, `24/7`, `;` rules that replace earlier ones and `,` additional rules. Public
 * holiday rules (`PH off`) are ignored. Anything else (months, weeks, sunrise...) is reported
 * as unknown (`null`) rather than guessed.
 */
object OpeningHours {
    private const val MINUTES_PER_DAY = 1_440
    private const val MINUTES_PER_WEEK = 7 * MINUTES_PER_DAY
    private val DAYS = listOf("mo", "tu", "we", "th", "fr", "sa", "su")
    internal val DAY_SHORT_IT = listOf("lun", "mar", "mer", "gio", "ven", "sab", "dom")
    internal val DAY_SHORT_EN = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val dayToken = Regex("^(mo|tu|we|th|fr|sa|su|ph|sh)\\b", RegexOption.IGNORE_CASE)
    private val timeRange = Regex("^(\\d{1,2}):(\\d{2})\\s*-\\s*(\\d{1,2}):(\\d{2})$")

    private val cache = object : LinkedHashMap<String, Any>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?): Boolean = size > 500
    }
    private val UNKNOWN = Any()

    /** Weekly open/closed map (one flag per minute, Monday 00:00 first), or `null` if unsupported. */
    fun parse(raw: String?): BooleanArray? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        synchronized(cache) {
            cache[text]?.let { return if (it === UNKNOWN) null else it as BooleanArray }
        }
        val parsed = runCatching { parseUncached(text) }.getOrNull()
        synchronized(cache) { cache[text] = parsed ?: UNKNOWN }
        return parsed
    }

    /** Status at [now], or `null` when the hours are missing or not understood. */
    fun statusAt(raw: String?, now: LocalDateTime): OpeningStatus? {
        val week = parse(raw) ?: return null
        val today = now.dayOfWeek.value - 1
        val minute = today * MINUTES_PER_DAY + now.hour * 60 + now.minute
        val open = week[minute]
        var offset = 1
        while (offset < MINUTES_PER_WEEK && week[(minute + offset) % MINUTES_PER_WEEK] == open) offset++
        if (offset >= MINUTES_PER_WEEK) return OpeningStatus(open, null).also { it.todayIndexHint = today }
        val changeAt = minute + offset
        val dayOffset = changeAt / MINUTES_PER_DAY - today
        return OpeningStatus(
            isOpen = open,
            minutesToChange = offset,
            changeDayOffset = dayOffset,
            changeMinuteOfDay = changeAt % MINUTES_PER_DAY,
        ).also { it.todayIndexHint = today }
    }

    private fun parseUncached(text: String): BooleanArray? {
        val normalized = text.lowercase(Locale.ROOT).replace('–', '-').replace(Regex("\\s+"), " ")
        if (normalized == "24/7") return BooleanArray(MINUTES_PER_WEEK) { true }
        val ranges = Array(7) { mutableListOf<IntRange>() }
        var anyRule = false
        for (normalRule in normalized.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
            var first = true
            for (rule in splitAdditionalRules(normalRule)) {
                val applied = applyRule(rule, ranges, replace = first) ?: return null
                if (applied) anyRule = true
                first = false
            }
        }
        if (!anyRule) return null
        val week = BooleanArray(MINUTES_PER_WEEK)
        for (day in 0 until 7) {
            for (range in ranges[day]) {
                for (m in range) week[(day * MINUTES_PER_DAY + m) % MINUTES_PER_WEEK] = true
            }
        }
        return week
    }

    /** "Mo 10:00-12:00, Sa 09:00-13:00" → two rules; "Mo,We 10:00-12:00,14:00-16:00" stays one. */
    private fun splitAdditionalRules(rule: String): List<String> {
        val pieces = rule.split(',')
        val out = mutableListOf<String>()
        var current = StringBuilder()
        for (piece in pieces) {
            val trimmed = piece.trim()
            val currentHasTimes = current.contains(':') || current.contains("off") || current.contains("closed")
            if (current.isNotEmpty() && currentHasTimes && dayToken.containsMatchIn(trimmed) &&
                dayToken.find(trimmed)?.range?.first == 0
            ) {
                out.add(current.toString().trim())
                current = StringBuilder(trimmed)
            } else {
                if (current.isNotEmpty()) current.append(',')
                current.append(trimmed)
            }
        }
        if (current.isNotEmpty()) out.add(current.toString().trim())
        return out
    }

    /**
     * Applies one rule. Returns true when applied, false when skipped (holiday-only rule), and
     * `null` when the rule uses syntax this parser does not understand.
     */
    private fun applyRule(rule: String, ranges: Array<MutableList<IntRange>>, replace: Boolean): Boolean? {
        val (daySelector, timePart) = splitSelector(rule)
        val days: List<Int> = if (daySelector == null) {
            (0 until 7).toList()
        } else {
            parseDays(daySelector) ?: return null
        }
        if (daySelector != null && days.isEmpty()) return false // PH / SH only
        val times = timePart.trim()
        val dayRanges: List<IntRange> = when {
            times.isEmpty() || times == "open" -> listOf(0 until MINUTES_PER_DAY)
            times == "off" || times == "closed" -> emptyList()
            else -> times.split(',').map { parseTimeRange(it.trim()) ?: return null }
        }
        for (day in days) {
            if (replace) ranges[day].clear()
            ranges[day].addAll(dayRanges)
        }
        return true
    }

    private fun splitSelector(rule: String): Pair<String?, String> {
        if (dayToken.find(rule)?.range?.first != 0) return null to rule
        val space = rule.indexOf(' ')
        return if (space < 0) rule to "" else rule.substring(0, space) to rule.substring(space + 1)
    }

    /** "mo-fr,su" → [0..4, 6]; holidays are dropped; `null` for unsupported selectors. */
    private fun parseDays(selector: String): List<Int>? {
        val out = linkedSetOf<Int>()
        for (part in selector.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            if (part == "ph" || part == "sh") continue
            val bounds = part.split('-')
            if (bounds.size == 1) {
                out.add(DAYS.indexOf(bounds[0]).takeIf { it >= 0 } ?: return null)
            } else if (bounds.size == 2) {
                val from = DAYS.indexOf(bounds[0]).takeIf { it >= 0 } ?: return null
                val to = DAYS.indexOf(bounds[1]).takeIf { it >= 0 } ?: return null
                var d = from
                while (true) {
                    out.add(d)
                    if (d == to) break
                    d = (d + 1) % 7
                }
            } else {
                return null
            }
        }
        return out.toList()
    }

    /** "19:00-02:00" → 1140 until 1560 (past midnight continues on the next day). */
    private fun parseTimeRange(text: String): IntRange? {
        val match = timeRange.matchEntire(text) ?: return null
        val (h1, m1, h2, m2) = match.destructured
        val start = h1.toInt() * 60 + m1.toInt()
        var end = h2.toInt() * 60 + m2.toInt()
        if (start > MINUTES_PER_DAY || end > MINUTES_PER_DAY + 12 * 60) return null
        if (end <= start) end += MINUTES_PER_DAY
        return start until end
    }

    /** Monday-first day index for [day]. */
    fun dayIndex(day: DayOfWeek): Int = day.value - 1
}

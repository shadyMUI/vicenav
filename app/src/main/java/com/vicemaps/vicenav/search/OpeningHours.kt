package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.i18n.L10n
import java.time.DayOfWeek
import java.time.LocalDate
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
 * holiday rules (`PH off`, `Su,PH 10:00-13:00`) are applied on the Italian national holidays;
 * school holiday rules (`SH`) are ignored. Anything else (months, weeks, sunrise...) is reported
 * as unknown (`null`) rather than guessed.
 */
object OpeningHours {
    private const val MINUTES_PER_DAY = 1_440
    private const val MINUTES_PER_WEEK = 7 * MINUTES_PER_DAY

    /** Today plus a whole week, so the next change is found from any time of today. */
    private const val TIMELINE_DAYS = 8
    private val FIXED_HOLIDAYS = setOf(101, 106, 425, 501, 602, 815, 1101, 1208, 1225, 1226)
    private val DAYS = listOf("mo", "tu", "we", "th", "fr", "sa", "su")
    internal val DAY_SHORT_IT = listOf("lun", "mar", "mer", "gio", "ven", "sab", "dom")
    internal val DAY_SHORT_EN = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val dayToken = Regex("^(mo|tu|we|th|fr|sa|su|ph|sh)\\b", RegexOption.IGNORE_CASE)
    private val timeRange = Regex("^(\\d{1,2}):(\\d{2})\\s*-\\s*(\\d{1,2}):(\\d{2})$")

    private val cache = object : LinkedHashMap<String, Any>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?): Boolean = size > 500
    }
    private val UNKNOWN = Any()

    /** Opening ranges by weekday (Monday first) plus the public holiday rule, when there is one. */
    private class Rules {
        val ranges = Array(7) { mutableListOf<IntRange>() }

        /** Opening ranges on public holidays; `null` when no rule mentions them. */
        var holidayRanges: List<IntRange>? = null

        /** True when a holiday rule exists but uses syntax this parser does not understand. */
        var holidayUnknown = false
    }

    /** Date-independent parse result: the normal week and, separately, the holiday rule. */
    private class Schedule(val week: BooleanArray, val rules: Rules?)

    /** Weekly open/closed map (one flag per minute, Monday 00:00 first), or `null` if unsupported. */
    fun parse(raw: String?): BooleanArray? = schedule(raw)?.week

    private fun schedule(raw: String?): Schedule? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        synchronized(cache) {
            cache[text]?.let { return if (it === UNKNOWN) null else it as Schedule }
        }
        val parsed = runCatching { parseUncached(text) }.getOrNull()
        synchronized(cache) { cache[text] = parsed ?: UNKNOWN }
        return parsed
    }

    /** Status at [now], or `null` when the hours are missing or not understood. */
    fun statusAt(raw: String?, now: LocalDateTime): OpeningStatus? {
        val schedule = schedule(raw) ?: return null
        val today = now.dayOfWeek.value - 1
        val dayMinute = now.hour * 60 + now.minute
        val minute = today * MINUTES_PER_DAY + dayMinute
        val rules = schedule.rules
        val holidayDays = if (rules?.holidayRanges != null || rules?.holidayUnknown == true) {
            (0 until TIMELINE_DAYS).filter { isItalianHoliday(now.toLocalDate().plusDays(it.toLong())) }
        } else {
            emptyList()
        }
        val unknownFrom = if (rules?.holidayUnknown == true) holidayDays.firstOrNull() else null
        if (unknownFrom == 0) return null
        val timeline = if (rules != null && holidayDays.isNotEmpty()) buildTimeline(rules, now.toLocalDate()) else null
        fun openAt(offset: Int): Boolean =
            timeline?.get(dayMinute + offset) ?: schedule.week[(minute + offset) % MINUTES_PER_WEEK]

        val open = openAt(0)
        var offset = 1
        while (offset < MINUTES_PER_WEEK && openAt(offset) == open) offset++
        // The next change may fall on a holiday whose hours are not understood: do not guess.
        if (unknownFrom != null && dayMinute + offset >= unknownFrom * MINUTES_PER_DAY) return null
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

    /** Open flags per minute for [TIMELINE_DAYS] days from [today], with holidays replacing weekdays. */
    private fun buildTimeline(rules: Rules, today: LocalDate): BooleanArray {
        val out = BooleanArray(TIMELINE_DAYS * MINUTES_PER_DAY)
        // Starts from yesterday, whose late ranges can continue past midnight.
        for (day in -1 until TIMELINE_DAYS) {
            val date = today.plusDays(day.toLong())
            val holiday = rules.holidayRanges?.takeIf { isItalianHoliday(date) }
            for (range in holiday ?: rules.ranges[dayIndex(date.dayOfWeek)]) {
                for (m in range) {
                    val index = day * MINUTES_PER_DAY + m
                    if (index in out.indices) out[index] = true
                }
            }
        }
        return out
    }

    /** National public holidays in Italy, Easter Sunday and Monday included. */
    internal fun isItalianHoliday(date: LocalDate): Boolean {
        if (date.monthValue * 100 + date.dayOfMonth in FIXED_HOLIDAYS) return true
        // Saint Francis is a national holiday again since 2026.
        if (date.year >= 2026 && date.monthValue == 10 && date.dayOfMonth == 4) return true
        val easter = easterSunday(date.year)
        return date == easter || date == easter.plusDays(1)
    }

    /** Gregorian Easter (Meeus/Jones/Butcher algorithm). */
    private fun easterSunday(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val n = h + l - 7 * m + 114
        return LocalDate.of(year, n / 31, n % 31 + 1)
    }

    private fun parseUncached(text: String): Schedule? {
        val normalized = text.lowercase(Locale.ROOT).replace('–', '-').replace(Regex("\\s+"), " ")
        if (normalized == "24/7") return Schedule(BooleanArray(MINUTES_PER_WEEK) { true }, rules = null)
        val rules = Rules()
        var anyRule = false
        for (normalRule in normalized.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
            var first = true
            for (rule in splitAdditionalRules(normalRule)) {
                val applied = applyRule(rule, rules, replace = first) ?: return null
                if (applied) anyRule = true
                first = false
            }
        }
        if (!anyRule) return null
        val week = BooleanArray(MINUTES_PER_WEEK)
        for (day in 0 until 7) {
            for (range in rules.ranges[day]) {
                for (m in range) week[(day * MINUTES_PER_DAY + m) % MINUTES_PER_WEEK] = true
            }
        }
        return Schedule(week, rules)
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
     * Applies one rule. Returns true when it sets weekdays, false when it does not (PH / SH only;
     * the PH hours are kept apart, whatever the rule order, since "PH off" may come first), and
     * `null` when the rule uses syntax this parser does not understand.
     */
    private fun applyRule(rule: String, rules: Rules, replace: Boolean): Boolean? {
        val (daySelector, timePart) = splitSelector(rule)
        val days: List<Int> = if (daySelector == null) {
            (0 until 7).toList()
        } else {
            parseDays(daySelector) ?: return null
        }
        val holiday = daySelector != null && daySelector.split(',').any { it.trim() == "ph" }
        if (daySelector != null && days.isEmpty() && !holiday) return false // SH only
        val times = timePart.trim()
        val closes = times == "off" || times == "closed"
        val dayRanges: List<IntRange>? = when {
            times.isEmpty() || times == "open" -> listOf(0 until MINUTES_PER_DAY)
            closes -> emptyList()
            else -> times.split(',').map { parseTimeRange(it.trim()) }.let { parsed ->
                parsed.filterNotNull().takeIf { it.size == parsed.size }
            }
        }
        if (dayRanges == null) {
            if (!holiday || days.isNotEmpty()) return null
            rules.holidayUnknown = true
            return false
        }
        if (holiday) {
            val kept = if (replace || closes) emptyList() else rules.holidayRanges.orEmpty()
            rules.holidayRanges = kept + dayRanges
        }
        for (day in days) {
            // "Mo-Su 12:00-23:00, We off": closing a day also wins as an additional rule.
            if (replace || closes) rules.ranges[day].clear()
            rules.ranges[day].addAll(dayRanges)
        }
        return days.isNotEmpty()
    }

    private fun splitSelector(rule: String): Pair<String?, String> {
        if (dayToken.find(rule)?.range?.first != 0) return null to rule
        val space = rule.indexOf(' ')
        return if (space < 0) rule to "" else rule.substring(0, space) to rule.substring(space + 1)
    }

    /** "mo-fr,su" → [0..4, 6]; PH and SH are left out; `null` for unsupported selectors. */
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

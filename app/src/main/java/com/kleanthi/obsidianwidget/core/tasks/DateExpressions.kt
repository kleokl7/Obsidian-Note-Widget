package com.kleanthi.obsidianwidget.core.tasks

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters

internal data class DateRange(val start: LocalDate, val end: LocalDate)

/**
 * Dates and date ranges in query filters. Parsing is syntax-only and returns a function of
 * today's date, so relative dates are evaluated when the query runs.
 *
 * Covers the Tasks docs' forms; free-text dates are a subset of what the chrono library reads.
 */
internal object DateExpressions {
    private val iso = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")
    private val relRange = Regex("""^(last|this|next) (week|month|quarter|year)$""")
    private val isoWeek = Regex("""^(\d{4})-w(\d{2})$""")
    private val isoMonth = Regex("""^(\d{4})-(\d{2})$""")
    private val isoQuarter = Regex("""^(\d{4})-q([1-4])$""")
    private val isoYear = Regex("""^(\d{4})$""")

    private val numberWords = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11,
        "twelve" to 12, "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16,
        "seventeen" to 17, "eighteen" to 18, "nineteen" to 19, "twenty" to 20, "few" to 3,
    )
    private const val NUM = """(\d+|a|an|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|few)"""
    private const val UNIT = """(day|week|fortnight|month|year)s?"""
    private val future = listOf(
        Regex("""^(?:in|within|for|next) $NUM $UNIT$"""),
        Regex("""^$NUM $UNIT (?:from now|from today|later|after|hence)$"""),
        Regex("""^\+$NUM $UNIT$"""),
    )
    private val past = listOf(
        Regex("""^$NUM $UNIT (?:ago|before|earlier)$"""),
        Regex("""^(?:last|past|previous) $NUM $UNIT$"""),
    )

    private val weekdays = mapOf(
        "sunday" to DayOfWeek.SUNDAY, "sun" to DayOfWeek.SUNDAY,
        "monday" to DayOfWeek.MONDAY, "mon" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY, "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY, "wed" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY, "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY,
        "thurs" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY, "fri" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY, "sat" to DayOfWeek.SATURDAY,
    )
    private val WD = weekdays.keys.sortedByDescending { it.length }.joinToString("|")
    private val weekdayRe = Regex("""^(?:(this|next|last|past|previous|coming) )?(?:on )?($WD)\.?$""")

    private val months = mapOf(
        "january" to 1, "jan" to 1, "february" to 2, "feb" to 2, "march" to 3, "mar" to 3,
        "april" to 4, "apr" to 4, "may" to 5, "june" to 6, "jun" to 6, "july" to 7, "jul" to 7,
        "august" to 8, "aug" to 8, "september" to 9, "sept" to 9, "sep" to 9, "october" to 10,
        "oct" to 10, "november" to 11, "nov" to 11, "december" to 12, "dec" to 12,
    )
    private val MON = months.keys.sortedByDescending { it.length }.joinToString("|")
    private val dayMonth = Regex("""^(\d{1,2})(?:st|nd|rd|th)?(?: of)? ($MON)\.?(?:,? (\d{4}))?$""")
    private val monthDay = Regex("""^($MON)\.? (\d{1,2})(?:st|nd|rd|th)?(?:,? (\d{4}))?$""")
    private val monthOnly = Regex("""^($MON)\.?(?:,? (\d{4}))?$""")
    private val slash = Regex("""^(\d{1,2})/(\d{1,2})/(\d{4})$""")
    private val leadingWeekday = Regex("""^(?:$WD),? (?=\d|$MON)""")

    private fun num(s: String): Int = s.toIntOrNull() ?: numberWords.getValue(s)

    private fun add(d: LocalDate, n: Long, unit: String): LocalDate = when (unit) {
        "day" -> d.plusDays(n)
        "week" -> d.plusWeeks(n)
        "fortnight" -> d.plusWeeks(2 * n)
        "month" -> d.plusMonths(n)
        else -> d.plusYears(n)
    }

    private fun ofOrNull(y: Int, m: Int, d: Int): LocalDate? = try {
        LocalDate.of(y, m, d)
    } catch (e: Exception) {
        null
    }

    fun normalise(text: String) = text.trim().lowercase().replace(Regex("""\s+"""), " ")

    /** A single date, or null if the text is not understood (or is an invalid absolute date). */
    fun parseDate(text: String): ((LocalDate) -> LocalDate?)? {
        var s = normalise(text)
        iso.find(s)?.let { m ->
            val d = ofOrNull(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                ?: return null
            return { d }
        }
        when (s) {
            "today", "now", "tonight", "this morning", "this evening" -> return { it }
            "tomorrow", "tmr" -> return { it.plusDays(1) }
            "yesterday" -> return { it.minusDays(1) }
            "day after tomorrow", "the day after tomorrow" -> return { it.plusDays(2) }
            "day before yesterday", "the day before yesterday" -> return { it.minusDays(2) }
        }
        for (re in future) re.find(s)?.let { m ->
            val n = num(m.groupValues[1]).toLong()
            val u = m.groupValues[2]
            return { add(it, n, u) }
        }
        for (re in past) re.find(s)?.let { m ->
            val n = num(m.groupValues[1]).toLong()
            val u = m.groupValues[2]
            return { add(it, -n, u) }
        }
        weekdayRe.find(s)?.let { m ->
            val mod = m.groupValues[1]
            val wd = weekdays.getValue(m.groupValues[2])
            return { today -> today.plusDays(daysToWeekday(today, wd, mod).toLong()) }
        }
        s = s.replace(leadingWeekday, "")
        dayMonth.find(s)?.let { m ->
            return monthDate(m.groupValues[2], m.groupValues[1].toInt(), m.groupValues[3])
        }
        monthDay.find(s)?.let { m ->
            return monthDate(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3])
        }
        monthOnly.find(s)?.let { m -> return monthDate(m.groupValues[1], 1, m.groupValues[2]) }
        slash.find(s)?.let { m ->
            val d = ofOrNull(m.groupValues[3].toInt(), m.groupValues[1].toInt(), m.groupValues[2].toInt())
                ?: return null
            return { d }
        }
        return null
    }

    private fun monthDate(monthName: String, day: Int, year: String): ((LocalDate) -> LocalDate?)? {
        val month = months.getValue(monthName)
        if (day !in 1..31) return null
        if (year.isNotEmpty()) {
            val d = ofOrNull(year.toInt(), month, day) ?: return null
            return { d }
        }
        // The docs: "14 October (the current year will be used)".
        return { today -> ofOrNull(today.year, month, day) }
    }

    /**
     * chrono's weekday rules (Sunday = 0): no modifier picks the closest such day (today if it is
     * that day), "this" counts forward, "last" counts back, "next" means the following week's day.
     */
    internal fun daysToWeekday(today: LocalDate, target: DayOfWeek, modifier: String): Int {
        val ref = today.dayOfWeek.value % 7
        val wd = target.value % 7
        fun forward(): Int = (wd - ref).let { if (it < 0) it + 7 else it }
        fun backward(): Int = (wd - ref).let { if (it >= 0) it - 7 else it }
        return when (modifier) {
            "this", "coming" -> forward()
            "last", "past", "previous" -> backward()
            "next" -> when {
                ref == 0 -> if (wd == 0) 7 else wd
                ref == 6 -> when (wd) { 6 -> 7; 0 -> 8; else -> 1 + wd }
                wd < ref && wd != 0 -> forward()
                else -> forward() + 7
            }
            else -> {
                val f = forward()
                val b = backward()
                if (f < -b) f else b
            }
        }
    }

    /** A date range per the Tasks docs, or a single date as a one-day range. */
    fun parseRange(text: String): ((LocalDate) -> DateRange?)? {
        val s = normalise(text)
        relRange.find(s)?.let { m ->
            val shift = when (m.groupValues[1]) { "last" -> -1L; "next" -> 1L; else -> 0L }
            return when (m.groupValues[2]) {
                "week" -> { t ->
                    val mon = t.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(shift)
                    DateRange(mon, mon.plusDays(6))
                }
                "month" -> { t ->
                    val first = t.withDayOfMonth(1).plusMonths(shift)
                    DateRange(first, first.with(TemporalAdjusters.lastDayOfMonth()))
                }
                "quarter" -> { t ->
                    val q = (t.monthValue - 1) / 3
                    val first = LocalDate.of(t.year, q * 3 + 1, 1).plusMonths(3 * shift)
                    DateRange(first, first.plusMonths(3).minusDays(1))
                }
                else -> { t ->
                    val y = t.year + shift.toInt()
                    DateRange(LocalDate.of(y, 1, 1), LocalDate.of(y, 12, 31))
                }
            }
        }
        isoWeek.find(s)?.let { m ->
            val y = m.groupValues[1].toInt()
            val w = m.groupValues[2].toLong()
            val mon = try {
                LocalDate.of(y, 1, 4).with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, w)
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            } catch (e: Exception) {
                return null
            }
            if (mon.get(IsoFields.WEEK_BASED_YEAR) != y) return null
            val r = DateRange(mon, mon.plusDays(6))
            return { r }
        }
        isoMonth.find(s)?.let { m ->
            val first = ofOrNull(m.groupValues[1].toInt(), m.groupValues[2].toInt(), 1) ?: return null
            val r = DateRange(first, first.with(TemporalAdjusters.lastDayOfMonth()))
            return { r }
        }
        isoQuarter.find(s)?.let { m ->
            val first = LocalDate.of(m.groupValues[1].toInt(), (m.groupValues[2].toInt() - 1) * 3 + 1, 1)
            val r = DateRange(first, first.plusMonths(3).minusDays(1))
            return { r }
        }
        isoYear.find(s)?.let { m ->
            val y = m.groupValues[1].toInt()
            val r = DateRange(LocalDate.of(y, 1, 1), LocalDate.of(y, 12, 31))
            return { r }
        }
        val parts = s.split(' ')
        if (parts.size == 2 && parts.all { iso.matches(it) }) {
            val a = parseDate(parts[0])?.invoke(LocalDate.MIN)
            val b = parseDate(parts[1])?.invoke(LocalDate.MIN)
            // The docs: an invalid one of the two is ignored and the filter acts as a single date.
            val r = when {
                a != null && b != null -> DateRange(minOf(a, b), maxOf(a, b))
                a != null -> DateRange(a, a)
                b != null -> DateRange(b, b)
                else -> return null
            }
            return { r }
        }
        val single = parseDate(s) ?: return null
        return { t -> single(t)?.let { DateRange(it, it) } }
    }
}

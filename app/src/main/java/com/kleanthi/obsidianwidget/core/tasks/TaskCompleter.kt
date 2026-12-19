package com.kleanthi.obsidianwidget.core.tasks

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Completes and un-completes task lines like Tasks does with default settings, editing the line
 * in place (only the checkbox and the touched fields change; the rest of the text is kept).
 */
object TaskCompleter {

    /**
     * Toggle one task line: TODO/IN_PROGRESS (and unknown symbols) and CANCELLED -> 'x' plus
     * " ✅ <today>"; DONE -> ' ' with the ✅ date removed. A recurring task that becomes done
     * returns the next occurrence first, then the completed line (Tasks' "new task above").
     * A trailing '\r' is kept on every returned line. Non-task lines are returned unchanged.
     *
     * [setCreatedDate] mirrors Tasks' "Set created date on every added task" setting (off by
     * default): when off the next occurrence carries no ➕ date, when on it gets ➕ <today>.
     */
    fun toggle(line: String, today: LocalDate, setCreatedDate: Boolean = false): List<String> {
        val cr = if (line.endsWith("\r")) "\r" else ""
        val l = line.removeSuffix("\r")
        val p = TaskLineParser.parseStructure(l) ?: return listOf(line)
        return when (Statuses.typeOf(p.symbol)) {
            StatusType.DONE -> listOf(removeFields(withSymbol(l, p, ' '), FieldKind.DONE) + cr)
            else -> {
                val completed = complete(l, p, today)
                val next = p.last(FieldKind.RECURRENCE)?.let { nextOccurrence(l, p, it.value, today, setCreatedDate) }
                if (next != null) listOf(next + cr, completed + cr) else listOf(completed + cr)
            }
        }
    }

    private fun withSymbol(l: String, p: ParsedTaskLine, symbol: Char): String =
        l.substring(0, p.symbolIndex) + symbol + l.substring(p.symbolIndex + 1)

    /** Remove every field of the given kinds together with the whitespace before it. */
    private fun removeFields(line: String, vararg kinds: FieldKind): String {
        val p = TaskLineParser.parseStructure(line) ?: return line
        var out = line
        for (f in p.fields.filter { it.kind in kinds }.sortedByDescending { it.start }) {
            var s = f.start
            while (s > p.bodyStart && out[s - 1].isWhitespace()) s--
            out = out.substring(0, s) + out.substring(f.end)
        }
        return out
    }

    private val tailKinds = setOf(FieldKind.ID, FieldKind.DEPENDS_ON, FieldKind.BLOCK_LINK)

    /**
     * Insert " <emoji> <value>" where Tasks would put it relative to the fields Tasks writes last:
     * before a trailing run of 🆔 / ⛔ / ^block-link fields, otherwise at the end.
     */
    private fun insertField(line: String, text: String): String {
        val p = TaskLineParser.parseStructure(line) ?: return line
        val byPos = p.fields.sortedBy { it.start }
        var i = byPos.size
        while (i > 0 && byPos[i - 1].kind in tailKinds) i--
        val at = if (i < byPos.size) {
            var s = byPos[i].start
            while (s > p.bodyStart && line[s - 1].isWhitespace()) s--
            s
        } else {
            line.trimEnd().length
        }
        return line.substring(0, at) + " " + text + line.substring(at)
    }

    private fun complete(l: String, p: ParsedTaskLine, today: LocalDate): String {
        val stripped = removeFields(withSymbol(l, p, 'x'), FieldKind.DONE, FieldKind.CANCELLED)
        return insertField(stripped, "✅ $today")
    }

    private fun nextOccurrence(
        l: String,
        p: ParsedTaskLine,
        rule: String,
        today: LocalDate,
        setCreatedDate: Boolean,
    ): String? {
        val rec = Recurrence.parse(rule) ?: return null
        fun date(kind: FieldKind) = p.last(kind)?.let { TaskLineParser.toTaskDate(it.value) }.valid
        val ref = date(FieldKind.DUE) ?: date(FieldKind.SCHEDULED) ?: date(FieldKind.START)
        var out = withSymbol(l, p, ' ')
        if (ref != null || rec.whenDone) {
            val base = if (rec.whenDone) today else ref!!
            val next = rec.next(base)
            val shift = if (ref != null) ChronoUnit.DAYS.between(ref, next) else 0L
            if (ref != null) {
                val q = TaskLineParser.parseStructure(out)!!
                val edits = q.fields.filter {
                    it.kind == FieldKind.DUE || it.kind == FieldKind.SCHEDULED || it.kind == FieldKind.START
                }.sortedByDescending { it.valueStart }
                for (f in edits) {
                    val d = TaskLineParser.toTaskDate(f.value).valid ?: continue
                    out = out.substring(0, f.valueStart) + d.plusDays(shift) + out.substring(f.valueEnd)
                }
            }
        }
        out = removeFields(
            out, FieldKind.DONE, FieldKind.CANCELLED, FieldKind.ID, FieldKind.DEPENDS_ON, FieldKind.BLOCK_LINK,
        )
        if (setCreatedDate) {
            val q = TaskLineParser.parseStructure(out)!!
            val created = q.last(FieldKind.CREATED)
            out = if (created != null) {
                out.substring(0, created.valueStart) + today + out.substring(created.valueEnd)
            } else {
                val firstDate = q.fields.filter {
                    it.kind == FieldKind.START || it.kind == FieldKind.SCHEDULED || it.kind == FieldKind.DUE
                }.minByOrNull { it.start }
                if (firstDate != null) {
                    out.substring(0, firstDate.start) + "➕ $today " + out.substring(firstDate.start)
                } else {
                    insertField(out, "➕ $today")
                }
            }
        } else {
            out = removeFields(out, FieldKind.CREATED)
        }
        return out
    }
}

/** The subset of Tasks/rrule recurrence rules needed to compute the next occurrence. */
internal class Recurrence private constructor(
    val whenDone: Boolean,
    private val step: (LocalDate) -> LocalDate,
) {
    fun next(base: LocalDate): LocalDate = step(base)

    companion object {
        private val words = mapOf(
            "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
            "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
            "other" to 2,
        )
        private val days = mapOf(
            "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY,
            "wednesday" to DayOfWeek.WEDNESDAY, "thursday" to DayOfWeek.THURSDAY,
            "friday" to DayOfWeek.FRIDAY, "saturday" to DayOfWeek.SATURDAY, "sunday" to DayOfWeek.SUNDAY,
        )
        private val interval = Regex("""^(?:(\d+|[a-z]+) )?(day|week|month|year)s?$""")
        private val onDays = Regex("""^(?:week on |week on the )?((?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)s?(?:(?:, ?| and |,? and )(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)s?)*)$""")
        private val monthLast = Regex("""^month on the last(?: day)?$""")
        private val monthNth = Regex("""^month on the (\d{1,2})(?:st|nd|rd|th)$""")

        fun parse(rule: String): Recurrence? {
            var r = rule.trim().lowercase().replace(Regex("""\s+"""), " ")
            if (!r.startsWith("every ")) return null
            r = r.removePrefix("every ").trim()
            val whenDone = r.endsWith(" when done")
            r = r.removeSuffix(" when done").trim()
            if (r == "weekday") {
                return Recurrence(whenDone) { b ->
                    var d = b.plusDays(1)
                    while (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) d = d.plusDays(1)
                    d
                }
            }
            interval.find(r)?.let { m ->
                val n = m.groupValues[1].let { if (it.isEmpty()) 1 else it.toIntOrNull() ?: words[it] } ?: return null
                if (n < 1) return null
                val nl = n.toLong()
                return when (m.groupValues[2]) {
                    "day" -> Recurrence(whenDone) { it.plusDays(nl) }
                    "week" -> Recurrence(whenDone) { it.plusWeeks(nl) }
                    // java.time clamps to the month's last day, like Tasks ("move new due date earlier").
                    "month" -> Recurrence(whenDone) { it.plusMonths(nl) }
                    else -> Recurrence(whenDone) { it.plusYears(nl) }
                }
            }
            onDays.find(r)?.let { m ->
                val set = Regex("""monday|tuesday|wednesday|thursday|friday|saturday|sunday""")
                    .findAll(m.groupValues[1]).map { days.getValue(it.value) }.toSet()
                return Recurrence(whenDone) { b ->
                    var d = b.plusDays(1)
                    while (d.dayOfWeek !in set) d = d.plusDays(1)
                    d
                }
            }
            if (monthLast.matches(r)) {
                return Recurrence(whenDone) { b ->
                    val thisMonth = b.withDayOfMonth(b.lengthOfMonth())
                    if (thisMonth.isAfter(b)) thisMonth else b.plusMonths(1).let { it.withDayOfMonth(it.lengthOfMonth()) }
                }
            }
            monthNth.find(r)?.let { m ->
                val day = m.groupValues[1].toInt()
                if (day !in 1..31) return null
                return Recurrence(whenDone) { b ->
                    var month = b.withDayOfMonth(1)
                    var result: LocalDate? = null
                    while (result == null) {
                        if (day <= month.lengthOfMonth()) {
                            val c = month.withDayOfMonth(day)
                            if (c.isAfter(b)) result = c
                        }
                        month = month.plusMonths(1)
                    }
                    result
                }
            }
            return null
        }
    }
}

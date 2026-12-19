package com.kleanthi.obsidianwidget.core

import com.kleanthi.obsidianwidget.core.tasks.QueryResult
import com.kleanthi.obsidianwidget.core.tasks.StatusType
import com.kleanthi.obsidianwidget.core.tasks.TaskDate
import com.kleanthi.obsidianwidget.core.tasks.VaultTask
import java.time.LocalDate

/**
 * What a ```tasks block shows on the widget: warnings for lines the engine
 * couldn't run, group headings, the matching tasks, and the task count —
 * laid out like the Tasks plugin's own results, honouring its hide options.
 */
object QueryRows {

    sealed class Row {
        data class Warning(val text: String) : Row()
        data class Group(val text: String, val level: Int) : Row()
        data class Count(val text: String) : Row()
        object Empty : Row()
        data class Task(
            val task: VaultTask,
            val text: String,      // description, tags removed if hidden
            val meta: String,      // "📅 2026-12-19 · Note name", may be empty
            val overdue: Boolean,  // open task due before today
            val done: Boolean,
        ) : Row()
    }

    private val tagRe = Regex("""(^|\s)#[^\s#]+""")

    fun build(result: QueryResult, hide: Set<String>, today: LocalDate): List<Row> {
        val h = hide.map { it.lowercase().trim() }.toSet()
        val out = mutableListOf<Row>()
        (result.errors + result.warnings).distinct().forEach { out.add(Row.Warning(it)) }

        var prev: List<String> = emptyList()
        for (g in result.groups) {
            // Only print the heading levels that changed from the previous group.
            val same = prev.zip(g.headings).takeWhile { (a, b) -> a == b }.size
            g.headings.drop(same).forEachIndexed { i, text -> out.add(Row.Group(text, same + i)) }
            prev = g.headings
            g.tasks.forEach { out.add(taskRow(it, h, today)) }
        }

        if (result.shown == 0) out.add(Row.Empty)
        if ("task count" !in h) {
            val n = result.totalMatched
            val text = when {
                result.shown < n -> "${result.shown} of $n tasks"
                n == 1 -> "1 task"
                else -> "$n tasks"
            }
            out.add(Row.Count(text))
        }
        return out
    }

    private fun taskRow(t: VaultTask, h: Set<String>, today: LocalDate): Row.Task {
        val short = "short mode" in h
        val text = if ("tags" in h) t.description.replace(tagRe, "$1").replace(Regex("""\s{2,}"""), " ").trim()
                   else t.description.trim()

        val meta = mutableListOf<String>()
        fun date(key: String, emoji: String, d: TaskDate?) {
            if (d == null || "$key date" in h || ("${key}s" in h)) return
            meta += if (short) emoji else "$emoji ${fmt(d)}"
        }
        if (t.recurrence != null && "recurrence rule" !in h) meta += if (short) "🔁" else "🔁 ${t.recurrence}"
        date("start", "🛫", t.start)
        date("scheduled", "⏳", t.scheduled)
        date("due", "📅", t.due)
        date("done", "✅", t.done)
        date("cancelled", "❌", t.cancelled)
        if ("backlink" !in h) {
            val name = t.path.substringAfterLast('/').removeSuffix(".md")
            meta += if (t.heading.isNullOrBlank() || short) name else "$name › ${t.heading}"
        }

        val done = t.statusType == StatusType.DONE || t.statusType == StatusType.CANCELLED
        val due = (t.due as? TaskDate.Valid)?.date
        return Row.Task(t, text, meta.joinToString("  ·  "),
            overdue = !done && due != null && due.isBefore(today), done = done)
    }

    private fun fmt(d: TaskDate): String = when (d) {
        is TaskDate.Valid -> d.date.toString()
        is TaskDate.Invalid -> "${d.raw} (invalid)"
    }
}

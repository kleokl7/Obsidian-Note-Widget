package com.kleanthi.obsidianwidget.core

import com.kleanthi.obsidianwidget.core.tasks.TaskCompleter
import java.time.LocalDate

/**
 * Ticking a task from the widget, the way the Tasks plugin does it: ✅ done
 * date stamped or removed, and a recurring task's next occurrence added.
 */
object TaskEdits {

    /**
     * Toggle the task a query result row points at. [expectedLine] is the full
     * original line; if the note changed since the widget drew it, the line is
     * looked up by content (first exact match) instead of by number. Returns
     * the new note content, or null when the task is gone.
     */
    fun toggleQueryTask(content: String, lineIndex: Int, expectedLine: String, today: LocalDate): String? =
        edit(content, today) { lines ->
            if (lineIndex in lines.indices && lines[lineIndex] == expectedLine) lineIndex
            else lines.indexOf(expectedLine).takeIf { it >= 0 }
        }

    /**
     * Toggle a task shown from the widget's own note (same staleness check as
     * [TaskToggler]: the text after the checkbox must still match).
     */
    fun toggleNoteTask(content: String, lineIndex: Int, expectedText: String, today: LocalDate): String? =
        edit(content, today) { lines ->
            lineIndex.takeIf { it in lines.indices && TaskToggler.taskText(lines[it]) == expectedText }
        }

    private fun edit(content: String, today: LocalDate, locate: (List<String>) -> Int?): String? {
        val newline = if (content.contains("\r\n")) "\r\n" else "\n"
        val lines = content.replace("\r\n", "\n").split("\n").toMutableList()
        val i = locate(lines) ?: return null
        val replacement = TaskCompleter.toggle(lines[i], today)
        lines.removeAt(i)
        lines.addAll(i, replacement)
        return lines.joinToString(newline)
    }
}

package com.kleanthi.obsidianwidget.core.tasks

import java.time.LocalDate

/** Status types of the Tasks plugin. ON_HOLD does not exist in the default settings. */
enum class StatusType { TODO, IN_PROGRESS, DONE, CANCELLED, NON_TASK }

/** Declared from highest to lowest, so `ordinal` is Tasks' priority number (0 = highest). */
enum class Priority { HIGHEST, HIGH, MEDIUM, NONE, LOW, LOWEST }

sealed class TaskDate {
    data class Valid(val date: LocalDate) : TaskDate()

    /** A `YYYY-MM-DD` value that is not a real date, such as `2022-02-30`. */
    data class Invalid(val raw: String) : TaskDate()
}

data class VaultTask(
    /** Vault-relative, e.g. "01 Daily/2026-12-18.md". */
    val path: String,
    /** 0-based line in the file (frontmatter lines counted). */
    val lineNumber: Int,
    /** The full original line (without any trailing '\r'). */
    val originalMarkdown: String,
    /** Everything before the list marker: whitespace, plus '>' for tasks in quotes or callouts. */
    val indent: String,
    val statusSymbol: Char,
    val statusType: StatusType,
    /** Text after "[x] " with the emoji fields removed and tags kept (trailing tags moved to the end). */
    val description: String,
    /** With leading '#', in order of appearance in [description]. */
    val tags: List<String>,
    val priority: Priority,
    val due: TaskDate?,
    val scheduled: TaskDate?,
    val start: TaskDate?,
    val created: TaskDate?,
    val done: TaskDate?,
    val cancelled: TaskDate?,
    val recurrence: String?,
    val id: String?,
    val dependsOn: List<String>,
    /** Nearest preceding markdown heading text, or null. */
    val heading: String?,
    /** Indented under a list item (what `exclude sub-items` removes). */
    val isSubItem: Boolean,
)

internal object Statuses {
    /** Default Tasks statuses; unknown symbols behave as TODO. */
    fun typeOf(symbol: Char): StatusType = when (symbol) {
        ' ' -> StatusType.TODO
        'x', 'X' -> StatusType.DONE
        '/' -> StatusType.IN_PROGRESS
        '-' -> StatusType.CANCELLED
        else -> StatusType.TODO
    }

    fun nameOf(symbol: Char): String = when (symbol) {
        ' ' -> "Todo"
        'x', 'X' -> "Done"
        '/' -> "In Progress"
        '-' -> "Cancelled"
        else -> "Unknown"
    }
}

internal val TaskDate?.valid: LocalDate? get() = (this as? TaskDate.Valid)?.date

/** `done` filter semantics: DONE, CANCELLED and NON_TASK count as done. */
internal val VaultTask.isDone: Boolean
    get() = statusType == StatusType.DONE || statusType == StatusType.CANCELLED ||
        statusType == StatusType.NON_TASK

internal val VaultTask.isOpen: Boolean
    get() = statusType == StatusType.TODO || statusType == StatusType.IN_PROGRESS

internal val VaultTask.statusName: String get() = Statuses.nameOf(statusSymbol)
internal val VaultTask.isRecurring: Boolean get() = !recurrence.isNullOrBlank()
internal val VaultTask.filename: String get() = path.substringAfterLast('/')
internal val VaultTask.filenameWithoutExtension: String get() = filename.removeSuffix(".md")
internal val VaultTask.folder: String
    get() = if ('/' in path) path.substringBeforeLast('/') + "/" else "/"
internal val VaultTask.root: String
    get() = if ('/' in path) path.substringBefore('/') + "/" else "/"

/** Earliest valid start, scheduled or due date. */
internal val VaultTask.happens: LocalDate?
    get() = listOfNotNull(start.valid, scheduled.valid, due.valid).minOrNull()

internal val VaultTask.key: String get() = "$path\u0000$lineNumber"

internal object Urgency {
    /** The documented Tasks urgency formula (docs/Advanced/Urgency.md). */
    fun of(t: VaultTask, today: LocalDate): Double {
        var u = 0.0
        t.due.valid?.let { due ->
            val daysOverdue = java.time.temporal.ChronoUnit.DAYS.between(due, today).toDouble()
            u += when {
                daysOverdue >= 7.0 -> 12.0
                daysOverdue >= -14.0 -> ((daysOverdue + 14.0) * 0.8 / 21.0 + 0.2) * 12.0
                else -> 2.4
            }
        }
        u += when (t.priority) {
            Priority.HIGHEST -> 9.0
            Priority.HIGH -> 6.0
            Priority.MEDIUM -> 3.9
            Priority.NONE -> 1.95
            Priority.LOW -> 0.0
            Priority.LOWEST -> -1.8
        }
        t.scheduled.valid?.let { if (!it.isAfter(today)) u += 5.0 }
        t.start.valid?.let { if (it.isAfter(today)) u -= 3.0 }
        return u
    }
}

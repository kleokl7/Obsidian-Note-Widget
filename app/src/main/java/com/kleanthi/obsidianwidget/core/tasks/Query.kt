package com.kleanthi.obsidianwidget.core.tasks

import java.time.LocalDate

// The query internals below are public only because Query (a public data class) holds them;
// they have no public members.

/** What a filter can see besides the task itself. */
class EvalContext internal constructor(
    internal val today: LocalDate,
    internal val blocking: Set<String>,
    internal val blocked: Set<String>,
)

fun interface TaskFilter {
    fun test(t: VaultTask, c: EvalContext): Boolean
}

class Sorter internal constructor(
    internal val name: String,
    internal val reverse: Boolean,
    internal val compare: (VaultTask, VaultTask, EvalContext) -> Int,
)

/** A group heading: shown text plus the key it is ordered by. */
internal data class GroupKey(val display: String, val rank: Double = 0.0, val text: String = display)

class Grouper internal constructor(
    internal val name: String,
    internal val reverse: Boolean,
    internal val keys: (VaultTask, EvalContext) -> List<GroupKey>,
)

data class Query(
    /** The text inside the ```tasks fence. */
    val source: String,
    /** Human-readable, one per unsupported or invalid line. Those lines are ignored. */
    val errors: List<String> = emptyList(),
    /**
     * Lines that run, but probably not as the author meant (e.g. `due within 7 days`,
     * `sort by due asc`).
     */
    val warnings: List<String> = emptyList(),
    /**
     * Hidden layout components after all hide/show lines, lowercase as Tasks names them
     * ("edit button", "backlink", "due date", "tags", "task count", "tree", "urgency",
     * "group count", ...), plus "short mode" if short mode is on.
     * "tree", "urgency" and "group count" are hidden by default, as in Tasks.
     */
    val hideOptions: Set<String> = Layout.DEFAULT_HIDDEN,
    internal val filters: List<TaskFilter> = emptyList(),
    internal val sorters: List<Sorter> = emptyList(),
    internal val groupers: List<Grouper> = emptyList(),
    val limit: Int? = null,
    val limitGroups: Int? = null,
)

internal object Layout {
    val TASK_ELEMENTS = setOf(
        "id", "depends on", "priority", "cancelled date", "created date", "start date",
        "scheduled date", "due date", "done date", "recurrence rule", "on completion", "tags",
    )
    val QUERY_ELEMENTS = setOf(
        "toolbar", "tree", "edit button", "postpone button", "backlink", "nested backlink",
        "urgency", "task count", "group count",
    )
    val DEFAULT_HIDDEN = setOf("tree", "urgency", "group count")
}

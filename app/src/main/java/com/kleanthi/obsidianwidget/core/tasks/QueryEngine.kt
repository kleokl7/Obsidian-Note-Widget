package com.kleanthi.obsidianwidget.core.tasks

import java.time.LocalDate

/** [headings] has one entry per `group by` line (empty without grouping). */
data class ResultGroup(val headings: List<String>, val tasks: List<VaultTask>)

data class QueryResult(
    /** Empty when nothing matched. Without `group by`, one group with no headings. */
    val groups: List<ResultGroup>,
    /** Tasks matching the filters, before any limit. */
    val totalMatched: Int,
    /** Distinct tasks shown after `limit` and `limit groups`. */
    val shown: Int,
    val errors: List<String>,
    val warnings: List<String> = emptyList(),
)

object QueryEngine {
    /**
     * Tasks' order of operations: filter, sort (query sorts then the default sort), limit, group,
     * limit groups. Unsupported lines are in [Query.errors] and are otherwise ignored.
     */
    fun run(query: Query, tasks: List<VaultTask>, today: LocalDate): QueryResult {
        val ctx = context(tasks, today)
        val matched = tasks.filter { t -> query.filters.all { it.test(t, ctx) } }
        val sorters = query.sorters + QueryParser.DEFAULT_SORT
        val comparator = Comparator<VaultTask> { a, b ->
            for (s in sorters) {
                val r = s.compare(a, b, ctx)
                if (r != 0) return@Comparator if (s.reverse) -r else r
            }
            0
        }
        val sorted = matched.sortedWith(comparator)
        val limited = query.limit?.let { sorted.take(it) } ?: sorted
        val groups = if (query.groupers.isEmpty()) {
            if (limited.isEmpty()) emptyList() else listOf(ResultGroup(emptyList(), limited))
        } else {
            val out = mutableListOf<ResultGroup>()
            group(limited, query.groupers, 0, emptyList(), ctx, out)
            query.limitGroups?.let { n -> out.map { it.copy(tasks = it.tasks.take(n)) } } ?: out
        }
        val shown = groups.flatMap { it.tasks }.map { it.key }.toSet().size
        return QueryResult(groups, matched.size, shown, query.errors, query.warnings)
    }

    private fun group(
        tasks: List<VaultTask>,
        groupers: List<Grouper>,
        level: Int,
        path: List<String>,
        ctx: EvalContext,
        out: MutableList<ResultGroup>,
    ) {
        if (level == groupers.size) {
            if (tasks.isNotEmpty()) out += ResultGroup(path, tasks)
            return
        }
        val g = groupers[level]
        val buckets = LinkedHashMap<GroupKey, MutableList<VaultTask>>()
        for (t in tasks) for (k in g.keys(t, ctx)) buckets.getOrPut(k) { mutableListOf() } += t
        val order = compareBy<GroupKey>({ it.rank }, { it.text })
        val keys = buckets.keys.sortedWith(if (g.reverse) order.reversed() else order)
        for (k in keys) group(buckets.getValue(k), groupers, level + 1, path + k.display, ctx, out)
    }

    internal fun context(tasks: List<VaultTask>, today: LocalDate): EvalContext {
        val open = tasks.filter { it.isOpen }
        val openIds = open.mapNotNull { it.id?.takeIf { id -> id.isNotEmpty() } }.toSet()
        val dependedOn = open.flatMap { it.dependsOn }.toSet()
        val blocking = open.filter { !it.id.isNullOrEmpty() && it.id in dependedOn }.map { it.key }.toSet()
        val blocked = open.filter { t -> t.dependsOn.any { it in openIds } }.map { it.key }.toSet()
        return EvalContext(today, blocking, blocked)
    }
}

package com.kleanthi.obsidianwidget.core.tasks

import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * Parses the Tasks plugin (8.7.0) query language. Instructions are case-insensitive, except
 * the Boolean operators (AND, OR, NOT, XOR) and regex patterns, as in Tasks.
 */
object QueryParser {

    /**
     * [queryFilePath] (vault-relative) fills `{{query.file.*}}` placeholders; without it, lines
     * using them are reported as errors.
     */
    fun parse(source: String, queryFilePath: String? = null): Query {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val hidden = Layout.DEFAULT_HIDDEN.toMutableSet()
        var shortMode = false
        val filters = mutableListOf<TaskFilter>()
        val sorters = mutableListOf<Sorter>()
        val groupers = mutableListOf<Grouper>()
        var limit: Int? = null
        var limitGroups: Int? = null

        for (raw in logicalLines(source)) {
            var line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if ("{{" in line) {
                val filled = Placeholders.fill(line, queryFilePath)
                if (filled == null) {
                    errors += "Unsupported: placeholder needs the query's file path: $line"
                    continue
                }
                line = filled
            }
            val lower = line.lowercase()
            when {
                lower == "explain" -> Unit
                lower == "short mode" || lower == "short" -> shortMode = true
                lower == "full mode" || lower == "full" -> shortMode = false
                LIMIT_GROUPS.matches(lower) -> limitGroups = LIMIT_GROUPS.find(lower)!!.groupValues[1].toInt()
                LIMIT.matches(lower) -> limit = LIMIT.find(lower)!!.groupValues[1].toInt()
                lower.startsWith("limit") -> errors += "Invalid limit: $line"
                HIDE_SHOW.matches(lower) -> {
                    val m = HIDE_SHOW.find(lower)!!
                    val what = m.groupValues[2].trim().replace(Regex("""\s+"""), " ")
                    if (what in Layout.TASK_ELEMENTS || what in Layout.QUERY_ELEMENTS) {
                        if (m.groupValues[1] == "hide") hidden += what else hidden -= what
                    } else {
                        errors += "Unknown layout component: $line"
                    }
                }
                lower.startsWith("sort by") -> parseSort(line, lower)
                    .onSuccess { (s, w) -> sorters += s; w?.let { warnings += it } }
                    .onFailure { errors += it.message!! }
                lower.startsWith("group by") -> parseGroup(line, lower)
                    .onSuccess { (g, w) -> groupers += g; w?.let { warnings += it } }
                    .onFailure { errors += it.message!! }
                lower.startsWith("filter by function") -> errors += "Unsupported: filter by function: $line"
                lower.startsWith("ignore global query") -> errors += "Unsupported: ignore global query: $line"
                lower.startsWith("preset") -> errors += "Unsupported: preset: $line"
                else -> when (val r = parseFilterLine(line)) {
                    is FilterParse.Ok -> {
                        filters += r.filter
                        warnings += r.warnings
                    }
                    is FilterParse.Err -> errors += r.message
                }
            }
        }
        if (shortMode) hidden += "short mode"
        return Query(
            source = source,
            errors = errors,
            warnings = warnings,
            hideOptions = hidden,
            filters = filters,
            sorters = sorters,
            groupers = groupers,
            limit = limit,
            limitGroups = limitGroups,
        )
    }

    private val LIMIT = Regex("""^limit (?:to )?(\d+)(?: tasks?)?$""")
    private val LIMIT_GROUPS = Regex("""^limit groups (?:to )?(\d+)(?: tasks?)?$""")
    private val HIDE_SHOW = Regex("""^(hide|show)\s+(.+)$""")

    /** Joins lines ending in a backslash (Tasks' line continuations); "\\" at the end is a literal. */
    internal fun logicalLines(source: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var continuing = false
        for (l in source.split("\n").map { it.removeSuffix("\r") }) {
            val t = l.trimEnd()
            val piece = if (continuing) l.trimStart() else l
            if (t.endsWith("\\") && !t.endsWith("\\\\")) {
                cur.append(piece.trimEnd().removeSuffix("\\").trimEnd()).append(' ')
                continuing = true
            } else {
                cur.append(if (t.endsWith("\\\\")) piece.trimEnd().removeSuffix("\\") else piece)
                out += cur.toString()
                cur.clear()
                continuing = false
            }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    // ---------------------------------------------------------------- filters

    internal sealed class FilterParse {
        class Ok(val filter: TaskFilter, val warnings: List<String> = emptyList()) : FilterParse()
        class Err(val message: String) : FilterParse()
    }

    private val BOOLEAN_START = Regex("""^(?:[(\[{"]|NOT(?:\s|[(\[{"]))""")

    internal fun parseFilterLine(line: String): FilterParse {
        val simple = parseFilter(line)
        if (simple is FilterParse.Ok) return simple
        if (BOOLEAN_START.containsMatchIn(line)) {
            return try {
                val warnings = mutableListOf<String>()
                val f = BooleanParser(line) { leaf ->
                    when (val r = parseFilter(leaf)) {
                        is FilterParse.Ok -> { warnings += r.warnings; r.filter }
                        is FilterParse.Err -> throw IllegalArgumentException(r.message)
                    }
                }.parse()
                FilterParse.Ok(f, warnings)
            } catch (e: IllegalArgumentException) {
                FilterParse.Err("Could not interpret the Boolean combination: $line (${e.message})")
            }
        }
        return simple
    }

    private val I = setOf(RegexOption.IGNORE_CASE)
    private val HAS_DATE = Regex("""^(has|no) (due|scheduled|start|created|done|cancelled|happens) date$""", I)
    private val DATE_INVALID = Regex("""^(due|scheduled|start|created|done|cancelled) date is invalid$""", I)
    private val DATE_FILTER = Regex("""^(due|scheduled|starts|created|done|cancelled|happens)\s+(.+)$""", I)
    private val DATE_OP = Regex("""^(on or before|on or after|in or before|in or after|before|after|on|in)\s+(.+)$""", I)
    private val STATUS_TYPE = Regex("""^status\.type (is|is not) (\S+)$""", I)
    private val PRIORITY = Regex("""^priority is (?:(above|below|not) )?(lowest|low|none|medium|high|highest)$""", I)
    private val TAGS = Regex("""^(tags|tag) (includes|include|does not include|do not include|regex matches|regex does not match) (.*)$""", I)
    private val TEXT = Regex("""^(description|path|folder|root|filename|heading|id|status\.name|recurrence) (includes|does not include|regex matches|regex does not match) (.*)$""", I)
    private val HAS_X = Regex("""^(has|no) (id|depends on|tags|tag)$""", I)

    /** One filter, not a Boolean combination. */
    internal fun parseFilter(raw: String): FilterParse {
        val line = raw.trim().replace(Regex("""\s+"""), " ")
        val lower = line.lowercase()
        when (lower) {
            "done" -> return ok { t, _ -> t.isDone }
            "not done" -> return ok { t, _ -> !t.isDone }
            "exclude sub-items" -> return ok { t, _ -> !t.isSubItem }
            "is recurring" -> return ok { t, _ -> t.isRecurring }
            "is not recurring" -> return ok { t, _ -> !t.isRecurring }
            "is blocking" -> return ok { t, c -> t.key in c.blocking }
            "is not blocking" -> return ok { t, c -> t.key !in c.blocking }
            "is blocked" -> return ok { t, c -> t.key in c.blocked }
            "is not blocked" -> return ok { t, c -> t.key !in c.blocked }
        }
        HAS_X.find(line)?.let { m ->
            val has = m.groupValues[1].equals("has", true)
            val get: (VaultTask) -> Boolean = when (m.groupValues[2].lowercase()) {
                "id" -> { t -> !t.id.isNullOrEmpty() }
                "depends on" -> { t -> t.dependsOn.isNotEmpty() }
                else -> { t -> t.tags.isNotEmpty() }
            }
            return ok { t, _ -> get(t) == has }
        }
        HAS_DATE.find(line)?.let { m ->
            val has = m.groupValues[1].equals("has", true)
            val field = m.groupValues[2].lowercase()
            return ok { t, _ ->
                val present = if (field == "happens") listOf(t.start, t.scheduled, t.due).any { it != null }
                else dateOf(t, field) != null
                present == has
            }
        }
        DATE_INVALID.find(line)?.let { m ->
            val field = m.groupValues[1].lowercase()
            return ok { t, _ -> dateOf(t, field) is TaskDate.Invalid }
        }
        STATUS_TYPE.find(line)?.let { m ->
            val wanted = m.groupValues[2].uppercase()
            val known = StatusType.values().map { it.name } + "ON_HOLD"
            if (wanted !in known) return FilterParse.Err("Invalid status.type: $raw")
            val isNot = m.groupValues[1].equals("is not", true)
            return ok { t, _ -> (t.statusType.name == wanted) != isNot }
        }
        PRIORITY.find(line)?.let { m ->
            val target = Priority.valueOf(m.groupValues[2].uppercase())
            val mod = m.groupValues[1].lowercase()
            return ok { t, _ ->
                when (mod) {
                    "above" -> t.priority.ordinal < target.ordinal
                    "below" -> t.priority.ordinal > target.ordinal
                    "not" -> t.priority != target
                    else -> t.priority == target
                }
            }
        }
        TAGS.find(line)?.let { m ->
            val op = m.groupValues[2].lowercase()
            val value = m.groupValues[3].trim()
            return when {
                op.startsWith("regex") -> {
                    val re = jsRegex(value) ?: return FilterParse.Err("Invalid regex in: $raw")
                    val neg = op == "regex does not match"
                    ok { t, _ -> t.tags.any { re.containsMatchIn(it) } != neg }
                }
                else -> {
                    // Tasks: '#' optional; if given it must be present. Partial, case-insensitive match.
                    val needle = value.lowercase()
                    val neg = "not" in op
                    ok { t, _ -> t.tags.any { it.lowercase().contains(needle) } != neg }
                }
            }
        }
        TEXT.find(line)?.let { m ->
            val field = m.groupValues[1].lowercase()
            val op = m.groupValues[2].lowercase()
            val value = m.groupValues[3].trim()
            val get: (VaultTask) -> String? = when (field) {
                "description" -> { t -> t.description }
                "path" -> { t -> t.path }
                "folder" -> { t -> t.folder }
                "root" -> { t -> t.root }
                "filename" -> { t -> t.filename }
                "heading" -> { t -> t.heading }
                "id" -> { t -> t.id ?: "" }
                "status.name" -> { t -> t.statusName }
                else -> { t -> t.recurrence }
            }
            return when (op) {
                "includes" -> ok { t, _ -> get(t)?.contains(value, ignoreCase = true) == true }
                "does not include" -> ok { t, _ -> get(t)?.contains(value, ignoreCase = true) != true }
                else -> {
                    val re = jsRegex(value) ?: return FilterParse.Err("Invalid regex in: $raw")
                    if (op == "regex matches") ok { t, _ -> get(t)?.let { re.containsMatchIn(it) } == true }
                    else ok { t, _ -> get(t)?.let { re.containsMatchIn(it) } != true }
                }
            }
        }
        if (lower.startsWith("status.symbol")) {
            return FilterParse.Err(
                "Unsupported: status.symbol (Tasks 8.7.0 has no built-in status.symbol filter; " +
                    "it needs filter by function): $raw",
            )
        }
        if (lower.startsWith("filter by function")) return FilterParse.Err("Unsupported: filter by function: $raw")
        DATE_FILTER.find(line)?.let { m -> return parseDateFilter(raw, m.groupValues[1].lowercase(), m.groupValues[2]) }
        return FilterParse.Err("Unknown instruction: $raw")
    }

    private fun ok(f: TaskFilter) = FilterParse.Ok(f)

    internal fun dateOf(t: VaultTask, field: String): TaskDate? = when (field) {
        "due" -> t.due
        "scheduled" -> t.scheduled
        "start", "starts" -> t.start
        "created" -> t.created
        "done" -> t.done
        "cancelled" -> t.cancelled
        else -> null
    }

    private fun parseDateFilter(raw: String, field: String, rest: String): FilterParse {
        var op: String? = null
        var text = rest.trim()
        DATE_OP.find(text)?.let {
            op = it.groupValues[1].lowercase()
            text = it.groupValues[2]
        }
        var expr = DateExpressions.parseRange(text)
        if (expr == null && (op == "in" || op == "on")) {
            // e.g. "due in two weeks": the "in" belongs to the date.
            expr = DateExpressions.parseRange("$op $text")
            if (expr != null) op = null
        }
        if (expr == null) return FilterParse.Err("Invalid or unsupported date in: $raw")
        val warnings = mutableListOf<String>()
        if (DateExpressions.normalise(text).startsWith("within ")) {
            warnings += "'$raw' is read as a single day ($field on the date ${text.trim().removePrefix("within").trim()} " +
                "from today), as Tasks' date parser does, not as a range. For a range use: " +
                "($field on or after today) AND ($field on or before in ${text.trim().removePrefix("within").trim()})"
        }
        val range = expr
        val operator = op
        val matches: (LocalDate, DateRange) -> Boolean = when (operator) {
            "before" -> { d, r -> d < r.start }
            "after" -> { d, r -> d > r.end }
            "on or before", "in or before" -> { d, r -> d <= r.end }
            "on or after", "in or after" -> { d, r -> d >= r.start }
            else -> { d, r -> d >= r.start && d <= r.end }
        }
        val filter = TaskFilter { t, c ->
            val r = range(c.today) ?: return@TaskFilter false
            if (field == "happens") {
                listOf(t.start, t.scheduled, t.due).mapNotNull { it.valid }.any { matches(it, r) }
            } else {
                when (val d = dateOf(t, field)) {
                    null -> field == "starts" // Tasks: start filters include tasks with no start date
                    is TaskDate.Invalid -> false
                    is TaskDate.Valid -> matches(d.date, r)
                }
            }
        }
        return FilterParse.Ok(filter, warnings)
    }

    /** A JavaScript-style /pattern/flags regex. */
    internal fun jsRegex(text: String): Regex? {
        val m = Regex("""^/(.*)/([a-z]*)$""").find(text.trim()) ?: return null
        val opts = mutableSetOf<RegexOption>()
        for (f in m.groupValues[2]) when (f) {
            'i' -> opts += RegexOption.IGNORE_CASE
            'm' -> opts += RegexOption.MULTILINE
            's' -> opts += RegexOption.DOT_MATCHES_ALL
            'g', 'u', 'y', 'd', 'v' -> Unit
            else -> return null
        }
        return try {
            Regex(m.groupValues[1], opts)
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- sorting

    private fun cmpDate(a: TaskDate?, b: TaskDate?): Int {
        fun rank(d: TaskDate?) = when (d) { is TaskDate.Invalid -> 0; is TaskDate.Valid -> 1; null -> 2 }
        val r = rank(a).compareTo(rank(b))
        if (r != 0) return r
        return if (a is TaskDate.Valid && b is TaskDate.Valid) a.date.compareTo(b.date) else 0
    }

    private val STATUS_TYPE_ORDER = listOf(
        StatusType.IN_PROGRESS, StatusType.TODO, StatusType.DONE, StatusType.CANCELLED, StatusType.NON_TASK,
    )

    internal fun sorterFor(field: String, reverse: Boolean, tagIndex: Int = 1): Sorter? {
        val c: ((VaultTask, VaultTask, EvalContext) -> Int) = when (field) {
            "status" -> { a, b, _ -> a.isDone.compareTo(b.isDone) }
            "status.type" -> { a, b, _ ->
                STATUS_TYPE_ORDER.indexOf(a.statusType).compareTo(STATUS_TYPE_ORDER.indexOf(b.statusType))
            }
            "status.name" -> { a, b, _ -> Text.natural(a.statusName, b.statusName) }
            "due", "scheduled", "start", "created", "done", "cancelled" -> { a, b, _ ->
                cmpDate(dateOf(a, field), dateOf(b, field))
            }
            "happens" -> { a, b, _ ->
                cmpDate(a.happens?.let { TaskDate.Valid(it) }, b.happens?.let { TaskDate.Valid(it) })
            }
            "priority" -> { a, b, _ -> a.priority.ordinal.compareTo(b.priority.ordinal) }
            "urgency" -> { a, b, c -> Urgency.of(b, c.today).compareTo(Urgency.of(a, c.today)) }
            "description" -> { a, b, _ -> Text.natural(Text.cleanDescription(a.description), Text.cleanDescription(b.description)) }
            "path" -> { a, b, _ -> Text.natural(a.path, b.path) }
            "filename" -> { a, b, _ -> Text.natural(a.filename, b.filename) }
            "heading" -> { a, b, _ ->
                when {
                    a.heading == null && b.heading == null -> 0
                    a.heading == null -> -1
                    b.heading == null -> 1
                    else -> Text.natural(a.heading, b.heading)
                }
            }
            "tag" -> { a, b, _ ->
                val ta = a.tags.getOrNull(tagIndex - 1)
                val tb = b.tags.getOrNull(tagIndex - 1)
                when {
                    ta == null && tb == null -> 0
                    ta == null -> 1
                    tb == null -> -1
                    else -> Text.natural(ta.lowercase(), tb.lowercase())
                }
            }
            "id" -> { a, b, _ -> Text.natural(a.id ?: "", b.id ?: "") }
            "recurring" -> { a, b, _ -> b.isRecurring.compareTo(a.isRecurring) }
            "random" -> { a, b, c ->
                val ha = (c.today.toString() + a.description).hashCode()
                val hb = (c.today.toString() + b.description).hashCode()
                ha.compareTo(hb)
            }
            else -> return null
        }
        return Sorter(field, reverse, c)
    }

    /** Tasks appends these to every query. */
    internal val DEFAULT_SORT: List<Sorter> =
        listOf("status.type", "urgency", "due", "priority", "path").map { sorterFor(it, false)!! }

    private fun parseSort(line: String, lower: String): Result<Pair<Sorter, String?>> {
        val tokens = lower.removePrefix("sort by").trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return Result.failure(IllegalArgumentException("Invalid sort: $line"))
        val field = tokens[0]
        if (field == "function") return Result.failure(IllegalArgumentException("Unsupported: sort by function: $line"))
        var reverse = false
        var tagIndex = 1
        val ignored = mutableListOf<String>()
        for (tok in tokens.drop(1)) when {
            tok == "reverse" -> reverse = true
            field == "tag" && tok.toIntOrNull() != null -> tagIndex = tok.toInt().coerceAtLeast(1)
            else -> ignored += tok
        }
        val s = sorterFor(field, reverse, tagIndex)
            ?: return Result.failure(IllegalArgumentException("Unsupported sort field: $line"))
        val warning = if (ignored.isEmpty()) null else {
            val extra = ignored.joinToString(" ")
            "'$line': '$extra' ignored (Tasks reads 'sort by $field' and ignores the rest; " +
                "ascending is the default, add 'reverse' for descending)"
        }
        return Result.success(s to warning)
    }

    // ---------------------------------------------------------------- grouping

    private fun dateGroup(d: TaskDate?, label: String): GroupKey = when (d) {
        null -> GroupKey("No $label date", 2.0)
        is TaskDate.Invalid -> GroupKey("Invalid $label date", 0.0)
        is TaskDate.Valid -> GroupKey(
            d.date.toString() + " " + d.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH),
            1.0, d.date.toString(),
        )
    }

    private val PRIORITY_NAMES = mapOf(
        Priority.HIGHEST to "Highest priority", Priority.HIGH to "High priority",
        Priority.MEDIUM to "Medium priority", Priority.NONE to "Normal priority",
        Priority.LOW to "Low priority", Priority.LOWEST to "Lowest priority",
    )

    internal fun grouperFor(field: String, reverse: Boolean): Grouper? {
        val k: (VaultTask, EvalContext) -> List<GroupKey> = when (field) {
            "status" -> { t, _ -> listOf(GroupKey(if (t.isDone) "Done" else "Todo")) }
            "status.type" -> { t, _ ->
                listOf(GroupKey(t.statusType.name, STATUS_TYPE_ORDER.indexOf(t.statusType).toDouble()))
            }
            "status.name" -> { t, _ -> listOf(GroupKey(t.statusName)) }
            "due", "scheduled", "start", "created", "done", "cancelled" -> { t, _ ->
                listOf(dateGroup(dateOf(t, field), field))
            }
            "happens" -> { t, _ -> listOf(dateGroup(t.happens?.let { TaskDate.Valid(it) }, "happens")) }
            "priority" -> { t, _ -> listOf(GroupKey(PRIORITY_NAMES.getValue(t.priority), t.priority.ordinal.toDouble())) }
            "urgency" -> { t, c ->
                val u = Urgency.of(t, c.today)
                listOf(GroupKey(String.format(Locale.ROOT, "%.2f", u), -u))
            }
            "path" -> { t, _ -> listOf(GroupKey(t.path.removeSuffix(".md"))) }
            "folder" -> { t, _ -> listOf(GroupKey(t.folder)) }
            "root" -> { t, _ -> listOf(GroupKey(t.root)) }
            "filename" -> { t, _ -> listOf(GroupKey(t.filenameWithoutExtension)) }
            "backlink" -> { t, _ ->
                val name = t.filenameWithoutExtension
                val h = t.heading
                listOf(GroupKey(if (h == null || h == name) name else "$name > $h"))
            }
            "heading" -> { t, _ -> listOf(GroupKey(t.heading ?: "(No heading)")) }
            "tags" -> { t, _ ->
                if (t.tags.isEmpty()) listOf(GroupKey("(No tags)")) else t.tags.distinct().map { GroupKey(it) }
            }
            "recurring" -> { t, _ ->
                listOf(if (t.isRecurring) GroupKey("Recurring", 0.0) else GroupKey("Not Recurring", 1.0))
            }
            "recurrence" -> { t, _ -> listOf(GroupKey(t.recurrence ?: "None")) }
            "id" -> { t, _ -> listOf(GroupKey(t.id ?: "No id")) }
            else -> return null
        }
        return Grouper(field, reverse, k)
    }

    private fun parseGroup(line: String, lower: String): Result<Pair<Grouper, String?>> {
        val tokens = lower.removePrefix("group by").trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return Result.failure(IllegalArgumentException("Invalid group: $line"))
        val field = tokens[0]
        if (field == "function") return Result.failure(IllegalArgumentException("Unsupported: group by function: $line"))
        val reverse = "reverse" in tokens.drop(1)
        val ignored = tokens.drop(1).filter { it != "reverse" }
        val g = grouperFor(field, reverse)
            ?: return Result.failure(IllegalArgumentException("Unsupported group field: $line"))
        val warning = if (ignored.isEmpty()) null else "'$line': '${ignored.joinToString(" ")}' ignored"
        return Result.success(g to warning)
    }
}

/** `{{query.file.*}}` placeholders. */
internal object Placeholders {
    private val re = Regex("""\{\{\s*query\.file\.(\w+)\s*}}""")

    fun fill(line: String, path: String?): String? {
        if (!re.containsMatchIn(line)) return line
        if (path == null) return null
        val filename = path.substringAfterLast('/')
        val values = mapOf(
            "path" to path,
            "pathWithoutExtension" to path.removeSuffix(".md"),
            "root" to if ('/' in path) path.substringBefore('/') + "/" else "/",
            "folder" to if ('/' in path) path.substringBeforeLast('/') + "/" else "/",
            "filename" to filename,
            "filenameWithoutExtension" to filename.removeSuffix(".md"),
        )
        var failed = false
        val out = re.replace(line) { m -> values[m.groupValues[1]] ?: run { failed = true; m.value } }
        return if (failed) null else out
    }
}

internal object Text {
    private val chunk = Regex("""\d+|\D+""")

    /** Roughly `localeCompare(b, undefined, {numeric: true})`: case-insensitive, numbers by value. */
    fun natural(a: String, b: String): Int {
        val ca = chunk.findAll(a).map { it.value }.toList()
        val cb = chunk.findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(ca.size, cb.size)) {
            val x = ca[i]
            val y = cb[i]
            val r = if (x[0].isDigit() && y[0].isDigit()) {
                x.trimStart('0').length.compareTo(y.trimStart('0').length).takeIf { it != 0 }
                    ?: x.trimStart('0').compareTo(y.trimStart('0'))
            } else {
                x.lowercase().compareTo(y.lowercase())
            }
            if (r != 0) return r
        }
        val r = ca.size.compareTo(cb.size)
        if (r != 0) return r
        // Tie-break like localeCompare: lowercase before uppercase.
        return b.compareTo(a).let { if (a.equals(b, ignoreCase = true)) it else 0 }
    }

    private val leadingLink = Regex("""^\[\[?([^\]]*)]]?""")
    private val leadingBold = Regex("""^\*\*?([^*]*)\*\*?""")
    private val leadingUnderscore = Regex("""^__?([^_]*)__?""")
    private val leadingHighlight = Regex("""^==?([^=]*)==""")

    /** Sort descriptions by the visible text of a leading link, bold/italic or highlight. */
    fun cleanDescription(d: String): String {
        var s = d
        leadingLink.find(s)?.let { m ->
            val inner = m.groupValues[1]
            s = inner.substring(inner.indexOf('|') + 1) + s.substring(m.range.last + 1)
        }
        leadingBold.find(s)?.let { m -> s = m.groupValues[1] + s.substring(m.range.last + 1) }
        leadingUnderscore.find(s)?.let { m -> s = m.groupValues[1] + s.substring(m.range.last + 1) }
        leadingHighlight.find(s)?.let { m -> s = m.groupValues[1] + s.substring(m.range.last + 1) }
        return s
    }
}

/**
 * Boolean combinations (Tasks 7+): every filter inside one delimiter type, operators
 * NOT > XOR > AND > OR, case-sensitive.
 */
internal class BooleanParser(
    private val s: String,
    private val leaf: (String) -> TaskFilter,
) {
    private var pos = 0
    private val pairs = mapOf('(' to ')', '[' to ']', '{' to '}', '"' to '"')
    private val open: Char
    private val close: Char

    init {
        val first = s.firstOrNull { it in pairs.keys } ?: throw IllegalArgumentException("no delimiters")
        open = first
        close = pairs.getValue(first)
    }

    fun parse(): TaskFilter {
        val e = parseOr()
        skipWs()
        if (pos != s.length) throw IllegalArgumentException("malformed boolean query")
        return e
    }

    private fun skipWs() {
        while (pos < s.length && s[pos].isWhitespace()) pos++
    }

    private fun isKeywordAt(i: Int, word: String): Boolean {
        if (!s.startsWith(word, i)) return false
        val after = i + word.length
        return after < s.length && (s[after].isWhitespace() || s[after] in pairs.keys)
    }

    private fun keyword(word: String): Boolean {
        skipWs()
        if (!isKeywordAt(pos, word)) return false
        pos += word.length
        return true
    }

    private fun parseOr(): TaskFilter {
        var left = parseAnd()
        while (keyword("OR")) {
            val l = left
            val r = parseAnd()
            left = TaskFilter { t, c -> l.test(t, c) || r.test(t, c) }
        }
        return left
    }

    private fun parseAnd(): TaskFilter {
        var left = parseXor()
        while (keyword("AND")) {
            val l = left
            val r = parseXor()
            left = TaskFilter { t, c -> l.test(t, c) && r.test(t, c) }
        }
        return left
    }

    private fun parseXor(): TaskFilter {
        var left = parseUnary()
        while (keyword("XOR")) {
            val l = left
            val r = parseUnary()
            left = TaskFilter { t, c -> l.test(t, c) != r.test(t, c) }
        }
        return left
    }

    private fun parseUnary(): TaskFilter {
        if (keyword("NOT")) {
            val inner = parseUnary()
            return TaskFilter { t, c -> !inner.test(t, c) }
        }
        return parsePrimary()
    }

    private fun parsePrimary(): TaskFilter {
        skipWs()
        if (pos >= s.length) throw IllegalArgumentException("unexpected end of line")
        val ch = s[pos]
        if (ch != open) {
            if (ch in pairs.keys) {
                throw IllegalArgumentException(
                    "all filters in a Boolean instruction must use the same delimiters: (...) or [...] or {...} or \"...\"",
                )
            }
            throw IllegalArgumentException("filters must be inside delimiters")
        }
        pos++
        var look = pos
        while (look < s.length && s[look].isWhitespace()) look++
        val nested = look < s.length && ((open != '"' && s[look] == open) || isKeywordAt(look, "NOT"))
        if (nested) {
            pos = look
            val e = parseOr()
            skipWs()
            if (pos >= s.length || s[pos] != close) throw IllegalArgumentException("missing closing delimiter")
            pos++
            return e
        }
        var j = pos
        while (j < s.length) {
            if (s[j] == close) {
                var after = j + 1
                while (after < s.length && s[after].isWhitespace()) after++
                if (after == s.length || s[after] == close ||
                    isKeywordAt(after, "AND") || isKeywordAt(after, "OR") || isKeywordAt(after, "XOR")
                ) {
                    val text = s.substring(pos, j).trim()
                    pos = j + 1
                    return leaf(text)
                }
            }
            j++
        }
        throw IllegalArgumentException("missing closing delimiter")
    }
}

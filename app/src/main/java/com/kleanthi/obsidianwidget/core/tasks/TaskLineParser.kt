package com.kleanthi.obsidianwidget.core.tasks

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

internal enum class FieldKind {
    PRIORITY, START, SCHEDULED, DUE, DONE, CANCELLED, CREATED, RECURRENCE, ON_COMPLETION,
    ID, DEPENDS_ON, TAG, BLOCK_LINK,
}

/** One signifier found at the end of a task line. Offsets are into the whole line. */
internal data class FieldMatch(
    val kind: FieldKind,
    /** Start of the field (the emoji, or '#' for tags, or '^' for block links). */
    val start: Int,
    val end: Int,
    val value: String,
    val valueStart: Int,
    val valueEnd: Int,
)

/** The structure of a task line, as Tasks reads it with the emoji format. */
internal data class ParsedTaskLine(
    val line: String,
    val indent: String,
    val marker: String,
    /** Index of the status symbol in [line]. */
    val symbolIndex: Int,
    val symbol: Char,
    /** Index in [line] where the body (text after "[x] ") starts. */
    val bodyStart: Int,
    /** Fields from right to left, as found. */
    val fields: List<FieldMatch>,
    val description: String,
) {
    fun all(kind: FieldKind) = fields.filter { it.kind == kind }

    /** Tasks reads right to left and the leftmost occurrence of a field wins. */
    fun last(kind: FieldKind) = fields.lastOrNull { it.kind == kind }
}

object TaskLineParser {
    private val taskRe = Regex("""^([\s>]*)([-*+]|\d+[.)])\s+\[(.)\]""")
    private const val VS = "\uFE0F?"
    private const val DATE = """(\d{4}-\d{2}-\d{2})"""

    private val patterns: List<Pair<FieldKind, Regex>> = listOf(
        FieldKind.PRIORITY to Regex("""(🔺|⏫|🔼|🔽|⏬)$VS$"""),
        FieldKind.START to Regex("""🛫$VS *$DATE$"""),
        FieldKind.SCHEDULED to Regex("""(?:⏳|⌛)$VS *$DATE$"""),
        FieldKind.DUE to Regex("""(?:📅|📆|🗓)$VS *$DATE$"""),
        FieldKind.DONE to Regex("""✅$VS *$DATE$"""),
        FieldKind.CANCELLED to Regex("""❌$VS *$DATE$"""),
        FieldKind.CREATED to Regex("""➕$VS *$DATE$"""),
        FieldKind.RECURRENCE to Regex("""🔁$VS *([a-zA-Z0-9, !]+)$"""),
        FieldKind.ON_COMPLETION to Regex("""🏁$VS *([a-zA-Z]+)$"""),
        FieldKind.DEPENDS_ON to Regex("""⛔$VS *([a-zA-Z0-9_-]+(?: *, *[a-zA-Z0-9_-]+)*)$"""),
        FieldKind.ID to Regex("""🆔$VS *([a-zA-Z0-9_-]+)$"""),
        FieldKind.TAG to Regex("""(?:^|\s)(#[^\s!@#$%^&*(),.?":{}|<>]+)$"""),
    )
    private val blockLinkRe = Regex("""\s(\^[a-zA-Z0-9-]+)$""")
    internal val tagRe = Regex("""(?:^|\s)(#[^\s!@#$%^&*(),.?":{}|<>]+)""")
    private val headingRe = Regex("""^#{1,6}\s+(.*?)(?:\s+#+)?\s*$""")
    private val leadRe = Regex("""^[\s>]*""")
    private val fenceRe = Regex("""^(`{3,}|~{3,})""")
    private val strictDate = DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT)

    internal fun toTaskDate(raw: String): TaskDate = try {
        TaskDate.Valid(LocalDate.parse(raw, strictDate))
    } catch (e: Exception) {
        TaskDate.Invalid(raw)
    }

    /** Parse the structure of one task line, or null if it is not a task line. */
    internal fun parseStructure(line: String): ParsedTaskLine? {
        val m = taskRe.find(line) ?: return null
        val symbolIndex = m.groups[3]!!.range.first
        var bodyStart = m.range.last + 1
        while (bodyStart < line.length && line[bodyStart].isWhitespace()) bodyStart++
        val fields = mutableListOf<FieldMatch>()
        var end = line.trimEnd().length.coerceAtLeast(bodyStart)

        blockLinkRe.find(line.substring(bodyStart, end))?.let { b ->
            val g = b.groups[1]!!.range
            fields += FieldMatch(FieldKind.BLOCK_LINK, bodyStart + g.first, bodyStart + g.last + 1,
                b.groupValues[1], bodyStart + g.first, bodyStart + g.last + 1)
            end = bodyStart + b.range.first
        }
        val trailingTags = mutableListOf<String>()
        var runs = 0
        while (runs++ < 40) {
            while (end > bodyStart && line[end - 1].isWhitespace()) end--
            if (end <= bodyStart) break
            val sub = line.substring(bodyStart, end)
            var matched = false
            for ((kind, re) in patterns) {
                val f = re.find(sub) ?: continue
                val g = f.groups[1]
                val fieldStart = if (kind == FieldKind.TAG) bodyStart + g!!.range.first else bodyStart + f.range.first
                val value = g?.value?.trim() ?: f.value
                val vs = if (g != null) bodyStart + g.range.first else fieldStart
                val ve = if (g != null) bodyStart + g.range.last + 1 else bodyStart + f.range.last + 1
                fields += FieldMatch(kind, fieldStart, bodyStart + f.range.last + 1, value, vs, ve)
                if (kind == FieldKind.TAG) trailingTags += value
                end = bodyStart + f.range.first
                matched = true
                break
            }
            if (!matched) break
        }
        val core = line.substring(bodyStart, end.coerceAtLeast(bodyStart)).trim()
        val description = (listOf(core) + trailingTags.asReversed()).filter { it.isNotEmpty() }.joinToString(" ")
        return ParsedTaskLine(
            line = line,
            indent = m.groupValues[1],
            marker = m.groupValues[2],
            symbolIndex = symbolIndex,
            symbol = line[symbolIndex],
            bodyStart = bodyStart,
            fields = fields,
            description = description,
        )
    }

    /** Parse one line into a task, or null if it is not a task line. */
    fun parseLine(path: String, lineNumber: Int, line: String, heading: String? = null): VaultTask? {
        val clean = line.removeSuffix("\r")
        val p = parseStructure(clean) ?: return null
        fun date(kind: FieldKind) = p.last(kind)?.let { toTaskDate(it.value) }
        val priority = when (p.last(FieldKind.PRIORITY)?.value?.removeSuffix("\uFE0F")) {
            "🔺" -> Priority.HIGHEST
            "⏫" -> Priority.HIGH
            "🔼" -> Priority.MEDIUM
            "🔽" -> Priority.LOW
            "⏬" -> Priority.LOWEST
            else -> Priority.NONE
        }
        return VaultTask(
            path = path,
            lineNumber = lineNumber,
            originalMarkdown = clean,
            indent = p.indent,
            statusSymbol = p.symbol,
            statusType = Statuses.typeOf(p.symbol),
            description = p.description,
            tags = tagRe.findAll(p.description).map { it.groupValues[1] }.toList(),
            priority = priority,
            due = date(FieldKind.DUE),
            scheduled = date(FieldKind.SCHEDULED),
            start = date(FieldKind.START),
            created = date(FieldKind.CREATED),
            done = date(FieldKind.DONE),
            cancelled = date(FieldKind.CANCELLED),
            recurrence = p.last(FieldKind.RECURRENCE)?.value,
            id = p.last(FieldKind.ID)?.value,
            dependsOn = p.last(FieldKind.DEPENDS_ON)?.value
                ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
            heading = heading,
            isSubItem = isSubItem(p.indent),
        )
    }

    /** Tasks' `exclude sub-items` rule: indented, ignoring a quote/callout prefix. */
    internal fun isSubItem(indent: String): Boolean {
        if (indent.isEmpty()) return false
        val gt = indent.lastIndexOf('>')
        if (gt == -1) return true
        val rest = indent.substring(gt + 1)
        return !(rest.isEmpty() || rest == " ")
    }

    /** Every task in one file. Skips YAML frontmatter (a second block right after it too) and fenced code. */
    fun parseFile(path: String, content: String): List<VaultTask> {
        val lines = content.split("\n").map { it.removeSuffix("\r") }
        val skip = BooleanArray(lines.size)
        if (lines.isNotEmpty() && lines[0].trim() == "---") {
            val close = (1 until lines.size).firstOrNull { lines[it].trim() == "---" || lines[it].trim() == "..." }
            if (close != null) {
                for (i in 0..close) skip[i] = true
                var k = close + 1
                while (k < lines.size && lines[k].isBlank()) k++
                if (k < lines.size && lines[k].trim() == "---") {
                    val close2 = (k + 1 until lines.size).firstOrNull { lines[it].trim() == "---" }
                    if (close2 != null) for (i in k..close2) skip[i] = true
                }
            }
        }
        val out = mutableListOf<VaultTask>()
        var heading: String? = null
        var fenceChar = ' '
        var fenceLen = 0
        for ((i, line) in lines.withIndex()) {
            if (skip[i]) continue
            val stripped = line.replace(leadRe, "")
            val fence = fenceRe.find(stripped)
            if (fenceLen > 0) {
                if (fence != null && fence.value[0] == fenceChar && fence.value.length >= fenceLen &&
                    stripped.substring(fence.value.length).isBlank()
                ) fenceLen = 0
                continue
            }
            if (fence != null) {
                fenceChar = fence.value[0]
                fenceLen = fence.value.length
                continue
            }
            val h = headingRe.find(line)
            if (h != null) {
                heading = h.groupValues[1].trim()
                continue
            }
            parseLine(path, i, line, heading)?.let { out += it }
        }
        return out
    }
}

package com.kleanthi.obsidianwidget.core.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TaskLineParserTest {
    private fun d(s: String) = TaskDate.Valid(LocalDate.parse(s))
    private fun parse(line: String) = TaskLineParser.parseLine("a.md", 0, line)!!

    @Test fun `real open task from the vault`() {
        val line = "- [ ] Move the freezer to the new space by Saturday #owner/jeff #source/voice #task " +
            "➕ 2026-12-13 📅 2026-12-19 🆔 mxmtrocn"
        val t = parse(line)
        assertEquals(StatusType.TODO, t.statusType)
        assertEquals(' ', t.statusSymbol)
        assertEquals("Move the freezer to the new space by Saturday #owner/jeff #source/voice #task", t.description)
        assertEquals(listOf("#owner/jeff", "#source/voice", "#task"), t.tags)
        assertEquals(d("2026-12-13"), t.created)
        assertEquals(d("2026-12-19"), t.due)
        assertEquals("mxmtrocn", t.id)
        assertEquals(Priority.NONE, t.priority)
        assertEquals(line, t.originalMarkdown)
        assertEquals("", t.indent)
        assertFalse(t.isSubItem)
    }

    @Test fun `real done task from the vault`() {
        val t = parse("- [x] Clean Unused Headings in Daily Log ✅ 2026-11-28 🆔 mxkk1z45")
        assertEquals(StatusType.DONE, t.statusType)
        assertEquals("Clean Unused Headings in Daily Log", t.description)
        assertEquals(d("2026-11-28"), t.done)
        assertEquals("mxkk1z45", t.id)
    }

    @Test fun `all fields, priorities and variation selectors`() {
        val t = parse(
            "- [/] Do stuff 🔺 🔁 every week when done ➕ 2026-01-01 🛫 2026-01-02 ⏳️ 2026-01-03 " +
                "📅 2026-01-04 ❌ 2026-01-05 ✅ 2026-01-06 ⛔ abc,def 🆔 xyz ^blk",
        )
        assertEquals(StatusType.IN_PROGRESS, t.statusType)
        assertEquals("Do stuff", t.description)
        assertEquals(Priority.HIGHEST, t.priority)
        assertEquals("every week when done", t.recurrence)
        assertEquals(d("2026-01-02"), t.start)
        assertEquals(d("2026-01-03"), t.scheduled)
        assertEquals(d("2026-01-04"), t.due)
        assertEquals(d("2026-01-05"), t.cancelled)
        assertEquals(d("2026-01-06"), t.done)
        assertEquals(listOf("abc", "def"), t.dependsOn)
        assertEquals("xyz", t.id)
        assertEquals(Priority.HIGH, parse("- [ ] a ⏫").priority)
        assertEquals(Priority.MEDIUM, parse("- [ ] a 🔼").priority)
        assertEquals(Priority.LOW, parse("- [ ] a 🔽").priority)
        assertEquals(Priority.LOWEST, parse("- [ ] a ⏬️").priority)
        assertEquals(d("2026-02-02"), parse("- [ ] a 🗓️ 2026-02-02").due)
    }

    @Test fun `tags interleaved with fields move to the end of the description`() {
        val t = parse("- [ ] Do stuff  ⏫  #tag1 ✅ 2022-08-12 #tag2/sub-tag ")
        assertEquals("Do stuff #tag1 #tag2/sub-tag", t.description)
        assertEquals(Priority.HIGH, t.priority)
        assertEquals(listOf("#tag1", "#tag2/sub-tag"), t.tags)
    }

    @Test fun `field in the middle of the text is not a field`() {
        val t = parse("- [ ] due 📅 2026-01-01 then more words")
        assertNull(t.due)
        assertEquals("due 📅 2026-01-01 then more words", t.description)
    }

    @Test fun `invalid dates are kept as invalid`() {
        assertEquals(TaskDate.Invalid("2026-02-30"), parse("- [ ] a 📅 2026-02-30").due)
    }

    @Test fun `statuses and list markers`() {
        assertEquals(StatusType.DONE, parse("* [X] a").statusType)
        assertEquals(StatusType.CANCELLED, parse("+ [-] a").statusType)
        assertEquals(StatusType.TODO, parse("1. [?] a").statusType)
        assertEquals(StatusType.TODO, parse("2) [ ] a").statusType)
        assertNull(TaskLineParser.parseLine("a.md", 0, "just text"))
        assertNull(TaskLineParser.parseLine("a.md", 0, "- not a task"))
    }

    @Test fun `sub-items and callouts`() {
        assertTrue(parse("    - [ ] child").isSubItem)
        assertEquals("    ", parse("    - [ ] child").indent)
        assertFalse(parse("> - [ ] in callout").isSubItem)
        assertTrue(parse(">     - [ ] nested in callout").isSubItem)
    }

    @Test fun `parseFile skips double frontmatter and code blocks, keeps absolute lines and headings`() {
        val content = listOf(
            "---", // 0
            "date: 2026-12-18", // 1
            "---", // 2
            "", // 3
            "---", // 4
            "- [ ] not a task in second block", // 5
            "---", // 6
            "# Today", // 7
            "- [ ] first 📅 2026-12-18", // 8
            "```", // 9
            "- [ ] in code", // 10
            "```", // 11
            "## Later ##", // 12
            "\t- [x] second", // 13
            "~~~tasks", // 14
            "not done", // 15
            "~~~", // 16
        ).joinToString("\r\n")
        val tasks = TaskLineParser.parseFile("01 Daily/2026-12-18.md", content)
        assertEquals(listOf(8, 13), tasks.map { it.lineNumber })
        assertEquals(listOf("Today", "Later"), tasks.map { it.heading })
        assertEquals("- [ ] first 📅 2026-12-18", tasks[0].originalMarkdown)
        assertTrue(tasks[1].isSubItem)
    }

    @Test fun `parseFile without frontmatter has null heading`() {
        val tasks = TaskLineParser.parseFile("x.md", "- [ ] a\n---\n- [ ] b")
        assertEquals(listOf(0, 2), tasks.map { it.lineNumber })
        assertNull(tasks[0].heading)
    }
}

package com.kleanthi.obsidianwidget.core

import com.kleanthi.obsidianwidget.core.tasks.QueryEngine
import com.kleanthi.obsidianwidget.core.tasks.QueryParser
import com.kleanthi.obsidianwidget.core.tasks.TaskLineParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class QueryRowsTest {
    private val today = LocalDate.of(2026, 12, 18)

    private val vault = TaskLineParser.parseFile("10 Areas/Home.md", """
        |# Home
        |- [ ] Go food shopping #owner/jeff #task ➕ 2026-12-18 📅 2026-12-18
        |- [ ] Call the office #owner/jeff #task 📅 2026-12-16
        |- [ ] Move the freezer #owner/jeff #task 📅 2026-12-19
        |- [ ] Someone else's #owner/nadia 📅 2026-12-17
        |- [x] Old one #owner/jeff 📅 2026-12-10 ✅ 2026-12-11
        |- [ ] No date #owner/jeff
    """.trimMargin()) + TaskLineParser.parseFile("01 Daily/2026-12-18.md", "- [ ] Morning Review\n")

    private fun rows(q: String): List<QueryRows.Row> {
        val query = QueryParser.parse(q)
        return QueryRows.build(QueryEngine.run(query, vault, today), query.hideOptions, today)
    }

    @Test fun `todays tasks query lists overdue and due-today jeff tasks by due date`() {
        val r = rows("not done\ndue before tomorrow\ntags include #owner/jeff \nsort by due")
        val tasks = r.filterIsInstance<QueryRows.Row.Task>()
        assertEquals(listOf("Call the office #owner/jeff #task", "Go food shopping #owner/jeff #task"),
            tasks.map { it.text })
        assertTrue(tasks[0].overdue)
        assertFalse(tasks[1].overdue)
        assertEquals("📅 2026-12-16  ·  Home › Home", tasks[0].meta)
        assertEquals(QueryRows.Row.Count("2 tasks"), r.last())
        assertTrue(r.none { it is QueryRows.Row.Warning })
    }

    @Test fun `hide options drop meta parts and count`() {
        val r = rows("not done\ndue before tomorrow\nhide backlink\nhide due date\nhide tags\nhide task count")
        val t = r.filterIsInstance<QueryRows.Row.Task>()
        assertTrue(t.isNotEmpty())
        t.forEach { assertEquals("", it.meta); assertFalse(it.text.contains("#")) }
        assertTrue(r.none { it is QueryRows.Row.Count })
    }

    @Test fun `limit shows n of m`() {
        val r = rows("not done\nlimit 2")
        assertEquals(2, r.count { it is QueryRows.Row.Task })
        assertTrue((r.last() as QueryRows.Row.Count).text.startsWith("2 of "))
    }

    @Test fun `no matches says so`() {
        val r = rows("due on 2030-01-01")
        assertTrue(QueryRows.Row.Empty in r)
        assertEquals(QueryRows.Row.Count("0 tasks"), r.last())
    }

    @Test fun `unsupported lines become warnings`() {
        val r = rows("not done\nfilter by function task.tags.length > 1")
        assertTrue(r.first() is QueryRows.Row.Warning)
    }

    @Test fun `groups print only changed heading levels`() {
        val r = rows("not done\nhas due date\ngroup by filename")
        val groups = r.filterIsInstance<QueryRows.Row.Group>()
        assertEquals(1, groups.size)
        assertNull(r.filterIsInstance<QueryRows.Row.Task>().firstOrNull { it.done })
    }
}

package com.kleanthi.obsidianwidget.core.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class QueryEngineTest {
    // A Friday.
    private val today = LocalDate.of(2026, 12, 18)

    private var n = 0
    private fun task(line: String, path: String = "notes/n.md", heading: String? = null): VaultTask =
        TaskLineParser.parseLine(path, n++, line, heading)!!

    private val freezer = task(
        "- [ ] Move the freezer #owner/jeff #source/voice #task ➕ 2026-12-13 📅 2026-12-19 🆔 mxmtrocn",
        "01 Daily/2026-12-13.md",
    )
    private val cleaned = task("- [x] Clean Unused Headings ✅ 2026-11-28 🆔 mxkk1z45", "01 Daily/2026-11-28.md")
    private val doneToday = task("- [x] Paid bills #owner/jeff ✅ 2026-12-18", "01 Daily/2026-12-18.md")
    private val overdue = task("- [ ] Overdue thing #owner/sam 📅 2026-12-10", "Projects/p.md", "Admin")
    private val dueToday = task("- [/] Due today 📅 2026-12-18 ⏫", "Projects/p.md", "Admin")
    private val dueLater = task("- [ ] Due later #owner/jeffrey 📅 2027-01-05 🔽", "Projects/q.md")
    private val undated = task("- [ ] No date #Owner/Jeff", "inbox.md")
    private val invalid = task("- [ ] Bad date 📅 2026-02-30", "inbox.md")
    private val cancelled = task("- [-] Dropped 📅 2026-12-01 ❌ 2026-12-02", "inbox.md")
    private val all = listOf(freezer, cleaned, doneToday, overdue, dueToday, dueLater, undated, invalid, cancelled)

    private fun run(q: String, tasks: List<VaultTask> = all) = QueryEngine.run(QueryParser.parse(q), tasks, today)
    private fun names(q: String, tasks: List<VaultTask> = all) =
        run(q, tasks).groups.flatMap { g -> g.tasks }.map { it.description.substringBefore(" #") }

    private fun assertNoErrors(q: String) {
        val parsed = QueryParser.parse(q)
        assertEquals(emptyList<String>(), parsed.errors)
    }

    // ----------------------------------------------------------- the user's queries

    @Test fun `not done`() {
        assertNoErrors("not done")
        assertEquals(
            setOf("Move the freezer", "Overdue thing", "Due today", "Due later", "No date", "Bad date"),
            names("not done").toSet(),
        )
    }

    @Test fun `done on a date`() {
        assertNoErrors("done on 2026-12-18")
        assertEquals(listOf("Paid bills"), names("done on 2026-12-18"))
    }

    @Test fun `due before tomorrow`() {
        assertNoErrors("due before tomorrow")
        assertEquals(setOf("Overdue thing", "Due today", "Dropped"), names("due before tomorrow").toSet())
    }

    @Test fun `due before an absolute date`() {
        assertEquals(setOf("Overdue thing", "Dropped"), names("due before 2026-12-18").toSet())
    }

    @Test fun `due on an absolute date`() {
        assertEquals(listOf("Due today"), names("due on 2026-12-18"))
        assertEquals(listOf("Due today"), names("due 2026-12-18"))
    }

    @Test fun `no due date`() {
        assertEquals(setOf("Clean Unused Headings", "Paid bills", "No date"), names("no due date").toSet())
    }

    @Test fun `tags include with trailing space`() {
        assertNoErrors("tags include #owner/jeff ")
        // Partial, case-insensitive: #owner/jeffrey and #Owner/Jeff match too.
        assertEquals(
            setOf("Move the freezer", "Paid bills", "Due later", "No date"),
            names("tags include #owner/jeff ").toSet(),
        )
    }

    @Test fun `sort by due puts invalid first and undated last`() {
        assertNoErrors("sort by due")
        val q = "not done\nsort by due"
        assertEquals(
            listOf("Bad date", "Overdue thing", "Due today", "Move the freezer", "Due later", "No date"),
            names(q),
        )
    }

    @Test fun `sort by due asc is read as sort by due with a warning`() {
        val parsed = QueryParser.parse("not done\nsort by due asc")
        assertEquals(emptyList<String>(), parsed.errors)
        assertEquals(1, parsed.warnings.size)
        assertEquals(names("not done\nsort by due"), names("not done\nsort by due asc"))
    }

    @Test fun `due within 7 days is chrono's single day plus a warning`() {
        val parsed = QueryParser.parse("due within 7 days")
        assertEquals(emptyList<String>(), parsed.errors)
        assertEquals(1, parsed.warnings.size)
        val t = task("- [ ] Week out 📅 2026-12-25")
        val t2 = task("- [ ] Sooner 📅 2026-12-20")
        assertEquals(listOf("Week out"), names("due within 7 days", listOf(t, t2)))
        assertEquals(1, run("due within 7 days", listOf(t)).warnings.size)
    }

    // ----------------------------------------------------------- dates

    @Test fun `date operators`() {
        val ts = listOf(task("- [ ] a 📅 2026-12-17"), task("- [ ] b 📅 2026-12-18"), task("- [ ] c 📅 2026-12-19"))
        assertEquals(listOf("a"), names("due before today", ts))
        assertEquals(listOf("c"), names("due after today", ts))
        assertEquals(listOf("a", "b"), names("due on or before today", ts))
        assertEquals(listOf("b", "c"), names("due on or after today", ts))
        assertEquals(listOf("b"), names("due today", ts))
        assertEquals(listOf("a", "b", "c"), names("due this week", ts))
        assertEquals(listOf("a", "b", "c"), names("due in 2026-12-17 2026-12-19", ts))
        assertEquals(listOf("a"), names("due before 2026-12-18 2026-12-19", ts))
        assertEquals(listOf("c"), names("due after 2026-12-17 2026-12-18", ts))
        assertEquals(listOf("b", "c"), names("due in or after 2026-12-18 2026-12-30", ts))
        assertEquals(listOf("a", "b"), names("due in or before 2026-12-01 2026-12-18", ts))
        assertEquals(emptyList<String>(), names("due next week", ts))
        assertEquals(listOf("a", "b", "c"), names("due 2026-W51", ts))
        assertEquals(listOf("a", "b", "c"), names("due 2026-12", ts))
        assertEquals(listOf("a", "b", "c"), names("due 2026-Q4", ts))
        assertEquals(listOf("a"), names("due yesterday", ts))
        assertEquals(listOf("c"), names("due in 1 day", ts))
        assertEquals(listOf("c"), names("due on next monday", listOf(task("- [ ] c 📅 2026-12-21"))))
    }

    @Test fun `other date fields, happens and starts`() {
        val s = task("- [ ] s 🛫 2026-12-20")
        val sch = task("- [ ] sch ⏳ 2026-12-17")
        val none = task("- [ ] none")
        val c = task("- [x] c ➕ 2026-12-01 ✅ 2026-12-02")
        val ts = listOf(s, sch, none, c)
        assertEquals(listOf("sch", "none", "c"), names("starts before tomorrow", ts)) // no start date matches
        assertEquals(listOf("s"), names("(starts after today) AND (has start date)", ts))
        assertEquals(listOf("sch"), names("scheduled before today", ts))
        assertEquals(listOf("sch"), names("happens before today", ts))
        assertEquals(listOf("sch", "s"), names("has happens date", ts))
        assertEquals(listOf("none", "c"), names("no happens date", ts))
        assertEquals(listOf("c"), names("created this month", ts))
        assertEquals(listOf("c"), names("done in this month", ts))
        assertEquals(listOf("c"), names("has created date", ts))
    }

    @Test fun `invalid date filters`() {
        assertEquals(listOf("Bad date"), names("due date is invalid"))
        assertEquals(emptyList<String>(), names("due on 2026-02-28", listOf(invalid)))
        assertTrue(names("has due date").contains("Bad date"))
    }

    @Test fun `bad date in a filter is an error`() {
        val q = QueryParser.parse("due on 2026-02-30\ndue sometime soon")
        assertEquals(2, q.errors.size)
        // The bad lines are ignored, not applied.
        assertEquals(all.size, QueryEngine.run(q, all, today).totalMatched)
    }

    // ----------------------------------------------------------- other filters

    @Test fun `status filters`() {
        assertEquals(listOf("Due today"), names("status.type is IN_PROGRESS"))
        assertEquals(listOf("Dropped"), names("status.type is cancelled"))
        assertEquals(8, names("status.type is not cancelled").size)
        assertEquals(setOf("Clean Unused Headings", "Paid bills", "Dropped"), names("done").toSet())
        assertEquals(listOf("Due today"), names("status.name includes progress"))
        assertTrue(QueryParser.parse("status.symbol is x").errors.single().startsWith("Unsupported"))
    }

    @Test fun `text filters`() {
        assertEquals(listOf("Move the freezer"), names("description includes FREEZER"))
        assertEquals(8, names("description does not include freezer").size)
        assertEquals(listOf("Move the freezer"), names("description regex matches /^Move/"))
        assertEquals(emptyList<String>(), names("description regex matches /^move/"))
        assertEquals(listOf("Move the freezer"), names("description regex matches /^move/i"))
        assertEquals(setOf("Overdue thing", "Due today", "Due later"), names("path includes projects/").toSet())
        assertEquals(setOf("Overdue thing", "Due today", "Due later"), names("folder includes Projects").toSet())
        assertEquals(setOf("Overdue thing", "Due today", "Due later"), names("root includes Projects/").toSet())
        assertEquals(setOf("Overdue thing", "Due today"), names("filename includes p.md").toSet())
        assertEquals(setOf("Overdue thing", "Due today"), names("heading includes admin").toSet())
        assertEquals(7, names("heading does not include admin").size)
        assertEquals(listOf("Move the freezer"), names("id includes mxmt"))
        assertEquals(listOf("Clean Unused Headings"), names("id regex matches /z45$/"))
        assertTrue(QueryParser.parse("description regex matches no-slashes").errors.isNotEmpty())
    }

    @Test fun `tag rules`() {
        val home = task("- [ ] h #home")
        val loc = task("- [ ] l #location/home")
        val foo = task("- [ ] f #foo/bar #foo-bar")
        val ts = listOf(home, loc, foo)
        assertEquals(listOf("h"), names("tags include #home", ts).map { it.substringBefore(' ') })
        assertEquals(listOf("h", "l"), names("tag includes home", ts).map { it.substringBefore(' ') })
        assertEquals(listOf("f"), names("tags include foo", ts).map { it.substringBefore(' ') })
        assertEquals(listOf("l", "f"), names("tags do not include #home", ts).map { it.substringBefore(' ') })
        assertEquals(listOf("h"), names("tag regex matches /#home$/", ts).map { it.substringBefore(' ') })
        assertEquals(listOf("h", "l", "f"), names("has tags", ts).map { it.substringBefore(' ') })
        assertEquals(setOf("Clean Unused Headings", "Due today", "Bad date", "Dropped"), names("no tags").toSet())
    }

    @Test fun `priority filters`() {
        assertEquals(listOf("Due today"), names("priority is high"))
        assertEquals(listOf("Due today"), names("priority is above none"))
        assertEquals(listOf("Due later"), names("priority is below none"))
        assertEquals(setOf("Due today", "Due later"), names("priority is not none").toSet())
        assertEquals(7, names("priority is none").size)
    }

    @Test fun `recurrence, ids, dependencies and sub-items`() {
        val rec = task("- [ ] r 🔁 every week 📅 2026-12-18")
        val blocker = task("- [ ] blocker 🆔 b1")
        val blockedT = task("- [ ] blocked ⛔ b1")
        val doneBlocker = task("- [x] done blocker 🆔 b2")
        val notBlocked = task("- [ ] waits on done ⛔ b2")
        val child = task("    - [ ] child")
        val ts = listOf(rec, blocker, blockedT, doneBlocker, notBlocked, child)
        assertEquals(listOf("r"), names("is recurring", ts))
        assertEquals(5, names("is not recurring", ts).size)
        assertEquals(listOf("r"), names("recurrence includes week", ts))
        assertEquals(listOf("blocker", "done blocker"), names("has id", ts))
        assertEquals(listOf("blocked", "waits on done"), names("has depends on", ts))
        assertEquals(listOf("blocker"), names("is blocking", ts))
        assertEquals(listOf("blocked"), names("is blocked", ts))
        assertEquals(5, names("is not blocked", ts).size)
        assertEquals(5, names("exclude sub-items", ts).size)
    }

    // ----------------------------------------------------------- boolean

    @Test fun `boolean combinations`() {
        assertEquals(setOf("Overdue thing", "Dropped", "No date"),
            names("(due before 2026-12-18) OR (description includes no date)").toSet())
        assertEquals(listOf("Overdue thing"), names("(due before 2026-12-18) AND NOT (done)"))
        assertEquals(listOf("Overdue thing"), names("(due before 2026-12-18) AND (not done)"))
        assertEquals(listOf("Dropped"), names("NOT (not done) AND (has due date)"))
        assertEquals(4, names("(done) OR NOT (has due date)").size)
        // XOR: exactly one.
        assertEquals(
            setOf("Clean Unused Headings", "Paid bills", "Move the freezer", "Overdue thing", "Due today", "Due later", "Bad date"),
            names("(done) XOR (has due date)").toSet(),
        )
        // All delimiter types, nesting.
        assertEquals(listOf("Overdue thing"), names("[path includes Projects] AND [due before today]"))
        assertEquals(listOf("Overdue thing"), names("{path includes Projects} AND {due before today}"))
        assertEquals(listOf("Overdue thing"), names("\"path includes Projects\" AND \"due before today\""))
        assertEquals(setOf("Overdue thing", "No date"),
            names("( (path includes Projects) AND (due before today) ) OR (path includes inbox.md) AND (no due date)").toSet())
        // Text with brackets needs a different delimiter.
        val br = task("- [ ] call (maybe)")
        assertEquals(listOf("call (maybe)"), names("[description includes (maybe)] OR [description includes nope]", listOf(br)))
    }

    @Test fun `operator precedence NOT XOR AND OR`() {
        val ts = listOf(task("- [ ] x #XX"), task("- [ ] y #YY"), task("- [ ] yz #YY #ZZ"))
        val a = names("(tag includes #XX) OR (tag includes #YY) AND (tag includes #ZZ)", ts)
        val b = names("(tag includes #XX) OR ( (tag includes #YY) AND (tag includes #ZZ) )", ts)
        assertEquals(a, b)
        assertEquals(listOf("x", "yz"), a.map { it.substringBefore(' ') })
    }

    @Test fun `bad boolean lines are errors`() {
        assertEquals(1, QueryParser.parse("\"not done\" AND (is recurring)").errors.size)
        assertEquals(1, QueryParser.parse("(description includes (maybe)) OR (description includes (perhaps))").errors.size)
        assertEquals(1, QueryParser.parse("(not done) and (is recurring)").errors.size)
        assertEquals(1, QueryParser.parse("(not done) AND (frobnicate)").errors.size)
    }

    // ----------------------------------------------------------- query text

    @Test fun `comments, blank lines, continuations and case`() {
        val q = "# a comment\n\nNOT DONE\n(due before tomorrow) OR \\\n   (no due date)\nDue BEFORE Tomorrow"
        val parsed = QueryParser.parse(q)
        // "NOT DONE" is the not-done filter (instructions are case-insensitive).
        assertEquals(emptyList<String>(), parsed.errors)
        assertEquals(setOf("Overdue thing", "Due today"), names(q).toSet())
    }

    @Test fun `unsupported lines are reported and ignored`() {
        val q = QueryParser.parse(
            "filter by function task.isDone\nsort by function task.lineNumber\ngroup by function x\n" +
                "preset this_week\nignore global query\nfrobnicate\nnot done",
        )
        assertEquals(6, q.errors.size)
        assertTrue(q.errors.all { it.isNotBlank() })
        assertEquals(6, QueryEngine.run(q, all, today).totalMatched)
    }

    @Test fun `layout options`() {
        val q = QueryParser.parse("hide edit button\nhide backlink\nshow tree\nhide due date\nshort mode\nexplain\nhide nonsense")
        assertEquals(setOf("edit button", "backlink", "urgency", "group count", "due date", "short mode"), q.hideOptions)
        assertEquals(1, q.errors.size)
        assertEquals(setOf("tree", "urgency", "group count"), QueryParser.parse("").hideOptions)
        assertTrue("short mode" !in QueryParser.parse("short mode\nfull mode").hideOptions)
    }

    @Test fun `placeholders need the query path`() {
        assertEquals(1, QueryParser.parse("path includes {{query.file.path}}").errors.size)
        val q = QueryParser.parse("path includes {{query.file.path}}", "Projects/p.md")
        assertEquals(setOf("Overdue thing", "Due today"), QueryEngine.run(q, all, today).groups.flatMap { it.tasks }
            .map { it.description.substringBefore(" #") }.toSet())
    }

    // ----------------------------------------------------------- sorting

    @Test fun `default sort is status type, urgency, due, priority, path`() {
        val order = names("")
        // IN_PROGRESS first, then TODO by urgency, then DONE, then CANCELLED.
        assertEquals("Due today", order[0])
        assertEquals(listOf("Overdue thing", "Move the freezer", "Due later"), order.subList(1, 4))
        assertEquals(setOf("No date", "Bad date"), order.subList(4, 6).toSet())
        assertEquals(setOf("Clean Unused Headings", "Paid bills"), order.subList(6, 8).toSet())
        assertEquals("Dropped", order[8])
    }

    @Test fun `urgency formula`() {
        fun u(line: String) = Urgency.of(task(line), today)
        assertEquals(12.7, u("- [ ] a 📅 2026-12-18 🔼"), 1e-9)
        assertEquals(11.0, u("- [ ] a ⏫ ⏳ 2026-12-17 🛫 2026-12-17"), 1e-9)
        assertEquals(3.0, u("- [ ] a ⏫ ⏳ 2026-12-19 🛫 2026-12-19"), 1e-9)
        assertEquals(1.95, u("- [ ] a"), 1e-9)
        assertEquals(12.0 + 1.95, u("- [ ] a 📅 2026-12-01"), 1e-9)
        assertEquals(2.4 + 1.95, u("- [ ] a 📅 2027-03-01"), 1e-9)
        assertEquals(8.34286 + 1.95, u("- [ ] a 📅 2026-12-19"), 1e-5)
    }

    @Test fun `sort fields and reverse`() {
        val ts = listOf(
            task("- [ ] b task 🔽", "z/b.md", "H2"),
            task("- [ ] A task 🔺", "a/c.md", null),
            task("- [ ] c task 10 🔁 every day 📅 2026-12-20", "m/a.md", "H1"),
            task("- [ ] c task 9", "m/a.md", "H1"),
        )
        assertEquals(listOf("A task", "b task", "c task 9", "c task 10"), names("sort by description", ts))
        assertEquals(listOf("c task 10", "c task 9", "b task", "A task"), names("sort by description reverse", ts))
        assertEquals(listOf("A task", "c task 10", "c task 9", "b task"), names("sort by priority", ts))
        assertEquals(listOf("A task", "c task 10", "c task 9", "b task"), names("sort by path", ts))
        assertEquals(listOf("c task 10", "c task 9", "b task", "A task"), names("sort by filename", ts))
        assertEquals(listOf("A task", "c task 10", "c task 9", "b task"), names("sort by heading", ts))
        assertEquals("c task 10", names("sort by recurring", ts)[0])
        assertEquals("c task 10", names("sort by due", ts)[0])
        assertEquals("c task 10", names("sort by due reverse", ts).last())
    }

    @Test fun `sort by tag and description cleaning`() {
        val ts = listOf(task("- [ ] x #b #a"), task("- [ ] y #a #c"), task("- [ ] z"))
        assertEquals(listOf("y", "x", "z"), names("sort by tag", ts).map { it.take(1) })
        assertEquals(listOf("x", "y", "z"), names("sort by tag 2", ts).map { it.take(1) })
        val links = listOf(task("- [ ] [[Zed|Alpha]] one"), task("- [ ] **Beta** two"), task("- [ ] ==Charlie=="))
        assertEquals(listOf("[[Zed|Alpha]] one", "**Beta** two", "==Charlie=="), names("sort by description", links))
    }

    @Test fun `unknown sort and group fields are errors`() {
        assertEquals(1, QueryParser.parse("sort by banana").errors.size)
        assertEquals(1, QueryParser.parse("group by banana").errors.size)
    }

    // ----------------------------------------------------------- limits and groups

    @Test fun `limits`() {
        val r = run("not done\nlimit 2")
        assertEquals(6, r.totalMatched)
        assertEquals(2, r.shown)
        assertEquals(2, run("not done\nlimit to 2 tasks").shown)
        assertEquals(0, run("limit 0").shown)
        assertTrue(run("limit 0").groups.isEmpty())
    }

    @Test fun `group by due with headings in Tasks' order`() {
        val r = run("not done\ngroup by due")
        assertEquals(
            listOf("Invalid due date", "2026-12-10 Thursday", "2026-12-18 Friday", "2026-12-19 Saturday",
                "2027-01-05 Tuesday", "No due date"),
            r.groups.map { it.headings.single() },
        )
        assertEquals(
            listOf("No due date", "2027-01-05 Tuesday", "2026-12-19 Saturday", "2026-12-18 Friday",
                "2026-12-10 Thursday", "Invalid due date"),
            run("not done\ngroup by due reverse").groups.map { it.headings.single() },
        )
    }

    @Test fun `nested groups and limit groups`() {
        val r = run("group by status\ngroup by priority\nlimit groups 1")
        assertEquals(listOf("Done", "Normal priority"), r.groups[0].headings)
        assertEquals(listOf("Todo", "High priority"), r.groups[1].headings)
        assertEquals(listOf("Todo", "Normal priority"), r.groups[2].headings)
        assertEquals(listOf("Todo", "Low priority"), r.groups[3].headings)
        assertTrue(r.groups.all { it.tasks.size == 1 })
        assertEquals(4, r.shown)
        assertEquals(9, r.totalMatched)
    }

    @Test fun `group by tags lists a task under every tag`() {
        val r = run("group by tags\ntags include jeff")
        val headings = r.groups.map { it.headings.single() }
        assertEquals(listOf("#Owner/Jeff", "#owner/jeff", "#owner/jeffrey", "#source/voice", "#task"), headings)
        assertEquals(2, r.groups[1].tasks.size)
        assertEquals(4, r.shown)
        assertEquals(listOf("(No tags)"), run("group by tags\nno tags\nnot done").groups.map { it.headings.single() })
    }

    @Test fun `group by file properties and others`() {
        assertEquals(listOf("Projects/p", "Projects/q"), run("group by path\npath includes Projects").groups.map { it.headings[0] })
        assertEquals(listOf("Projects/"), run("group by folder\npath includes Projects").groups.map { it.headings[0] })
        assertEquals(listOf("/"), run("group by root\npath includes inbox").groups.map { it.headings[0] })
        assertEquals(listOf("p", "q"), run("group by filename\npath includes Projects").groups.map { it.headings[0] })
        assertEquals(listOf("(No heading)", "Admin"), run("group by heading\npath includes Projects").groups.map { it.headings[0] })
        assertEquals(listOf("p > Admin", "q"), run("group by backlink\npath includes Projects").groups.map { it.headings[0] })
        assertEquals(listOf("IN_PROGRESS", "TODO", "DONE", "CANCELLED"), run("group by status.type").groups.map { it.headings[0] })
        assertEquals(listOf("Not Recurring"), run("group by recurring").groups.map { it.headings[0] })
        assertEquals(listOf("No happens date"), run("group by happens\nno due date").groups.map { it.headings[0] }.distinct())
    }
}

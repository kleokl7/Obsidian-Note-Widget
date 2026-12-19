package com.kleanthi.obsidianwidget.core.tasks

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class TaskCompleterTest {
    private val today = LocalDate.of(2026, 12, 18)
    private fun toggle(line: String, created: Boolean = false) = TaskCompleter.toggle(line, today, created)

    @Test fun `completing the real task puts the done date before the id`() {
        val line = "- [ ] Move the freezer #owner/jeff #task ➕ 2026-12-13 📅 2026-12-19 🆔 mxmtrocn"
        assertEquals(
            listOf("- [x] Move the freezer #owner/jeff #task ➕ 2026-12-13 📅 2026-12-19 ✅ 2026-12-18 🆔 mxmtrocn"),
            toggle(line),
        )
    }

    @Test fun `completing appends the done date`() {
        assertEquals(listOf("- [x] buy milk ✅ 2026-12-18"), toggle("- [ ] buy milk"))
        assertEquals(listOf("  * [x] nested #tag ✅ 2026-12-18"), toggle("  * [/] nested #tag"))
        assertEquals(listOf("- [x] a ✅ 2026-12-18 ^blk"), toggle("- [ ] a ^blk"))
    }

    @Test fun `unchecking removes the done date`() {
        assertEquals(listOf("- [ ] Clean Unused Headings 🆔 mxkk1z45"), toggle("- [x] Clean Unused Headings ✅ 2026-11-28 🆔 mxkk1z45"))
        assertEquals(listOf("- [ ] a"), toggle("- [X] a ✅ 2026-11-28"))
    }

    @Test fun `round trip restores the line`() {
        val line = "- [ ] Go food shopping #owner/jeff #task ➕ 2026-12-18 📅 2026-12-18"
        assertEquals(listOf(line), toggle(toggle(line).single()))
    }

    @Test fun `cancelled becomes done and loses its cancelled date`() {
        assertEquals(listOf("- [x] a 📅 2026-12-01 ✅ 2026-12-18"), toggle("- [-] a 📅 2026-12-01 ❌ 2026-12-02"))
    }

    @Test fun `CRLF is kept on every returned line`() {
        assertEquals(listOf("- [x] a ✅ 2026-12-18\r"), toggle("- [ ] a\r"))
        val rec = toggle("- [ ] r 🔁 every day 📅 2026-12-18\r")
        assertEquals(listOf("- [ ] r 🔁 every day 📅 2026-12-19\r", "- [x] r 🔁 every day 📅 2026-12-18 ✅ 2026-12-18\r"), rec)
    }

    @Test fun `non-task lines are unchanged`() {
        assertEquals(listOf("just text"), toggle("just text"))
    }

    @Test fun `recurring task adds the next occurrence above`() {
        assertEquals(
            listOf(
                "- [ ] take out the trash 🔁 every Sunday 📅 2021-05-02",
                "- [x] take out the trash 🔁 every Sunday 📅 2021-04-25 ✅ 2026-12-18",
            ),
            toggle("- [ ] take out the trash 🔁 every Sunday 📅 2021-04-25"),
        )
    }

    @Test fun `intervals keep the distance between dates`() {
        assertEquals(
            "- [ ] Mow the lawn 🔁 every 2 weeks ⏳ 2021-11-11 📅 2021-11-13",
            toggle("- [ ] Mow the lawn 🔁 every 2 weeks ⏳ 2021-10-28 📅 2021-10-30")[0],
        )
        assertEquals("- [ ] a 🔁 every 3 days 📅 2026-12-21", toggle("- [ ] a 🔁 every 3 days 📅 2026-12-18")[0])
        assertEquals("- [ ] a 🔁 every week ⏳ 2026-12-25", toggle("- [ ] a 🔁 every week ⏳ 2026-12-18")[0])
        assertEquals("- [ ] a 🔁 every year 📅 2027-12-18", toggle("- [ ] a 🔁 every year 📅 2026-12-18")[0])
        assertEquals("- [ ] a 🔁 every 2 years 🛫 2028-02-28", toggle("- [ ] a 🔁 every 2 years 🛫 2026-02-28")[0])
    }

    @Test fun `months move to the last valid day`() {
        assertEquals("- [ ] do stuff 🔁 every month 📅 2021-11-30", toggle("- [ ] do stuff 🔁 every month 📅 2021-10-31")[0])
        assertEquals("- [ ] a 🔁 every 3 months 📅 2022-04-30", toggle("- [ ] a 🔁 every 3 months 📅 2022-01-31")[0])
        assertEquals("- [ ] a 🔁 every month on the last 📅 2022-02-28", toggle("- [ ] a 🔁 every month on the last 📅 2022-01-31")[0])
        assertEquals("- [ ] a 🔁 every month on the 31st 📅 2022-03-31", toggle("- [ ] a 🔁 every month on the 31st 📅 2022-01-31")[0])
    }

    @Test fun `when done counts from today`() {
        assertEquals(
            "- [ ] sweep the floors 🔁 every week when done ⏳ 2026-12-25",
            toggle("- [ ] sweep the floors 🔁 every week when done ⏳ 2021-02-06")[0],
        )
    }

    @Test fun `every weekday skips the weekend`() {
        // 2026-12-18 is a Friday.
        assertEquals("- [ ] a 🔁 every weekday 📅 2026-12-21", toggle("- [ ] a 🔁 every weekday 📅 2026-12-18")[0])
    }

    @Test fun `next occurrence drops id, depends on, done, cancelled, block link and created`() {
        val out = toggle("- [ ] a 🔁 every day ➕ 2026-12-01 📅 2026-12-18 ⛔ x1 🆔 y2 ^blk")
        assertEquals("- [ ] a 🔁 every day 📅 2026-12-19", out[0])
        assertEquals("- [x] a 🔁 every day ➕ 2026-12-01 📅 2026-12-18 ✅ 2026-12-18 ⛔ x1 🆔 y2 ^blk", out[1])
    }

    @Test fun `created date is set on the next occurrence when the setting is on`() {
        assertEquals(
            "- [ ] a #t 🔁 every day ➕ 2026-12-18 📅 2026-12-19",
            toggle("- [ ] a #t 🔁 every day ➕ 2026-12-01 📅 2026-12-18", created = true)[0],
        )
        assertEquals("- [ ] a 🔁 every day ➕ 2026-12-18 📅 2026-12-19", toggle("- [ ] a 🔁 every day 📅 2026-12-18", created = true)[0])
    }

    @Test fun `unsupported rules just complete`() {
        assertEquals(1, toggle("- [ ] a 🔁 every 2 weeks on Friday 📅 2026-12-18").size)
    }

    @Test fun `recurring without dates still adds a copy`() {
        assertEquals(listOf("- [ ] a 🔁 every day", "- [x] a 🔁 every day ✅ 2026-12-18"), toggle("- [ ] a 🔁 every day"))
    }
}

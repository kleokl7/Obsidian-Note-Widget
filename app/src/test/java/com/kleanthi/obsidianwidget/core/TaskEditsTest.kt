package com.kleanthi.obsidianwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class TaskEditsTest {
    private val today = LocalDate.of(2026, 12, 18)
    private val task = "- [ ] Go food shopping #owner/jeff #task ➕ 2026-12-18 📅 2026-12-18"
    private val note = "# Day\n$task\nafter"

    @Test fun `query toggle stamps done date on the right line`() {
        val out = TaskEdits.toggleQueryTask(note, 1, task, today)!!
        assertEquals(
            "# Day\n- [x] Go food shopping #owner/jeff #task ➕ 2026-12-18 📅 2026-12-18 ✅ 2026-12-18\nafter", out)
    }

    @Test fun `query toggle finds the task after lines shifted`() {
        val shifted = "# Day\nnew line\n$task\nafter"
        val out = TaskEdits.toggleQueryTask(shifted, 1, task, today)!!
        assertEquals("new line", out.split("\n")[1])
        assertEquals(true, out.split("\n")[2].startsWith("- [x] Go food shopping"))
    }

    @Test fun `query toggle on a vanished task changes nothing`() {
        assertNull(TaskEdits.toggleQueryTask("# Day\nafter", 1, task, today))
    }

    @Test fun `untick removes the done date`() {
        val done = TaskEdits.toggleQueryTask(note, 1, task, today)!!
        val doneLine = done.split("\n")[1]
        val back = TaskEdits.toggleQueryTask(done, 1, doneLine, today)!!
        assertEquals(note, back)
    }

    @Test fun `note toggle keeps crlf and checks the shown text`() {
        val crlf = note.replace("\n", "\r\n")
        val shown = task.removePrefix("- [ ] ")
        val out = TaskEdits.toggleNoteTask(crlf, 1, shown, today)!!
        assertEquals(true, out.contains("\r\n- [x] Go food shopping"))
        assertNull(TaskEdits.toggleNoteTask(crlf, 1, "something else", today))
    }

    @Test fun `recurring task adds next occurrence`() {
        val rec = "- [ ] Water plants 🔁 every week 📅 2026-12-18"
        val out = TaskEdits.toggleQueryTask(rec, 0, rec, today)!!.split("\n")
        assertEquals(2, out.size)
        assertEquals(true, out.any { it.startsWith("- [ ]") && it.contains("📅 2026-12-25") })
        assertEquals(true, out.any { it.startsWith("- [x]") && it.contains("✅ 2026-12-18") })
    }
}

package com.kleanthi.obsidianwidget.core.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class DateExpressionsTest {
    // A Friday.
    private val today = LocalDate.of(2026, 12, 18)
    private fun date(s: String) = DateExpressions.parseDate(s)!!(today)
    private fun range(s: String) = DateExpressions.parseRange(s)!!(today)!!
    private fun d(s: String) = LocalDate.parse(s)
    private fun r(a: String, b: String) = DateRange(d(a), d(b))

    @Test fun `absolute and casual dates`() {
        assertEquals(d("2026-12-25"), date("2026-12-25"))
        assertNull(DateExpressions.parseDate("2026-02-30"))
        assertEquals(today, date("today"))
        assertEquals(d("2026-12-19"), date("Tomorrow"))
        assertEquals(d("2026-12-17"), date("yesterday"))
    }

    @Test fun `relative amounts with digits and words`() {
        assertEquals(d("2026-12-21"), date("in 3 days"))
        assertEquals(d("2027-01-01"), date("in two weeks"))
        assertEquals(d("2027-01-18"), date("in 1 month"))
        assertEquals(d("2026-12-04"), date("14 days ago"))
        assertEquals(d("2026-12-11"), date("a week ago"))
        assertEquals(d("2026-12-25"), date("within 7 days"))
        assertEquals(d("2027-12-18"), date("in a year"))
    }

    @Test fun `weekdays follow chrono rules`() {
        // Today is Friday 2026-12-18.
        assertEquals(d("2026-12-22"), date("next tuesday"))
        assertEquals(d("2026-12-25"), date("next friday"))
        assertEquals(d("2026-12-21"), date("next monday"))
        assertEquals(d("2026-12-27"), date("next sunday"))
        assertEquals(d("2026-12-11"), date("last friday"))
        assertEquals(d("2026-12-14"), date("last monday"))
        assertEquals(today, date("friday"))
        assertEquals(d("2026-12-17"), date("thursday"))
        assertEquals(d("2026-12-21"), date("monday"))
        // Docs: on a Wednesday, "tuesday" means yesterday.
        val wed = LocalDate.of(2026, 12, 16)
        assertEquals(d("2026-12-15"), DateExpressions.parseDate("tuesday")!!(wed))
    }

    @Test fun `month names`() {
        assertEquals(d("2026-10-14"), date("14 October"))
        assertEquals(d("2026-05-01"), date("May"))
        assertEquals(d("2023-05-25"), date("25th May 2023"))
        assertEquals(d("2023-05-25"), date("May 25, 2023"))
        assertNull(DateExpressions.parseDate("next semester"))
    }

    @Test fun `relative ranges use ISO weeks`() {
        assertEquals(r("2026-12-14", "2026-12-20"), range("this week"))
        assertEquals(r("2026-12-07", "2026-12-13"), range("last week"))
        assertEquals(r("2026-12-21", "2026-12-27"), range("next week"))
        assertEquals(r("2026-12-01", "2026-12-31"), range("this month"))
        assertEquals(r("2027-01-01", "2027-01-31"), range("next month"))
        assertEquals(r("2026-10-01", "2026-12-31"), range("this quarter"))
        assertEquals(r("2026-07-01", "2026-09-30"), range("last quarter"))
        assertEquals(r("2027-01-01", "2027-12-31"), range("next year"))
    }

    @Test fun `numbered and absolute ranges`() {
        assertEquals(r("2022-04-04", "2022-04-10"), range("2022-W14"))
        assertEquals(r("2023-10-01", "2023-10-31"), range("2023-10"))
        assertEquals(r("2021-10-01", "2021-12-31"), range("2021-Q4"))
        assertEquals(r("2023-01-01", "2023-12-31"), range("2023"))
        assertEquals(r("2023-11-25", "2023-11-30"), range("2023-11-25 2023-11-30"))
        // One invalid date of the pair is ignored.
        assertEquals(r("2023-11-25", "2023-11-25"), range("2023-11-25 2023-02-30"))
        assertEquals(r("2026-12-19", "2026-12-19"), range("tomorrow"))
    }
}

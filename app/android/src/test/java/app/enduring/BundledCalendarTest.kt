package app.enduring

import java.io.File
import java.time.LocalDate
import java.time.MonthDay
import org.junit.Assert.assertEquals
import org.junit.Test

class BundledCalendarTest {
    @Test fun dailyPauseHasOneDistinctExcerptForEveryDateOfALeapYear() {
        val entries = parseCalendarFeed(File("src/main/assets/default-calendar.json").readText())
        val yearStart = LocalDate.of(2000, 1, 1)
        val dates = (0L until 366L).map { MonthDay.from(yearStart.plusDays(it)) }
        assertEquals(dates, entries.map { MonthDay.of(it.month, it.day) })
        assertEquals(dates.size, entries.map { it.body.trim() }.toSet().size)
    }
}

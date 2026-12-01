package app.enduring

import java.io.File
import java.text.Normalizer
import java.time.LocalDate
import java.time.MonthDay
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class BundledCalendarTest {
    @Test fun cachedDownloadRemainsUnlessAppShipsANewerVersionedFeed() {
        assertEquals(true, shouldInstallBundledFeed(null, null))
        assertEquals(false, shouldInstallBundledFeed(null, CalendarFeedState(DEFAULT_CALENDAR_ID, null, null)))
        val cached = CalendarFeedState(DEFAULT_CALENDAR_ID, 4, null)
        assertEquals(false, shouldInstallBundledFeed(null, cached))
        assertEquals(false, shouldInstallBundledFeed(4, cached))
        assertEquals(true, shouldInstallBundledFeed(5, cached))
    }

    @Test fun dailyPauseHasOneDistinctExcerptForEveryDateOfALeapYear() {
        val entries = parseCalendarFeed(File("src/main/assets/default-calendar.json").readText()).entries
        val yearStart = LocalDate.of(2000, 1, 1)
        val dates = (0L until 366L).map { MonthDay.from(yearStart.plusDays(it)) }
        assertEquals(dates, entries.map { MonthDay.of(it.month, it.day) })
        val distinctBodies = entries.map { entry ->
            Normalizer.normalize(entry.body, Normalizer.Form.NFKC)
                .lowercase(Locale.ROOT)
                .filter(Char::isLetterOrDigit)
        }.toSet()
        assertEquals(dates.size, distinctBodies.size)
    }
}

package app.enduring

import java.time.LocalDate
import java.time.MonthDay
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class AndroidExcerptDateTest {
    @Test fun recurringDateResolvesToNextLeapYearWhenNecessary() {
        assertEquals(LocalDate.of(2028, 2, 29), dateForExcerpt(2, 29, 2026))
        assertEquals(LocalDate.of(2026, 12, 31), dateForExcerpt(12, 31, 2026))
    }

    @Test fun searchLabelsFormatFebruary29WithoutAYear() {
        val date = MonthDay.of(2, 29)
        val previousFormatDate = date.atYear(2000)
        for (locale in listOf(Locale.US, Locale.UK, Locale.JAPAN)) {
            val label = date.formatExcerptDate(locale)
            assertEquals(previousFormatDate.formatDate("MMMMd", locale), label)
            assertFalse(label.contains("2000"))
        }
    }
}

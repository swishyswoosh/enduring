package app.enduring

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLocale
import java.time.LocalDate
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import java.util.Locale

fun dateForExcerpt(month: Int, day: Int, year: Int): LocalDate =
    LocalDate.of(excerptYear(month, day, year), month, day)

private fun excerptYear(month: Int, day: Int, preferredYear: Int): Int {
    if (month != 2 || day != 29) return preferredYear
    return generateSequence(preferredYear) { it + 1 }.first {
        it % 4 == 0 && (it % 100 != 0 || it % 400 == 0)
    }
}

fun LocalDate.formatDate(skeleton: String, locale: Locale): String =
    format(dateFormatter(skeleton, locale))

@Composable
internal fun LocalDate.shortDate(): String = formatDate("MMMMd", LocalLocale.current.platformLocale)

internal fun MonthDay.formatExcerptDate(locale: Locale): String =
    format(dateFormatter("MMMMd", locale))

private fun dateFormatter(skeleton: String, locale: Locale): DateTimeFormatter {
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton)
    return DateTimeFormatter.ofPattern(pattern, locale)
}

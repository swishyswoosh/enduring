package app.enduring

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle as DateTextStyle
import java.time.temporal.WeekFields

@Composable
fun CalendarScreen(
    selected: LocalDate,
    today: LocalDate,
    calendar: SavedCalendar,
    month: LocalDate,
    chooseCalendar: () -> Unit,
    changeMonth: (LocalDate) -> Unit,
    openDate: (LocalDate) -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val firstDay = WeekFields.of(locale).firstDayOfWeek
    val offset = (month.dayOfWeek.value - firstDay.value + 7) % 7
    val weeks = (offset + month.lengthOfMonth() + 6) / 7
    val palette = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        CalendarButton(calendar.name, chooseCalendar)
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(onClick = { changeMonth(month.minusMonths(1)) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month")
            }
            Text(month.formatDate("yMMMM", locale), style = MaterialTheme.typography.headlineSmall)
            IconButton(onClick = { changeMonth(month.plusMonths(1)) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month")
            }
        }
        HorizontalDivider(color = palette.primary)
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            repeat(7) { column ->
                val weekday = DayOfWeek.of((firstDay.value + column - 1) % 7 + 1)
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(weekday.getDisplayName(DateTextStyle.NARROW, locale),
                        Modifier.semantics { contentDescription = weekday.getDisplayName(DateTextStyle.FULL, locale) },
                        color = palette.onSurfaceVariant)
                }
            }
        }
        HorizontalDivider()
        repeat(weeks) { row ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { column ->
                    val day = row * 7 + column + 1 - offset
                    val cellDate = if (day in 1..month.lengthOfMonth()) month.withDayOfMonth(day) else null
                    val description = cellDate?.formatDate("yMMMMEEEEd", locale)
                    val cellModifier = if (cellDate == null) Modifier else Modifier
                        .clickable(role = Role.Button) { openDate(cellDate) }
                        .semantics { contentDescription = description.orEmpty() }
                    Box(Modifier.weight(1f).heightIn(min = 48.dp).then(cellModifier), contentAlignment = Alignment.Center) {
                        if (cellDate != null) {
                            val active = selected == cellDate
                            val circle = when {
                                active -> Modifier.background(palette.primary, CircleShape)
                                today == cellDate -> Modifier.border(1.dp, palette.primary, CircleShape)
                                else -> Modifier
                            }
                            Box(circle.defaultMinSize(minWidth = 36.dp, minHeight = 36.dp).padding(4.dp),
                                contentAlignment = Alignment.Center) {
                                Text(day.toString(), color = if (active) palette.onPrimary else palette.onSurface)
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 8.dp))
        TextButton(onClick = { changeMonth(today.withDayOfMonth(1)); openDate(today) },
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp)) {
            Text("Jump to today")
        }
    }
}

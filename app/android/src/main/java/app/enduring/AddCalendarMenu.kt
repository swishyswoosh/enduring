package app.enduring

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

@Composable
internal fun AddCalendarMenu(
    calendars: List<SavedCalendar>,
    enabled: Boolean,
    addCalendar: (OfficialCalendar) -> Unit,
    addByUrl: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var catalog by remember { mutableStateOf<List<OfficialCalendar>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(expanded, attempt) {
        if (expanded && catalog == null) {
            failed = false
            try {
                catalog = downloadOfficialCalendars()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: CalendarInputException) {
                failed = true
            }
        }
    }

    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled) {
            Text("Add calendar")
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val available = catalog
            when {
                failed -> {
                    DropdownMenuItem(
                        text = { Text("Couldn’t load Enduring calendars") },
                        onClick = {},
                        enabled = false,
                    )
                    DropdownMenuItem(text = { Text(stringResource(R.string.try_again)) }, onClick = { attempt++ })
                }
                available == null -> DropdownMenuItem(
                    text = { Text("Loading Enduring calendars…") },
                    onClick = {},
                    enabled = false,
                )
                available.isEmpty() -> DropdownMenuItem(
                    text = { Text("No Enduring calendars available") },
                    onClick = {},
                    enabled = false,
                )
                else -> available.forEach { calendar ->
                    val saved = calendar.isSaved(calendars)
                    DropdownMenuItem(
                        text = { Text(calendar.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        enabled = enabled && !saved,
                        trailingIcon = if (saved) {
                            { Text("Added", style = MaterialTheme.typography.labelSmall) }
                        } else null,
                        onClick = {
                            expanded = false
                            addCalendar(calendar)
                        },
                    )
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                text = { Text("Add by URL") },
                enabled = enabled,
                onClick = {
                    expanded = false
                    addByUrl()
                },
            )
        }
    }
}

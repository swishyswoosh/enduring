package app.enduring

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CalendarSettings(
    repository: CalendarRepository,
    calendars: List<SavedCalendar>,
    selectedCalendarId: String,
    setCalendar: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var editorId by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<SavedCalendar?>(null) }
    var busy by remember { mutableStateOf(false) }
    var dialogError by remember { mutableStateOf<String?>(null) }
    var listMessage by remember { mutableStateOf<CalendarMessage?>(null) }
    val refreshFailures by remember(repository) { repository.observeRefreshFailures() }
        .collectAsState(initial = emptyList())
    val latestSelection by rememberUpdatedState(selectedCalendarId)
    val selectCalendar by rememberUpdatedState(setCalendar)

    fun launchChange(onError: (String) -> Unit, change: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                change()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: CalendarInputException) {
                onError(invalid.message ?: "Couldn’t update the calendar.")
            } catch (_: Exception) {
                onError("Couldn’t update the calendar. Try again.")
            } finally {
                busy = false
            }
        }
    }

    fun openEditor(id: String) {
        editorId = id
        dialogError = null
    }

    fun enableUpdates(calendarId: String) {
        launchChange(onError = { listMessage = CalendarMessage(calendarId, it, error = true) }) {
            repository.enableCalendarUpdates(calendarId)
            listMessage = CalendarMessage(calendarId, "Updates enabled.")
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Calendars", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        AddCalendarMenu(
            calendars = calendars,
            enabled = !busy,
            addCalendar = { calendar ->
                launchChange(onError = { listMessage = CalendarMessage(null, it, error = true) }) {
                    val saved = repository.addCalendar(calendar.name, calendar.url)
                    listMessage = CalendarMessage(saved.id, "Calendar added.")
                }
            },
            addByUrl = { openEditor(NEW_CALENDAR_EDITOR) },
        )
    }
    Column(Modifier.selectableGroup()) {
        calendars.forEach { calendar ->
            key(calendar.id) {
                CalendarRow(
                    calendar = calendar,
                    selected = calendar.id == selectedCalendarId,
                    enabled = !busy,
                    updatesPaused = refreshFailures.any {
                        it.calendarId == calendar.id && it.blocksUpdates(calendar.url)
                    },
                    message = listMessage?.takeIf { it.calendarId == calendar.id },
                    select = { selectCalendar(calendar.id) },
                    edit = { openEditor(calendar.id) },
                    enableUpdates = { enableUpdates(calendar.id) },
                    remove = {
                        removing = calendar
                        dialogError = null
                    },
                )
            }
        }
    }
    val editedCalendar = calendars.firstOrNull { it.id == editorId }
    if (editorId == NEW_CALENDAR_EDITOR || editedCalendar != null) {
        EditCalendarDialog(
            calendar = editedCalendar,
            busy = busy,
            error = dialogError,
            dismiss = { if (!busy) editorId = null },
            save = { name, url ->
                dialogError = null
                launchChange(onError = { dialogError = it }) {
                    val saved = if (editedCalendar == null) {
                        repository.addCalendar(name, url)
                    } else {
                        repository.updateCalendar(editedCalendar.id, name, url)
                    }
                    editorId = null
                    listMessage = CalendarMessage(saved.id, "Calendar saved.")
                }
            },
        )
    }
    removing?.let { calendar ->
        RemoveCalendarDialog(
            calendar = calendar,
            busy = busy,
            canRemove = calendar.id != latestSelection,
            error = dialogError,
            dismiss = { if (!busy) removing = null },
            cancel = { removing = null },
            remove = {
                dialogError = null
                launchChange(onError = { dialogError = it }) {
                    repository.deleteCalendar(calendar.id)
                    removing = null
                    listMessage = CalendarMessage(null, "Calendar removed.")
                }
            },
        )
    }
    listMessage?.takeIf { it.calendarId == null }?.let { message ->
        CalendarStatus(message.text, modifier = Modifier.padding(bottom = 8.dp), error = message.error)
    }
}

@Composable
private fun CalendarRow(
    calendar: SavedCalendar,
    selected: Boolean,
    enabled: Boolean,
    updatesPaused: Boolean,
    message: CalendarMessage?,
    select: () -> Unit,
    edit: () -> Unit,
    enableUpdates: () -> Unit,
    remove: () -> Unit,
) {
    HorizontalDivider()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f)
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = select)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Text(
                calendar.name,
                Modifier.weight(1f).padding(start = 10.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
            )
            if (selected) {
                Text(
                    "Selected",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (calendar.url != null || updatesPaused || !selected) {
            CalendarActionsMenu(
                name = calendar.name,
                enabled = enabled,
                canEdit = calendar.url != null,
                updatesPaused = updatesPaused,
                canRemove = !selected,
                edit = edit,
                enableUpdates = enableUpdates,
                remove = remove,
            )
        }
    }
    if (updatesPaused) {
        CalendarStatus(
            "Updates paused after repeated failures. Verify the source before enabling updates.",
            modifier = Modifier.padding(bottom = 8.dp),
            error = true,
        )
    } else if (message != null) {
        CalendarStatus(message.text, modifier = Modifier.padding(bottom = 8.dp), error = message.error)
    }
}

@Composable
private fun CalendarActionsMenu(
    name: String,
    enabled: Boolean,
    canEdit: Boolean,
    updatesPaused: Boolean,
    canRemove: Boolean,
    edit: () -> Unit,
    enableUpdates: () -> Unit,
    remove: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(Icons.Filled.MoreVert, contentDescription = "Actions for $name")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (canEdit) {
                DropdownMenuItem(text = { Text("Edit") }, onClick = {
                    expanded = false
                    edit()
                })
            }
            if (updatesPaused) {
                DropdownMenuItem(text = { Text("Enable updates") }, onClick = {
                    expanded = false
                    enableUpdates()
                })
            }
            DropdownMenuItem(text = { Text(stringResource(R.string.remove)) }, enabled = canRemove, onClick = {
                expanded = false
                remove()
            })
        }
    }
}

@Composable
private fun RemoveCalendarDialog(
    calendar: SavedCalendar,
    busy: Boolean,
    canRemove: Boolean,
    error: String?,
    dismiss: () -> Unit,
    cancel: () -> Unit,
    remove: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Remove calendar?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Remove ${calendar.name} and its downloaded excerpts from this device?")
                error?.let { CalendarStatus(it, error = true) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && canRemove, onClick = remove) { Text(stringResource(R.string.remove)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = cancel) { Text(stringResource(R.string.cancel)) }
        },
    )
}

private const val NEW_CALENDAR_EDITOR = ""

private data class CalendarMessage(val calendarId: String?, val text: String, val error: Boolean = false)

@Composable
private fun EditCalendarDialog(
    calendar: SavedCalendar?,
    busy: Boolean,
    error: String?,
    dismiss: () -> Unit,
    save: (name: String, url: String) -> Unit,
) {
    var editedName by rememberSaveable(calendar?.id) { mutableStateOf<String?>(null) }
    var editedUrl by rememberSaveable(calendar?.id) { mutableStateOf<String?>(null) }
    // Allow users to shorten saved names that predate the length limit.
    var shorteningName by remember(calendar?.id) { mutableStateOf<String?>(null) }
    val name = editedName ?: shorteningName ?: calendar?.name.orEmpty()
    val url = editedUrl ?: calendar?.url.orEmpty()
    var nameTooLong by remember(calendar?.id) { mutableStateOf(false) }
    var urlTooLong by remember(calendar?.id) { mutableStateOf(false) }
    val scanner = rememberLauncherForActivityResult(ScanCalendarQr()) { scan ->
        if (scan != null) {
            editedUrl = scan.url
            urlTooLong = false
            if (name.isBlank() && scan.suggestedName.length <= MAX_CALENDAR_NAME_LENGTH) {
                editedName = scan.suggestedName
                nameTooLong = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (calendar == null) "Add calendar" else "Edit calendar") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        nameTooLong = it.length > MAX_CALENDAR_NAME_LENGTH
                        if (!nameTooLong) {
                            editedName = it
                            shorteningName = null
                        } else if (it.length < name.length) {
                            shorteningName = it
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    singleLine = true,
                    label = { Text("Calendar name") },
                    isError = nameTooLong,
                    supportingText = if (nameTooLong) {
                        { Text("Use $MAX_CALENDAR_NAME_LENGTH characters or fewer.") }
                    } else null,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        urlTooLong = it.length > MAX_URL_LENGTH
                        if (!urlTooLong) editedUrl = it
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    singleLine = true,
                    label = { Text("Calendar URL") },
                    isError = urlTooLong,
                    supportingText = if (urlTooLong) {
                        { Text("Use $MAX_URL_LENGTH characters or fewer.") }
                    } else null,
                    trailingIcon = if (calendar == null) {
                        {
                            IconButton(
                                onClick = { scanner.launch(Unit) },
                                enabled = !busy,
                            ) {
                                Icon(painterResource(R.drawable.ic_qr_code), contentDescription = stringResource(R.string.scan_qr_code))
                            }
                        }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                )
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    CalendarStatus("Saving calendar…")
                }
                error?.let { CalendarStatus(it, error = true) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { save(name, url) },
                enabled = !busy && !nameTooLong && !urlTooLong && name.isNotBlank() && url.isNotBlank(),
            ) { Text("Save calendar") }
        },
        dismissButton = {
            TextButton(onClick = dismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun CalendarStatus(text: String, modifier: Modifier = Modifier, error: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (error) colors.error else colors.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

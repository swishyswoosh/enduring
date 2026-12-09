package app.enduring

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    repository: CalendarRepository,
    calendars: List<SavedCalendar>,
    themeSelection: ThemeSelection,
    selectedCalendarId: String,
    passageTextSize: PassageTextSize?,
    setTheme: (EnduringPalette) -> Unit,
    setPassageTextSize: (PassageTextSize?) -> Unit,
    setCalendar: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)) {
        HorizontalDivider()
        CalendarSettings(repository, calendars, selectedCalendarId, setCalendar)
        HorizontalDivider()
        Column(Modifier.padding(vertical = 6.dp)) {
            Text("Text Size", style = MaterialTheme.typography.bodyLarge)
            PassageSizeControls(passageTextSize, passageTextSize ?: PassageTextSize.of(23), setPassageTextSize)
        }
        HorizontalDivider()
        Text("Theme", Modifier.padding(top = 10.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyLarge)
        Column(
            Modifier.selectableGroup().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeRow("Light", listOf(EnduringPalette.Paper, EnduringPalette.Sage), themeSelection.active, setTheme)
            ThemeRow("Dark", listOf(EnduringPalette.Ink, EnduringPalette.Cobalt), themeSelection.active, setTheme)
            ThemeTile(
                label = EnduringPalette.System.label,
                palettes = listOf(themeSelection.light, themeSelection.dark),
                selected = themeSelection.active == EnduringPalette.System,
                modifier = Modifier.fillMaxWidth(),
            ) { setTheme(EnduringPalette.System) }
        }
        HorizontalDivider()
        AboutSection()
    }
}

@Composable
private fun CalendarSettings(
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
            addByUrl = {
                editorId = NEW_CALENDAR_EDITOR
                dialogError = null
            },
        )
    }
    Column(Modifier.selectableGroup()) {
        calendars.forEach { calendar ->
            key(calendar.id) {
                val isSelected = calendar.id == selectedCalendarId
                val updatesPaused = refreshFailures.any {
                    it.calendarId == calendar.id && it.blocksUpdates(calendar.url)
                }
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f).selectable(
                            selected = isSelected,
                            enabled = !busy,
                            role = Role.RadioButton,
                        ) { selectCalendar(calendar.id) }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = isSelected, onClick = null, enabled = !busy)
                        Text(
                            calendar.name, Modifier.weight(1f).padding(start = 10.dp),
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        if (isSelected) {
                            Text("Selected", color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (calendar.url != null || updatesPaused || !isSelected) {
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { expanded = true }, enabled = !busy) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "Actions for ${calendar.name}")
                            }
                            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                if (calendar.url != null) {
                                    DropdownMenuItem(text = { Text("Edit") }, onClick = {
                                        expanded = false
                                        editorId = calendar.id
                                        dialogError = null
                                    })
                                }
                                if (updatesPaused) {
                                    DropdownMenuItem(text = { Text("Enable updates") }, onClick = {
                                        expanded = false
                                        launchChange(
                                            onError = { listMessage = CalendarMessage(calendar.id, it, error = true) },
                                        ) {
                                            repository.enableCalendarUpdates(calendar.id)
                                            listMessage = CalendarMessage(calendar.id, "Updates enabled.")
                                        }
                                    })
                                }
                                DropdownMenuItem(text = { Text("Remove") }, enabled = !isSelected, onClick = {
                                    expanded = false
                                    removing = calendar
                                    dialogError = null
                                })
                            }
                        }
                    }
                }
                if (updatesPaused) {
                    CalendarStatus(
                        "Updates paused after repeated failures. Verify the source before enabling updates.",
                        error = true,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                } else {
                    listMessage?.takeIf { it.calendarId == calendar.id }?.let { message ->
                        CalendarStatus(message.text, message.error, Modifier.padding(bottom = 8.dp))
                    }
                }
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
        AlertDialog(
            onDismissRequest = { if (!busy) removing = null },
            title = { Text("Remove calendar?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Remove ${calendar.name} and its downloaded excerpts from this device?")
                    dialogError?.let { CalendarStatus(it, error = true) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && calendar.id != latestSelection, onClick = {
                    dialogError = null
                    launchChange(onError = { dialogError = it }) {
                        repository.deleteCalendar(calendar.id)
                        removing = null
                        listMessage = CalendarMessage(null, "Calendar removed.")
                    }
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { removing = null }) { Text("Cancel") }
            },
        )
    }
    listMessage?.takeIf { it.calendarId == null }?.let { message ->
        CalendarStatus(message.text, message.error, Modifier.padding(bottom = 8.dp))
    }
}

@Composable
private fun AddCalendarMenu(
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
                    DropdownMenuItem(text = { Text("Try again") }, onClick = { attempt++ })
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
    // Older calendars can have longer names. Let users shorten them without saving an oversized draft.
    var shorteningName by remember(calendar?.id) { mutableStateOf<String?>(null) }
    val name = editedName ?: shorteningName ?: calendar?.name.orEmpty()
    val url = editedUrl ?: calendar?.url.orEmpty()
    var nameTooLong by remember(calendar?.id) { mutableStateOf(false) }
    var urlTooLong by remember(calendar?.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val scanner = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scan = result.data?.getStringExtra(SCANNED_CALENDAR_URL)?.let(::parseCalendarQr)
            if (scan != null) {
                editedUrl = scan.url
                urlTooLong = false
                if (name.isBlank() && scan.suggestedName.length <= MAX_CALENDAR_NAME_LENGTH) {
                    editedName = scan.suggestedName
                    nameTooLong = false
                }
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
                                onClick = { scanner.launch(Intent(context, CalendarQrScannerActivity::class.java)) },
                                enabled = !busy,
                            ) {
                                Icon(painterResource(R.drawable.ic_qr_code), contentDescription = "Scan QR code")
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
            TextButton(onClick = dismiss, enabled = !busy) { Text("Cancel") }
        },
    )
}

@Composable
private fun CalendarStatus(text: String, error: Boolean = false, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (error) colors.error else colors.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun AboutSection() {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("About", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        val repositoryUrl = "https://github.com/swishyswoosh/enduring"
        val linkStyles = TextLinkStyles(
            style = SpanStyle(
                color = MaterialTheme.colorScheme.primary,
                textDecoration = TextDecoration.Underline,
            ),
        )
        Text(
            buildAnnotatedString {
                withLink(LinkAnnotation.Url(repositoryUrl, linkStyles)) { append("Enduring") }
                append(" · Version ${BuildConfig.VERSION_NAME} · ")
                withLink(LinkAnnotation.Url("$repositoryUrl#privacy", linkStyles)) { append("Privacy") }
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
fun PassageSizeControls(
    selected: PassageTextSize?,
    effective: PassageTextSize,
    setSize: (PassageTextSize?) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        PassageSizeButton("−", "Decrease text size", effective.fontSize > PassageTextSize.MIN, compact) {
            setSize(effective.adjustBy(-1))
        }
        Box(Modifier.widthIn(min = if (compact) 30.dp else 44.dp), contentAlignment = Alignment.Center) {
            val size = effective.fontSize
            Text(
                size.toString(),
                Modifier.clearAndSetSemantics {
                    contentDescription = "Text size $size"
                    liveRegion = LiveRegionMode.Polite
                },
                style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
            )
        }
        PassageSizeButton("+", "Increase text size", effective.fontSize < PassageTextSize.MAX, compact) {
            setSize(effective.adjustBy(1))
        }
        FilterChip(
            selected = selected == null,
            onClick = { setSize(null) },
            label = {
                if (compact) Text("Auto", style = MaterialTheme.typography.labelSmall)
                else Text("Auto")
            },
            modifier = Modifier.padding(start = if (compact) 4.dp else 8.dp),
        )
    }
}

@Composable
private fun PassageSizeButton(
    symbol: String,
    description: String,
    enabled: Boolean,
    compact: Boolean,
    step: () -> Unit,
) {
    val currentStep by rememberUpdatedState(step)
    val outline = IconButtonDefaults.outlinedIconButtonBorder(enabled)
    OutlinedIconButton(
        onClick = step,
        enabled = enabled,
        border = outline.takeUnless { compact },
        modifier = Modifier.semantics { contentDescription = description }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                coroutineScope {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            waitForUpOrCancellation(PointerEventPass.Initial)
                            true
                        } ?: false
                        if (!released) {
                            val repeat = launch {
                                while (isActive) {
                                    currentStep()
                                    delay(100)
                                }
                            }
                            try {
                                // The hold has already performed the action. Leave taps to the button.
                                waitForUpOrCancellation(PointerEventPass.Initial)?.consume()
                            } finally {
                                repeat.cancel()
                            }
                        }
                    }
                }
            },
    ) {
        if (compact) {
            Box(Modifier.size(30.dp).border(outline, CircleShape), contentAlignment = Alignment.Center) {
                Text(symbol, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            Text(symbol, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun ThemeRow(
    label: String,
    options: List<EnduringPalette>,
    selected: EnduringPalette,
    select: (EnduringPalette) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                ThemeTile(option.label, listOf(option), option == selected, Modifier.weight(1f)) { select(option) }
            }
        }
    }
}

@Composable
private fun ThemeTile(
    label: String,
    palettes: List<EnduringPalette>,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val colors = MaterialTheme.colorScheme
    Box(modifier.clip(shape).border(if (selected) 2.dp else 1.dp,
        if (selected) colors.primary else colors.outline, shape)
        .selectable(selected, role = Role.RadioButton, onClick = onClick)) {
        if (selected) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = colors.primary,
                modifier = Modifier.align(Alignment.TopEnd).padding(5.dp).size(14.dp))
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(top = 16.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(.83f).height(36.dp).clip(RoundedCornerShape(7.dp))) {
                palettes.forEach { palette ->
                    PreviewPage(themeColors(palette), Modifier.weight(1f))
                }
            }
            Text(label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun PreviewPage(colors: ColorScheme, modifier: Modifier) {
    Column(modifier.fillMaxHeight().background(colors.surfaceContainer).padding(7.dp),
        verticalArrangement = Arrangement.SpaceEvenly) {
        Box(Modifier.fillMaxWidth(.88f).height(4.dp).background(colors.primary, RoundedCornerShape(3.dp)))
        Box(Modifier.fillMaxWidth().height(2.dp).background(colors.outline, RoundedCornerShape(3.dp)))
        Box(Modifier.fillMaxWidth(.64f).height(2.dp).background(colors.outline, RoundedCornerShape(3.dp)))
    }
}

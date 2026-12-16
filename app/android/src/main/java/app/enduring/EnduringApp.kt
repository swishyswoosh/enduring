package app.enduring

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

internal data class WidgetRequest(val calendarId: String, val date: LocalDate)

private enum class Section(val label: String) {
    Today("Today"), Calendar("Calendar"), Search("Search"), Settings("Settings")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EnduringApp(
    repository: CalendarRepository,
    calendars: List<SavedCalendar>,
    today: LocalDate,
    theme: EnduringPalette,
    themeSelection: ThemeSelection,
    selectedCalendar: SavedCalendar,
    passageTextSize: PassageTextSize?,
    widgetRequest: WidgetRequest?,
    consumeWidgetRequest: () -> Unit,
    setTheme: (EnduringPalette) -> Unit,
    setPassageTextSize: (PassageTextSize?) -> Unit,
    setCalendar: (String) -> Unit,
) {
    var section by rememberSaveable { mutableStateOf(Section.Today) }
    var priorSection by rememberSaveable { mutableStateOf(Section.Today) }
    var excerptReturn by rememberSaveable { mutableStateOf<Section?>(null) }
    var previewCalendarId by rememberSaveable { mutableStateOf<String?>(null) }
    var dateOverride by rememberSaveable { mutableStateOf<Long?>(null) }
    var searchText by rememberSaveable { mutableStateOf("") }
    var searchScope by rememberSaveable { mutableStateOf<String?>(selectedCalendar.id) }
    var calendarMonth by rememberSaveable { mutableStateOf<Long?>(null) }
    var showCalendars by rememberSaveable { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    val dark = theme.isDark
    val excerptCalendar = calendars.firstOrNull { it.id == previewCalendarId } ?: selectedCalendar
    val chooseCalendar: (String) -> Unit = { id ->
        if (searchScope == selectedCalendar.id) searchScope = id
        previewCalendarId = null
        setCalendar(id)
    }
    LaunchedEffect(calendars.map { it.id }) {
        if (searchScope != null && calendars.none { it.id == searchScope }) searchScope = selectedCalendar.id
    }
    val date = dateOverride?.let(LocalDate::ofEpochDay) ?: today
    val setDate: (LocalDate) -> Unit = { dateOverride = if (it == today) null else it.toEpochDay() }

    LaunchedEffect(widgetRequest) {
        widgetRequest?.let {
            previewCalendarId = it.calendarId
            setDate(it.date)
            excerptReturn = null
            section = Section.Today
            showCalendars = false
            consumeWidgetRequest()
        }
    }

    fun navigateBack() {
        if (section == Section.Settings) {
            section = priorSection
        } else {
            section = excerptReturn ?: Section.Today
            excerptReturn = null
        }
    }

    BackHandler(enabled = section != Section.Today || excerptReturn != null, onBack = ::navigateBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (section == Section.Today) stringResource(R.string.app_name) else section.label,
                        fontSize = 24.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    if (section == Section.Settings || section == Section.Today && excerptReturn != null) {
                        IconButton(onClick = ::navigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                        }
                    }
                },
                actions = {
                    if (section != Section.Settings) {
                        IconButton(onClick = { setTheme(if (dark) themeSelection.light else themeSelection.dark) }) {
                            Icon(
                                painter = painterResource(if (dark) R.drawable.ic_light_mode else R.drawable.ic_dark_mode),
                                contentDescription = if (dark) "Use light mode" else "Use dark mode",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(onClick = { showMenu = true }) { Icon(Icons.Filled.MoreVert, "More options") }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(text = { Text("Settings") }, onClick = {
                                showMenu = false
                                priorSection = section
                                section = Section.Settings
                            })
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (section != Section.Settings) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    listOf(Section.Today to Icons.Filled.Home, Section.Calendar to Icons.Filled.DateRange,
                        Section.Search to Icons.Filled.Search).forEach { (item, icon) ->
                        NavigationBarItem(
                            selected = section == item,
                            onClick = {
                                if (item == Section.Today) {
                                    dateOverride = null
                                    previewCalendarId = null
                                }
                                if (item == Section.Calendar && section != Section.Calendar) {
                                    calendarMonth = date.withDayOfMonth(1).toEpochDay()
                                }
                                excerptReturn = null
                                section = item
                            },
                            icon = { Icon(icon, contentDescription = null) },
                            label = { Text(item.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (section) {
                Section.Today -> ExcerptScreen(
                    repository = repository,
                    calendar = excerptCalendar,
                    date = date,
                    theme = theme,
                    passageTextSize = passageTextSize,
                    setPassageTextSize = setPassageTextSize,
                    changeDate = setDate,
                )
                Section.Calendar -> CalendarScreen(
                    selected = date,
                    today = today,
                    calendar = selectedCalendar,
                    month = calendarMonth?.let(LocalDate::ofEpochDay) ?: date.withDayOfMonth(1),
                    chooseCalendar = { showCalendars = true },
                    changeMonth = { calendarMonth = it.toEpochDay() },
                    openDate = {
                        previewCalendarId = null
                        setDate(it)
                        excerptReturn = Section.Calendar
                        section = Section.Today
                    },
                )
                Section.Search -> SearchScreen(
                    repository = repository,
                    calendars = calendars,
                    text = searchText,
                    calendarId = searchScope,
                    changeText = { searchText = it },
                    changeScope = { searchScope = it },
                    selectHit = { hit ->
                        previewCalendarId = hit.calendarId
                        setDate(dateForExcerpt(hit.month, hit.day, today.year))
                        excerptReturn = Section.Search
                        section = Section.Today
                    },
                )
                Section.Settings -> SettingsScreen(
                    repository = repository,
                    calendars = calendars,
                    themeSelection = themeSelection,
                    selectedCalendarId = selectedCalendar.id,
                    passageTextSize = passageTextSize,
                    setTheme = setTheme,
                    setPassageTextSize = setPassageTextSize,
                    setCalendar = chooseCalendar,
                )
            }
        }
    }
    if (showCalendars && section == Section.Calendar) {
        CalendarSheet(calendars, selectedCalendar.id, allowAll = false, dismiss = { showCalendars = false }) {
            it?.let(chooseCalendar)
            showCalendars = false
        }
    }
}

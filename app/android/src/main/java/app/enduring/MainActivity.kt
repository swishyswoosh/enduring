package app.enduring

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var widgetRequest by mutableStateOf<WidgetRequest?>(null)
    private var today by mutableStateOf(LocalDate.now())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receiveIntent(intent)
        val preferences = EnduringPreferences(this)
        val repository = CalendarRepository.open(this)
        var loadFailed by mutableStateOf(false)
        CalendarRefreshJob.schedule(this)
        lifecycleScope.launch {
            try {
                repository.ensureDefault()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                loadFailed = true
            }
        }
        setContent {
            var themeSelection by remember { mutableStateOf(preferences.themeSelection) }
            var selectedCalendarId by remember { mutableStateOf(preferences.calendarId) }
            val calendars by remember(repository) { repository.observeCalendars() }.collectAsState(initial = emptyList())
            val calendar = calendars.firstOrNull { it.id == selectedCalendarId }
                ?: calendars.firstOrNull()
            var passageTextSize by remember { mutableStateOf(preferences.passageTextSize) }
            val theme = themeSelection.palette(isSystemInDarkTheme())
            val dark = theme.isDark
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
                window.decorView.setBackgroundColor(themeColors(theme).surface.toArgb())
            }
            EnduringTheme(theme) {
                if (calendar == null) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                            if (loadFailed) Text("Couldn’t load the bundled calendar.")
                            else CircularProgressIndicator()
                        }
                    }
                } else {
                    LaunchedEffect(calendar.id) {
                        if (selectedCalendarId != calendar.id && repository.selectCalendar(calendar.id)) {
                            selectedCalendarId = calendar.id
                            refreshEnduringWidgets(this@MainActivity)
                        }
                    }
                    EnduringApp(
                        repository, calendars, today, theme, themeSelection, calendar, passageTextSize, widgetRequest,
                        consumeWidgetRequest = { widgetRequest = null },
                        setTheme = {
                            val updated = themeSelection.withTheme(it)
                            preferences.themeSelection = updated
                            themeSelection = updated
                            lifecycleScope.launch { refreshEnduringWidgets(this@MainActivity) }
                        },
                        setPassageTextSize = {
                            preferences.passageTextSize = it
                            passageTextSize = it
                        },
                        setCalendar = { id ->
                            lifecycleScope.launch {
                                if (repository.selectCalendar(id)) {
                                    selectedCalendarId = id
                                    refreshEnduringWidgets(this@MainActivity)
                                }
                            }
                        },
                    )
                }
            }
        }
        lifecycleScope.launch {
            while (isActive) {
                today = LocalDate.now()
                delay(5_000)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        today = LocalDate.now()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveIntent(intent)
    }

    private fun receiveIntent(intent: Intent) {
        if (intent.action == ExcerptWidget.OpenAction) {
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            val calendarId = intent.getStringExtra(ExcerptWidget.CalendarExtra) ?: return
            val date = try {
                LocalDate.parse(intent.getStringExtra(ExcerptWidget.DateExtra) ?: return)
            } catch (_: DateTimeParseException) {
                return
            }
            if (id != AppWidgetManager.INVALID_APPWIDGET_ID && date.year in 1..9999) {
                widgetRequest = WidgetRequest(calendarId, date)
            }
        }
    }
}

private data class WidgetRequest(val calendarId: String, val date: LocalDate)

private enum class Section(val label: String) {
    Today("Today"), Calendar("Calendar"), Search("Search"), Settings("Settings")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EnduringApp(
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
    val readerCalendar = calendars.firstOrNull { it.id == previewCalendarId } ?: selectedCalendar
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
    BackHandler(section != Section.Today || excerptReturn != null) {
        if (section == Section.Settings) {
            section = priorSection
        } else {
            section = excerptReturn ?: Section.Today
            excerptReturn = null
        }
    }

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
                        IconButton(onClick = {
                            if (section == Section.Settings) section = priorSection
                            else {
                                section = excerptReturn ?: Section.Today
                                excerptReturn = null
                            }
                        }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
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
                Section.Today -> ReaderScreen(
                    repository, readerCalendar, date, theme, passageTextSize, setPassageTextSize,
                    { showCalendars = true }, setDate,
                )
                Section.Calendar -> CalendarScreen(
                    date, today, selectedCalendar, calendarMonth?.let(LocalDate::ofEpochDay) ?: date.withDayOfMonth(1),
                    chooseCalendar = { showCalendars = true },
                    changeMonth = { calendarMonth = it.toEpochDay() },
                    openDate = {
                        previewCalendarId = null
                        setDate(it)
                        excerptReturn = Section.Calendar
                        section = Section.Today
                    },
                )
                Section.Search -> SearchScreen(repository, calendars, searchText, searchScope, { searchText = it }, { searchScope = it }) {
                    previewCalendarId = it.calendarId
                    setDate(dateForExcerpt(it.month, it.day, today.year))
                    excerptReturn = Section.Search
                    section = Section.Today
                }
                Section.Settings -> SettingsScreen(
                    repository, calendars, themeSelection, selectedCalendar.id, passageTextSize,
                    setTheme, setPassageTextSize, chooseCalendar,
                )
            }
        }
    }
    if (showCalendars) {
        val shownCalendar = if (section == Section.Calendar) selectedCalendar else readerCalendar
        CalendarSheet(calendars, shownCalendar.id, allowAll = false, dismiss = { showCalendars = false }) {
            it?.let(chooseCalendar)
            showCalendars = false
        }
    }
}

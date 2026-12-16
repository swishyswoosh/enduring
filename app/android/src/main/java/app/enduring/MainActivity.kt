package app.enduring

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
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
                repository.seedBundledCalendarIfEmpty()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                loadFailed = true
            }
        }
        setContent {
            var themeSelection by remember { mutableStateOf(preferences.themeSelection) }
            var selectedCalendarId by remember { mutableStateOf(preferences.selectedCalendarId) }
            val calendars by remember(repository) { repository.observeCalendars() }.collectAsState(initial = emptyList())
            val calendar = calendars.firstOrNull { it.id == selectedCalendarId }
                ?: calendars.firstOrNull()
            var passageTextSize by remember { mutableStateOf(preferences.passageTextSize) }
            val theme = themeSelection.palette(isSystemInDarkTheme())
            SideEffect {
                window.applySystemBarIconAppearance(darkIcons = !theme.isDark)
                window.decorView.setBackgroundColor(themeColors(theme).surface.toArgb())
            }
            EnduringTheme(theme) {
                if (calendar == null) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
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
                        repository = repository,
                        calendars = calendars,
                        today = today,
                        theme = theme,
                        themeSelection = themeSelection,
                        selectedCalendar = calendar,
                        passageTextSize = passageTextSize,
                        widgetRequest = widgetRequest,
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
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    today = LocalDate.now()
                    delay(5_000)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveIntent(intent)
    }

    private fun receiveIntent(intent: Intent) {
        if (intent.action == ExcerptWidget.OpenAction) {
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            val calendarId = intent.getStringExtra(EXTRA_EXCERPT_CALENDAR) ?: return
            val date = try {
                LocalDate.parse(intent.getStringExtra(EXTRA_EXCERPT_DATE) ?: return)
            } catch (_: DateTimeParseException) {
                return
            }
            if (id != AppWidgetManager.INVALID_APPWIDGET_ID && date.year in 1..9999) {
                widgetRequest = WidgetRequest(calendarId, date)
            }
        }
    }
}

package app.enduring

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.LocalAppWidgetOptions
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope

internal val WidgetRevision = longPreferencesKey("excerpt_revision")
internal val WidgetRetryRender = booleanPreferencesKey("image_retry_render")

internal fun MutablePreferences.finishWidgetImageRetry(revision: Long): Boolean {
    if (this[WidgetRevision] != revision || this[WidgetRetryRender] != true) return false
    remove(WidgetRetryRender)
    return true
}

class ExcerptWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId): Unit = coroutineScope {
        val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val imageRequests = WidgetImageRequests<Bitmap>(this)
        provideContent {
            // A reused Glance composition reloads the excerpt and theme when its revision changes.
            val widgetState = currentState<Preferences>()
            val revision = widgetState[WidgetRevision]
            val options = LocalAppWidgetOptions.current
            val afterReconnect = remember(revision, options) { widgetState[WidgetRetryRender] == true }
            key(revision) {
                val preferences = EnduringPreferences(context)
                val selection = preferences.themeSelection
                val lightTheme = selection.palette(systemDark = false)
                val darkTheme = selection.palette(systemDark = true)
                val light = themeColors(lightTheme)
                val dark = themeColors(darkTheme)
                val colors = WidgetColors(
                    ColorProvider(day = light.surface, night = dark.surface),
                    ColorProvider(day = light.onSurface, night = dark.onSurface),
                    ColorProvider(day = light.onSurfaceVariant, night = dark.onSurfaceVariant),
                )
                val entry by produceState<WidgetExcerpt?>(null, widgetId, preferences.selectedCalendarId) {
                    value = loadWidgetExcerpt(context, widgetId, preferences.selectedCalendarId)
                }
                val current = entry
                if (current == null) {
                    Text(context.getString(R.string.widget_loading), style = TextStyle(color = colors.text))
                } else {
                    val picture = widgetPicture(
                        context = context,
                        widgetId = widgetId,
                        imageUrl = current.imageUrl,
                        revision = revision,
                        options = options,
                        afterReconnect = afterReconnect,
                        imageRequests = imageRequests,
                        finishRetry = { finishImageRetry(context, id, it) },
                    )
                    val lightBackdrop = excerptBackdropColors(lightTheme)
                    val darkBackdrop = excerptBackdropColors(darkTheme)
                    val backdropColors = WidgetBackdropColors(
                        ColorProvider(day = lightBackdrop.mask.copy(alpha = 1f), night = darkBackdrop.mask.copy(alpha = 1f)),
                        ColorProvider(day = lightBackdrop.text, night = darkBackdrop.text),
                    )
                    WidgetExcerptCard(current, picture, colors, backdropColors)
                }
            }
        }
    }

    suspend fun refresh(context: Context, id: GlanceId, afterReconnect: Boolean = false) {
        updateAppWidgetState(context, id) { state ->
            state[WidgetRevision] = (state[WidgetRevision] ?: 0L) + 1L
            if (afterReconnect) state[WidgetRetryRender] = true else state.remove(WidgetRetryRender)
        }
        update(context, id)
    }

    private suspend fun finishImageRetry(context: Context, id: GlanceId, revision: Long) {
        var cleared = false
        updateAppWidgetState(context, id) { state ->
            cleared = state.finishWidgetImageRetry(revision)
        }
        // Keep the revision so the redraw can reuse the completed image request.
        if (cleared) update(context, id)
    }

    companion object {
        const val OpenAction = "app.enduring.OPEN_WIDGET"
    }
}

private suspend fun loadWidgetExcerpt(context: Context, widgetId: Int, calendarId: String): WidgetExcerpt {
    val date = LocalDate.now()
    var selectedId = calendarId
    var calendarName: String? = null
    val excerpt = try {
        val repository = CalendarRepository.open(context)
        repository.seedBundledCalendarIfEmpty()
        val calendar = repository.calendar(calendarId) ?: repository.firstCalendar()
        selectedId = calendar?.id ?: BUNDLED_CALENDAR_ID
        calendarName = calendar?.name
        repository.forDate(selectedId, date.monthValue, date.dayOfMonth)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Log.e("Enduring", "Could not load widget excerpt", failure)
        null
    }

    fun Intent.fromWidget(entryPoint: String): Intent = apply {
        data = Uri.Builder().scheme("enduring-widget").authority(entryPoint)
            .appendPath(widgetId.toString()).appendPath(selectedId).appendPath(date.toString()).build()
        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
    }

    val launch = Intent(context, MainActivity::class.java).fromWidget("excerpt").apply {
        putExtra(EXTRA_EXCERPT_CALENDAR, selectedId)
        putExtra(EXTRA_EXCERPT_DATE, date.toString())
        action = ExcerptWidget.OpenAction
        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    val body = excerpt?.body?.trim()?.takeIf(String::isNotEmpty)
    val speech = body?.let {
        ExcerptSpeechActivity.intent(context, selectedId, date)
            .fromWidget("speech")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val dateLabel = date.format(DateTimeFormatter.ofPattern("d MMM", context.resources.configuration.locales[0]))
    return WidgetExcerpt(dateLabel, calendarName, body?.let(::widgetExcerptPreview), excerpt?.imageUrl, launch, speech)
}

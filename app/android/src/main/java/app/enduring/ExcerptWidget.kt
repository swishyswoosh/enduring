package app.enduring

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Log
import android.util.SizeF
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.core.os.BundleCompat
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LocalAppWidgetOptions
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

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
            // A running Glance composition can be reused when the calendar, theme or day changes.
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
                val entry by produceState<WidgetExcerpt?>(null, widgetId, preferences.calendarId) {
                    value = loadWidgetExcerpt(context, widgetId, preferences.calendarId)
                }
                val current = entry
                if (current == null) {
                    Text(context.getString(R.string.widget_loading), style = TextStyle(color = colors.text))
                } else {
                    val imageUrl = current.imageUrl
                    val display = context.resources.displayMetrics
                    val sizeCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        BundleCompat.getParcelableArrayList(
                            options,
                            AppWidgetManager.OPTION_APPWIDGET_SIZES,
                            SizeF::class.java,
                        ).orEmpty().distinct().size
                    } else 0
                    val imageLimit = widgetImageLimit(
                        display.widthPixels,
                        display.heightPixels,
                        sizeCount,
                    )
                    val imageKey = WidgetImageKey(revision, imageUrl, imageLimit)
                    val picture by key(imageKey, options) {
                        produceState(WidgetPicture(loading = imageUrl != null)) {
                            val bitmap = imageRequests.load(imageKey, options) {
                                val image = if (imageUrl == null) null else {
                                    loadWidgetPicture(
                                        afterReconnect = afterReconnect,
                                        isConnected = { hasValidatedInternet(context) },
                                        load = { CalendarImages.load(context, imageUrl, imageLimit) },
                                        scheduleRetry = { WidgetImageRetryWorker.enqueue(context, widgetId) },
                                        monitorInternet = { report -> validatedInternet(context, report).collect {} },
                                    )
                                }
                                if (afterReconnect && revision != null) finishImageRetry(context, id, revision)
                                image
                            }
                            value = WidgetPicture(bitmap)
                        }
                    }
                    val lightBackdrop = excerptBackdropColors(lightTheme)
                    val darkBackdrop = excerptBackdropColors(darkTheme)
                    val backdropColors = WidgetBackdropColors(
                        ColorProvider(day = lightBackdrop.mask, night = darkBackdrop.mask),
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
        // Publish the cleared marker without restarting image loads for this revision.
        if (cleared) update(context, id)
    }

    companion object {
        const val OpenAction = "app.enduring.OPEN_WIDGET"
        const val CalendarExtra = "excerpt_calendar"
        const val DateExtra = "excerpt_date"
    }
}

private suspend fun loadWidgetExcerpt(context: Context, widgetId: Int, calendarId: String): WidgetExcerpt {
    val date = LocalDate.now()
    var selectedId = calendarId
    var calendarName: String? = null
    val excerpt = try {
        val repository = CalendarRepository.open(context)
        repository.ensureDefault()
        val calendar = repository.calendar(calendarId) ?: repository.firstCalendar()
        selectedId = calendar?.id ?: DEFAULT_CALENDAR_ID
        calendarName = calendar?.name
        repository.forDate(selectedId, date.monthValue, date.dayOfMonth)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Log.e("Enduring", "Could not load widget excerpt", failure)
        null
    }

    fun open(target: Class<*>, entryPoint: String) = Intent(context, target).apply {
        data = Uri.Builder().scheme("enduring-widget").authority(entryPoint)
            .appendPath(widgetId.toString()).appendPath(selectedId).appendPath(date.toString()).build()
        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        putExtra(ExcerptWidget.CalendarExtra, selectedId)
        putExtra(ExcerptWidget.DateExtra, date.toString())
    }
    val launch = open(MainActivity::class.java, "excerpt").apply {
        action = ExcerptWidget.OpenAction
        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    val body = excerpt?.body?.trim()?.takeIf(String::isNotEmpty)
    val speech = body?.let {
        open(WidgetSpeechActivity::class.java, "speech").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val dateLabel = date.format(DateTimeFormatter.ofPattern("d MMM", context.resources.configuration.locales[0]))
    return WidgetExcerpt(dateLabel, calendarName, body?.let(::widgetExcerptPreview), excerpt?.imageUrl, launch, speech)
}

abstract class EnduringWidgetReceiver : GlanceAppWidgetReceiver() {
    final override val glanceAppWidget: GlanceAppWidget = ExcerptWidget()

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetRefresh.schedule(context)
        super.onUpdate(context, appWidgetManager, appWidgetIds)
    }

    override fun onDisabled(context: Context) {
        WidgetRefresh.cancelIfUnused(context)
        super.onDisabled(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { WidgetImageRetryWorker.cancel(context, it) }
        super.onDeleted(context, appWidgetIds)
    }
}

class ExcerptWidgetReceiver : EnduringWidgetReceiver()
class ExcerptWidget3x3Receiver : EnduringWidgetReceiver()
// Preserve existing launcher bindings when offering this provider as the 3 × 4 widget.
class ExcerptWidget3x5Receiver : EnduringWidgetReceiver()
class ExcerptWidget5x5Receiver : EnduringWidgetReceiver()

private fun enduringWidgetIds(context: Context): List<Int> {
    val manager = AppWidgetManager.getInstance(context)
    return listOf(
        ExcerptWidgetReceiver::class.java,
        ExcerptWidget3x3Receiver::class.java,
        ExcerptWidget3x5Receiver::class.java,
        ExcerptWidget5x5Receiver::class.java,
    ).flatMap { manager.getAppWidgetIds(ComponentName(context, it)).asList() }
}

suspend fun refreshEnduringWidgets(context: Context) {
    val ids = enduringWidgetIds(context)
    if (ids.isEmpty()) return
    val widget = ExcerptWidget()
    val manager = GlanceAppWidgetManager(context)
    for (id in ids) {
        // The launcher may remove an instance between the snapshot and a settings refresh.
        val glanceId = try {
            manager.getGlanceIdBy(id)
        } catch (_: IllegalArgumentException) {
            continue
        }
        widget.refresh(context, glanceId)
    }
}

class WidgetRefresh : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_LOCALE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED, RefreshAction -> Unit
            else -> return
        }
        if (enduringWidgetIds(context).isEmpty()) return
        schedule(context)
        val task = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                refreshEnduringWidgets(context)
            } finally {
                task.finish()
            }
        }
    }

    companion object {
        private const val RefreshAction = "app.enduring.REFRESH"

        private fun pending(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0, Intent(context, WidgetRefresh::class.java).setAction(RefreshAction),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        fun schedule(context: Context) {
            if (enduringWidgetIds(context).isEmpty()) return
            val zone = ZoneId.systemDefault()
            val midnight = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, midnight, pending(context),
            )
        }

        fun cancelIfUnused(context: Context) {
            if (enduringWidgetIds(context).isEmpty()) {
                context.getSystemService(AlarmManager::class.java).cancel(pending(context))
            }
        }
    }
}

package app.enduring

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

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
// Keep the old 3 × 5 receiver name so existing widgets retain their launcher binding.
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
        // The launcher can remove a widget after its ID is listed and before Glance resolves it.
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

package app.enduring

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf

internal class WidgetImageRetryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val widgetId = inputData.getInt(WidgetId, AppWidgetManager.INVALID_APPWIDGET_ID)
        val context = applicationContext
        val provider = AppWidgetManager.getInstance(context).getAppWidgetInfo(widgetId)?.provider
        if (provider?.packageName != context.packageName) return Result.success()
        val id = try {
            GlanceAppWidgetManager(context).getGlanceIdBy(widgetId)
        } catch (_: IllegalArgumentException) {
            return Result.success()
        }
        if (!hasValidatedInternet(context)) return Result.retry()
        ExcerptWidget().refresh(context, id, afterReconnect = true)
        return Result.success()
    }

    companion object {
        private const val WidgetId = "widget_id"

        // WorkManager keeps the pending redraw even when Glance closes the original composition.
        fun enqueue(context: Context, widgetId: Int) {
            val request = OneTimeWorkRequestBuilder<WidgetImageRetryWorker>()
                .setInputData(workDataOf(WidgetId to widgetId))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(workName(widgetId), ExistingWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context, widgetId: Int) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(widgetId))
        }

        private fun workName(widgetId: Int): String = "widget-image-retry:$widgetId"
    }
}

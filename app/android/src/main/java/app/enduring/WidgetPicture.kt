package app.enduring

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.core.os.BundleCompat
import kotlin.math.sqrt

internal data class WidgetPicture(val bitmap: Bitmap? = null, val loading: Boolean = false)

@Composable
internal fun widgetPicture(
    context: Context,
    widgetId: Int,
    imageUrl: String?,
    revision: Long?,
    options: Bundle,
    afterReconnect: Boolean,
    imageRequests: WidgetImageRequests<Bitmap>,
    finishRetry: suspend (Long) -> Unit,
): WidgetPicture {
    val display = context.resources.displayMetrics
    val sizeCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        BundleCompat.getParcelableArrayList(
            options,
            AppWidgetManager.OPTION_APPWIDGET_SIZES,
            SizeF::class.java,
        ).orEmpty().distinct().size
    } else 0
    val imageLimit = widgetImageLimit(display.widthPixels, display.heightPixels, sizeCount)
    val imageKey = WidgetImageKey(revision, imageUrl, imageLimit)
    return key(imageKey, options) {
        produceState(WidgetPicture(loading = imageUrl != null)) {
            val bitmap = imageRequests.load(imageKey, options) {
                val image = if (imageUrl == null) null else {
                    loadWidgetPicture(
                        afterReconnect = afterReconnect,
                        isConnected = { hasValidatedInternet(context) },
                        load = { CalendarImages.load(context, imageUrl, imageLimit) },
                        scheduleRetry = { WidgetImageRetryWorker.enqueue(context, widgetId) },
                        monitorInternet = { report -> monitorValidatedInternet(context, report) },
                    )
                }
                if (afterReconnect && revision != null) finishRetry(revision)
                image
            }
            value = WidgetPicture(bitmap)
        }.value
    }
}

internal fun widgetImageLimit(displayWidthPx: Int, displayHeightPx: Int, sizeCount: Int): Int {
    // The RemoteViews bitmap budget is six bytes per display pixel across all variants.
    // Reserve room for at least two variants, at four bytes per pixel of each ARGB bitmap.
    val pixelsPerSize = displayWidthPx.toDouble() * displayHeightPx * 6 / (4.0 * maxOf(2, sizeCount))
    return sqrt(pixelsPerSize).toInt().coerceIn(1, CalendarImages.MAX_IMAGE_DIMENSION)
}

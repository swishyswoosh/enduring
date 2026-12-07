package app.enduring

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.TextUtils
import android.util.Log
import android.util.SizeF
import android.view.View
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.BundleCompat
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LocalAppWidgetOptions
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.wrapContentHeight
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ExcerptWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        provideContent {
            // A running Glance composition can be reused when the calendar, theme or day changes.
            val revision = currentState<Preferences>()[WidgetRevision]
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
                            LocalAppWidgetOptions.current,
                            AppWidgetManager.OPTION_APPWIDGET_SIZES,
                            SizeF::class.java,
                        ).orEmpty().distinct().size
                    } else 0
                    val imageLimit = widgetImageLimit(
                        display.widthPixels,
                        display.heightPixels,
                        sizeCount,
                    )
                    val picture by key(imageUrl, imageLimit) {
                        produceState(WidgetPicture(loading = imageUrl != null)) {
                            if (imageUrl != null) {
                                val bitmap = CalendarImages.load(context, imageUrl, imageLimit)
                                value = WidgetPicture(bitmap)
                            }
                        }
                    }
                    val lightBackdrop = excerptBackdropColors(lightTheme)
                    val darkBackdrop = excerptBackdropColors(darkTheme)
                    val backdropColors = WidgetBackdropColors(
                        ColorProvider(day = lightBackdrop.mask, night = darkBackdrop.mask),
                        ColorProvider(day = lightBackdrop.text, night = darkBackdrop.text),
                    )
                    ExcerptCard(current, picture, colors, backdropColors)
                }
            }
        }
    }

    suspend fun refresh(context: Context, id: GlanceId) {
        updateAppWidgetState(context, id) { state ->
            state[WidgetRevision] = (state[WidgetRevision] ?: 0L) + 1L
        }
        update(context, id)
    }

    companion object {
        const val OpenAction = "app.enduring.OPEN_WIDGET"
        const val CalendarExtra = "excerpt_calendar"
        const val DateExtra = "excerpt_date"
        private val WidgetRevision = longPreferencesKey("excerpt_revision")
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

private data class WidgetExcerpt(
    val dateLabel: String,
    val calendarName: String?,
    val preview: WidgetExcerptPreview?,
    val imageUrl: String?,
    val launch: Intent,
    val speech: Intent?,
)

private data class WidgetPicture(val bitmap: Bitmap? = null, val loading: Boolean = false)

private data class WidgetColors(
    val surface: ColorProvider,
    val text: ColorProvider,
    val secondaryText: ColorProvider,
)

private data class WidgetBackdropColors(val mask: ColorProvider, val text: ColorProvider)

@Composable
private fun ExcerptCard(
    entry: WidgetExcerpt,
    picture: WidgetPicture,
    colors: WidgetColors,
    backdropColors: WidgetBackdropColors,
) {
    val context = LocalContext.current
    val openExcerpt = actionStartActivity(entry.launch)
    val size = LocalSize.current
    val compact = size.width < 220.dp
    val sidePadding = if (compact) 6.dp else 16.dp
    val headingSize = if (compact) 13 else 16
    val normalBodySize = if (compact) 15 else 16
    val topPadding = 3.dp
    val bottomPadding = 3.dp
    val headingPadding = 3.dp
    val speechSize = 36.dp
    val speechSpace = if (entry.speech == null) 0.dp else speechSize
    val backdropInset = 4.dp
    val maskSidePadding = 6.dp
    val maskVerticalPadding = 4.dp
    val preview = entry.preview
    val hasBackdrop = !entry.imageUrl.isNullOrBlank()
    val fontScale = context.resources.configuration.fontScale
    val (title, bodySize) = remember(context, size, fontScale, entry.dateLabel, entry.calendarName, speechSpace, hasBackdrop, preview?.text) {
        val density = context.resources.displayMetrics.density
        fun Dp.px() = (value * density).roundToInt()
        val headingFont = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        val textView = TextView(context).apply {
            textDirection = View.TEXT_DIRECTION_LOCALE
            typeface = headingFont
            textSize = headingSize.toFloat()
        }
        val cardWidth = size.width.px() - 2 * sidePadding.px()
        val widgetTitle = entry.calendarName?.let { calendarName ->
            val suffix = " - ${entry.dateLabel}"
            val nameWidth = (cardWidth - textView.paint.measureText(suffix)).coerceAtLeast(0f)
            "${TextUtils.ellipsize(calendarName, textView.paint, nameWidth, TextUtils.TruncateAt.END)}$suffix"
        } ?: entry.dateLabel
        val headerHeight = textView.heightFor(widgetTitle, cardWidth, headingSize, headingFont, maxLines = 1) +
            2 * headingPadding.px()
        val fittedSize = preview?.let {
            val horizontalInset = if (hasBackdrop) 2 * (backdropInset.px() + maskSidePadding.px()) else 0
            val verticalInset = if (hasBackdrop) 2 * maskVerticalPadding.px() else 0
            val width = cardWidth - horizontalInset
            val height = size.height.px() - topPadding.px() - bottomPadding.px() - headerHeight -
                speechSpace.px() - verticalInset
            // Widget sizes come from the launcher. Keep the normal body sizes as ceilings.
            (normalBodySize downTo (PassageTextSize.MIN + 1)).firstOrNull { candidate ->
                textView.heightFor(it.text, width, candidate, Typeface.SERIF) <= height
            } ?: PassageTextSize.MIN
        } ?: normalBodySize
        widgetTitle to fittedSize
    }
    Column(
        GlanceModifier.fillMaxSize()
            .background(ImageProvider(R.drawable.widget_card), ContentScale.FillBounds, ColorFilter.tint(colors.surface))
            .padding(top = topPadding, bottom = bottomPadding),
    ) {
        Text(
            title, GlanceModifier.fillMaxWidth().clickable(openExcerpt)
                .padding(start = sidePadding, end = sidePadding, top = headingPadding, bottom = headingPadding),
            style = TextStyle(
                color = colors.text, fontSize = headingSize.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif,
            ),
            maxLines = 1,
        )
        val bitmap = picture.bitmap
        val pictureOnly = entry.preview == null && entry.imageUrl != null
        val body = GlanceModifier.fillMaxSize().padding(start = sidePadding, end = sidePadding)
        Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.BottomEnd) {
            if (bitmap != null) {
                Image(
                    ImageProvider(bitmap),
                    contentDescription = if (pictureOnly) context.getString(R.string.calendar_image_description) else null,
                    modifier = if (pictureOnly) body.clickable(openExcerpt) else body,
                    contentScale = if (pictureOnly) ContentScale.Fit else ContentScale.Crop,
                )
            }
            if (pictureOnly && bitmap == null) {
                val label = if (picture.loading) R.string.calendar_image_loading else R.string.calendar_image_unavailable
                Box(body, contentAlignment = Alignment.Center) {
                    Text(context.getString(label), GlanceModifier.clickable(openExcerpt), style = TextStyle(color = colors.text))
                }
            }
            if (!pictureOnly) {
                Box(body.padding(bottom = speechSpace), contentAlignment = Alignment.Center) {
                    val viewport = GlanceModifier.fillMaxWidth().wrapContentHeight()
                    val row = GlanceModifier.fillMaxWidth().let {
                        if (bitmap == null) it else it.background(backdropColors.mask)
                    }
                    WidgetExcerptText(
                        preview,
                        openExcerpt,
                        if (bitmap == null) colors else colors.copy(text = backdropColors.text, secondaryText = backdropColors.text),
                        bodySize.sp,
                        modifier = if (hasBackdrop) viewport.padding(horizontal = backdropInset) else viewport,
                        textRow = if (hasBackdrop) row.padding(horizontal = maskSidePadding, vertical = maskVerticalPadding) else row,
                    )
                }
            }
            entry.speech?.let { speech ->
                val label = context.getString(R.string.widget_read_aloud)
                Box(GlanceModifier.padding(end = 8.dp)) {
                    Box(
                        GlanceModifier.size(speechSize).clickable(actionStartActivity(speech))
                            .semantics { contentDescription = label },
                        contentAlignment = Alignment.BottomEnd,
                    ) {
                        Box(GlanceModifier.padding(bottom = 4.dp)) {
                            Image(
                                ImageProvider(R.drawable.ic_volume_up),
                                contentDescription = null,
                                GlanceModifier.size(18.dp)
                                    .background(ImageProvider(R.drawable.widget_card), ContentScale.FillBounds, ColorFilter.tint(colors.surface))
                                    .padding(2.dp),
                                colorFilter = ColorFilter.tint(colors.text),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun TextView.heightFor(
    value: String,
    width: Int,
    size: Int,
    font: Typeface,
    maxLines: Int = Int.MAX_VALUE,
): Int {
    typeface = font
    textSize = size.toFloat()
    text = value
    this.maxLines = maxLines
    measure(
        View.MeasureSpec.makeMeasureSpec(width.coerceAtLeast(1), View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
    )
    return measuredHeight
}

@Composable
private fun WidgetExcerptText(
    preview: WidgetExcerptPreview?,
    openExcerpt: Action,
    colors: WidgetColors,
    bodySize: TextUnit,
    modifier: GlanceModifier,
    textRow: GlanceModifier,
) {
    val context = LocalContext.current
    LazyColumn(modifier) {
        item {
            Text(
                preview?.text ?: context.getString(R.string.widget_no_excerpt),
                textRow.clickable(openExcerpt),
                style = TextStyle(color = colors.text, fontSize = bodySize, fontFamily = FontFamily.Serif),
            )
        }
        if (preview?.truncated == true) {
            item {
                Text(
                    context.getString(R.string.widget_preview_more),
                    textRow.clickable(openExcerpt).padding(vertical = 7.dp),
                    style = TextStyle(color = colors.secondaryText, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                )
            }
        }
    }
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

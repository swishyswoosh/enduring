package app.enduring

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.text.TextUtils
import android.view.View
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.background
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
import kotlin.math.roundToInt

internal data class WidgetExcerpt(
    val dateLabel: String,
    val calendarName: String?,
    val preview: WidgetExcerptPreview?,
    val imageUrl: String?,
    val launch: Intent,
    val speech: Intent?,
)

internal data class WidgetPicture(val bitmap: Bitmap? = null, val loading: Boolean = false)

internal data class WidgetColors(
    val surface: ColorProvider,
    val text: ColorProvider,
    val secondaryText: ColorProvider,
)

internal data class WidgetBackdropColors(val mask: ColorProvider, val text: ColorProvider)

private const val WidgetContinuationSizeSp = 13
private val WidgetContinuationPadding = 7.dp

@Composable
internal fun WidgetExcerptCard(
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
    val headingSizeSp = if (compact) 13 else 16
    val maxBodySizeSp = if (compact) 15 else 16
    val verticalPadding = if (compact) 2.dp else 3.dp
    val headingPadding = if (compact) 2.dp else 3.dp
    val speechSize = 36.dp
    val speechSpace = if (entry.speech == null) 0.dp else speechSize
    val backdropInset = 4.dp
    val maskSidePadding = 6.dp
    val maskVerticalPadding = if (compact) 3.dp else 4.dp
    val preview = entry.preview
    val hasBackdrop = !entry.imageUrl.isNullOrBlank()
    val continuation = context.getString(R.string.widget_preview_more)
    val fontScale = context.resources.configuration.fontScale
    val (title, fit) = remember(
        context, size, fontScale, entry.dateLabel, entry.calendarName, speechSpace, hasBackdrop, preview, continuation,
    ) {
        val density = context.resources.displayMetrics.density
        fun Dp.px() = (value * density).roundToInt()
        val headingFont = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        val textView = TextView(context).apply {
            textDirection = View.TEXT_DIRECTION_LOCALE
            typeface = headingFont
            textSize = headingSizeSp.toFloat()
        }
        val cardWidthPx = size.width.px() - 2 * sidePadding.px()
        val widgetTitle = entry.calendarName?.let { calendarName ->
            val suffix = " - ${entry.dateLabel}"
            val nameWidthPx = (cardWidthPx - textView.paint.measureText(suffix)).coerceAtLeast(0f)
            "${TextUtils.ellipsize(calendarName, textView.paint, nameWidthPx, TextUtils.TruncateAt.END)}$suffix"
        } ?: entry.dateLabel
        val headerHeightPx = textView.measureTextHeightPx(widgetTitle, cardWidthPx, headingSizeSp, headingFont, maxLines = 1) +
            2 * headingPadding.px()
        val excerptFit = preview?.let {
            val horizontalInsetPx = if (hasBackdrop) 2 * (backdropInset.px() + maskSidePadding.px()) else 0
            val rowCount = if (it.truncated) 2 else 1
            val verticalInsetPx = if (hasBackdrop) rowCount * 2 * maskVerticalPadding.px() else 0
            val widthPx = cardWidthPx - horizontalInsetPx
            val heightPx = size.height.px() - 2 * verticalPadding.px() - headerHeightPx -
                speechSpace.px() - verticalInsetPx
            textView.fitWidgetExcerpt(it, widthPx, heightPx, maxBodySizeSp, continuation)
        }
        widgetTitle to excerptFit
    }
    Column(
        GlanceModifier.fillMaxSize()
            .background(ImageProvider(R.drawable.widget_card), ContentScale.FillBounds, ColorFilter.tint(colors.surface))
            .padding(vertical = verticalPadding),
    ) {
        Text(
            title, GlanceModifier.fillMaxWidth().clickable(openExcerpt)
                .padding(start = sidePadding, end = sidePadding, top = headingPadding, bottom = headingPadding),
            style = TextStyle(
                color = colors.text, fontSize = headingSizeSp.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif,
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
                    val viewport = if (fit?.fits == false) {
                        GlanceModifier.fillMaxSize()
                    } else {
                        GlanceModifier.fillMaxWidth().wrapContentHeight()
                    }
                    val row = GlanceModifier.fillMaxWidth().let {
                        if (bitmap == null) it else it.background(backdropColors.mask)
                    }
                    WidgetExcerptText(
                        preview,
                        openExcerpt,
                        if (bitmap == null) colors else colors.copy(text = backdropColors.text, secondaryText = backdropColors.text),
                        (fit?.fontSizeSp ?: maxBodySizeSp).sp,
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

internal data class WidgetExcerptFit(val fontSizeSp: Int, val fits: Boolean)

internal fun TextView.fitWidgetExcerpt(
    preview: WidgetExcerptPreview,
    widthPx: Int,
    heightPx: Int,
    maxBodySizeSp: Int,
    continuation: String,
): WidgetExcerptFit {
    val continuationHeightPx = if (preview.truncated) {
        val paddingPx = (WidgetContinuationPadding.value * resources.displayMetrics.density).roundToInt()
        measureTextHeightPx(continuation, widthPx, WidgetContinuationSizeSp, Typeface.DEFAULT_BOLD) + 2 * paddingPx
    } else 0
    val fontSizeSp = (maxBodySizeSp downTo PassageTextSize.MIN).firstOrNull { candidate ->
        measureTextHeightPx(preview.text, widthPx, candidate, Typeface.SERIF) + continuationHeightPx <= heightPx
    }
    return WidgetExcerptFit(fontSizeSp ?: PassageTextSize.MIN, fits = fontSizeSp != null)
}

private fun TextView.measureTextHeightPx(
    value: String,
    widthPx: Int,
    textSizeSp: Int,
    font: Typeface,
    maxLines: Int = Int.MAX_VALUE,
): Int {
    typeface = font
    textSize = textSizeSp.toFloat()
    text = value
    this.maxLines = maxLines
    measure(
        View.MeasureSpec.makeMeasureSpec(widthPx.coerceAtLeast(1), View.MeasureSpec.EXACTLY),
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
                    textRow.clickable(openExcerpt).padding(vertical = WidgetContinuationPadding),
                    style = TextStyle(
                        color = colors.secondaryText, fontSize = WidgetContinuationSizeSp.sp, fontWeight = FontWeight.Bold,
                    ),
                )
            }
        }
    }
}

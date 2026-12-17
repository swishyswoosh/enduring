package app.enduring

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.layout.wrapContentHeight
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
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

internal data class WidgetColors(
    val surface: ColorProvider,
    val text: ColorProvider,
    val secondaryText: ColorProvider,
)

internal data class WidgetBackdropColors(val maskTint: ColorProvider, val text: ColorProvider)

private const val WidgetContinuationSizeSp = 13
private val WidgetContinuationPadding = 7.dp
private val WidgetSpeakerFaceSize = 18.dp
private val WidgetSpeakerBottomPadding = 4.dp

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
    val dimensions = WidgetCardDimensions(size, hasSpeech = entry.speech != null)
    val preview = entry.preview
    val hasBackdrop = !entry.imageUrl.isNullOrBlank()
    val continuation = context.getString(R.string.widget_preview_more)
    val fontScale = context.resources.configuration.fontScale
    val measurement = remember(
        context, size, fontScale, entry.dateLabel, entry.calendarName, dimensions.speechSpace,
        hasBackdrop, preview, continuation,
    ) {
        measureWidgetExcerpt(context, entry, dimensions, hasBackdrop, continuation)
    }
    val canClipOutline = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val bitmap = picture.bitmap
    val pictureOnly = preview == null && entry.imageUrl != null
    val mask = bitmap?.takeUnless { pictureOnly }?.let {
        val tint = backdropColors.maskTint.getColor(context).toArgb()
        val text = backdropColors.text.getColor(context).toArgb()
        val surface = colors.surface.getColor(context).toArgb()
        remember(it, tint, text, surface) { widgetBackdropMask(context, it, tint, text, surface) }
    }
    val fullBleed = canClipOutline && hasBackdrop && !pictureOnly
    val imageBottomInset = if (canClipOutline) 0.dp else 6.dp
    val cardBottomPadding = if (fullBleed) 0.dp else dimensions.verticalPadding
    val speakerBottomInset = dimensions.verticalPadding - cardBottomPadding
    val card = GlanceModifier.fillMaxSize()
        .background(ImageProvider(R.drawable.widget_card), ContentScale.FillBounds, ColorFilter.tint(colors.surface))
    val frame = if (canClipOutline) card.cornerRadius(R.dimen.widget_card_radius) else card
    Column(frame.padding(top = dimensions.verticalPadding, bottom = cardBottomPadding)) {
        Row(
            modifier = GlanceModifier.fillMaxWidth().clickable(openExcerpt)
                .height(measurement.headingHeight).padding(horizontal = dimensions.sidePadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val headingStyle = TextStyle(
                color = colors.text,
                fontSize = (dimensions.headingLineSizeSp - 2).sp,
                fontFamily = FontFamily.Serif,
                textAlign = TextAlign.Right,
            )
            entry.calendarName?.let { name ->
                Text(name, GlanceModifier.width(dimensions.titleWidth), style = headingStyle, maxLines = 1)
            }
            Text(
                entry.dateLabel,
                GlanceModifier.defaultWeight().padding(start = 8.dp),
                style = headingStyle.copy(textAlign = TextAlign.Left),
                maxLines = 1,
            )
        }
        val body = GlanceModifier.fillMaxSize().padding(start = dimensions.sidePadding, end = dimensions.sidePadding)
        Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.BottomEnd) {
            if (bitmap != null) {
                val image = if (fullBleed) GlanceModifier.fillMaxSize() else body.padding(bottom = imageBottomInset)
                Image(
                    ImageProvider(bitmap),
                    contentDescription = if (pictureOnly) context.getString(R.string.calendar_image_description) else null,
                    modifier = if (pictureOnly) image.clickable(openExcerpt) else image,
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
                val fit = measurement.excerptFit
                val density = context.resources.displayMetrics.density
                val topInset = if (hasBackdrop && entry.speech != null) {
                    maxOf(0.dp, WidgetSpeakerFaceSize + WidgetSpeakerBottomPadding + speakerBottomInset - imageBottomInset)
                } else 0.dp
                val bottomInset = if (hasBackdrop) topInset + imageBottomInset else dimensions.speechSpace
                val additionalReservePx = (
                    (topInset + bottomInset - dimensions.speechSpace - speakerBottomInset).value * density
                ).roundToInt()
                Box(body.padding(top = topInset, bottom = bottomInset), contentAlignment = Alignment.Center) {
                    val viewport = if (fit != null && (!fit.fits || fit.remainingHeightPx < additionalReservePx)) {
                        GlanceModifier.fillMaxSize()
                    } else {
                        GlanceModifier.fillMaxWidth().wrapContentHeight()
                    }
                    var row = GlanceModifier.fillMaxWidth()
                    if (mask != null) {
                        row = row.background(
                            ImageProvider(mask),
                            ContentScale.FillBounds,
                            ColorFilter.tint(backdropColors.maskTint),
                        )
                    }
                    WidgetExcerptText(
                        preview,
                        openExcerpt,
                        if (mask == null) colors else colors.copy(
                            text = backdropColors.text,
                            secondaryText = backdropColors.text,
                        ),
                        (fit?.fontSizeSp ?: dimensions.maxBodySizeSp).sp,
                        modifier = if (hasBackdrop) viewport.padding(horizontal = dimensions.backdropInset) else viewport,
                        textRow = if (hasBackdrop) {
                            row.padding(horizontal = dimensions.maskSidePadding, vertical = dimensions.maskVerticalPadding)
                        } else row,
                    )
                }
            }
            entry.speech?.let { speech ->
                WidgetSpeechButton(
                    speech = speech,
                    tapSize = dimensions.speechSize,
                    bottomInset = speakerBottomInset,
                    face = mask ?: R.drawable.widget_card,
                    faceTint = if (mask == null) colors.surface else backdropColors.maskTint,
                    iconTint = if (mask == null) colors.text else backdropColors.text,
                )
            }
        }
    }
}

internal fun widgetBackdropMask(context: Context, bitmap: Bitmap, tint: Int, text: Int, surface: Int): Int {
    val alpha = Color.alpha(context.getColor(R.color.widget_mask_light))
    val mask = ColorUtils.setAlphaComponent(tint, alpha)
    // Sample across the photo because the launcher can crop it differently at each widget size.
    for (row in 0..8) {
        for (column in 0..8) {
            val pixel = bitmap.getPixel(column * (bitmap.width - 1) / 8, row * (bitmap.height - 1) / 8)
            val background = ColorUtils.compositeColors(pixel, surface)
            if (ColorUtils.calculateContrast(text, ColorUtils.compositeColors(mask, background)) < 4.5) {
                return R.drawable.widget_excerpt_mask_strong
            }
        }
    }
    return R.drawable.widget_excerpt_mask
}

@Composable
private fun WidgetSpeechButton(
    speech: Intent,
    tapSize: Dp,
    bottomInset: Dp,
    face: Int,
    faceTint: ColorProvider,
    iconTint: ColorProvider,
) {
    val context = LocalContext.current
    val label = context.getString(R.string.read_aloud)
    Box(GlanceModifier.padding(end = 8.dp, bottom = bottomInset)) {
        Box(
            GlanceModifier.size(tapSize).clickable(actionStartActivity(speech))
                .semantics { contentDescription = label },
            contentAlignment = Alignment.BottomEnd,
        ) {
            Box(GlanceModifier.padding(bottom = WidgetSpeakerBottomPadding)) {
                Image(
                    ImageProvider(R.drawable.ic_volume_up),
                    contentDescription = null,
                    GlanceModifier.size(WidgetSpeakerFaceSize)
                        .background(ImageProvider(face), ContentScale.FillBounds, ColorFilter.tint(faceTint))
                        .padding(2.dp),
                    colorFilter = ColorFilter.tint(iconTint),
                )
            }
        }
    }
}

private class WidgetCardDimensions(val size: DpSize, hasSpeech: Boolean) {
    private val compact = size.width < 220.dp
    val sidePadding = if (compact) 6.dp else 16.dp
    val titleWidth = (size.width - sidePadding * 2) * 0.6f
    val headingLineSizeSp = if (compact) 13 else 16
    val maxBodySizeSp = if (compact) 15 else 16
    val verticalPadding = if (compact) 2.dp else 3.dp
    val headingPadding = if (compact) 2.dp else 3.dp
    val speechSize = 36.dp
    val speechSpace = if (hasSpeech) speechSize else 0.dp
    val backdropInset = 4.dp
    val maskSidePadding = 6.dp
    val maskVerticalPadding = if (compact) 3.dp else 4.dp
}

private data class WidgetCardMeasurement(val headingHeight: Dp, val excerptFit: WidgetExcerptFit?)

private fun measureWidgetExcerpt(
    context: Context,
    entry: WidgetExcerpt,
    dimensions: WidgetCardDimensions,
    hasBackdrop: Boolean,
    continuation: String,
): WidgetCardMeasurement {
    val density = context.resources.displayMetrics.density
    fun Dp.px() = (value * density).roundToInt()
    val headingFont = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    val textView = TextView(context).apply {
        textDirection = View.TEXT_DIRECTION_LOCALE
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
    }
    val cardWidthPx = dimensions.size.width.px() - 2 * dimensions.sidePadding.px()
    val titleHeightPx = maxOf(
        textView.measureTextHeightPx(
            entry.calendarName.orEmpty(), dimensions.titleWidth.px(), dimensions.headingLineSizeSp, headingFont, maxLines = 1,
        ),
        textView.measureTextHeightPx(entry.dateLabel, cardWidthPx, dimensions.headingLineSizeSp, headingFont, maxLines = 1),
    ) + 2 * dimensions.headingPadding.px()
    val excerptFit = entry.preview?.let {
        val horizontalInsetPx = if (hasBackdrop) {
            2 * (dimensions.backdropInset.px() + dimensions.maskSidePadding.px())
        } else 0
        val rowCount = if (it.truncated) 2 else 1
        val verticalInsetPx = if (hasBackdrop) rowCount * 2 * dimensions.maskVerticalPadding.px() else 0
        val widthPx = cardWidthPx - horizontalInsetPx
        val heightPx = dimensions.size.height.px() - 2 * dimensions.verticalPadding.px() - titleHeightPx -
            dimensions.speechSpace.px() - verticalInsetPx
        textView.fitWidgetExcerpt(it, widthPx, heightPx, dimensions.maxBodySizeSp, continuation)
    }
    return WidgetCardMeasurement((titleHeightPx / density).dp, excerptFit)
}

internal data class WidgetExcerptFit(val fontSizeSp: Int, val remainingHeightPx: Int) {
    val fits: Boolean get() = remainingHeightPx >= 0
}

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
    for (candidate in maxBodySizeSp downTo PassageTextSize.MIN) {
        val textHeightPx = measureTextHeightPx(preview.text, widthPx, candidate, Typeface.SERIF)
        val remainingHeightPx = heightPx - textHeightPx - continuationHeightPx
        if (remainingHeightPx >= 0) return WidgetExcerptFit(candidate, remainingHeightPx)
    }
    return WidgetExcerptFit(PassageTextSize.MIN, remainingHeightPx = -1)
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

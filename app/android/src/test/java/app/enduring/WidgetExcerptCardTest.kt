package app.enduring

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.children
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.glance.unit.ColorProvider
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "xxhdpi")
class WidgetExcerptCardTest {
    @Test fun maskStrengthFollowsBackdropContrast() {
        val context = RuntimeEnvironment.getApplication()
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val black = Color.Black.toArgb()
        val white = Color.White.toArgb()
        bitmap.eraseColor(black)
        assertEquals(R.drawable.widget_excerpt_mask, widgetBackdropMask(context, bitmap, black, white, white))
        bitmap.eraseColor(white)
        assertEquals(R.drawable.widget_excerpt_mask_strong, widgetBackdropMask(context, bitmap, black, white, white))
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    @Test fun backdropUsesRoundedCardAndKeepsTheSpeakerTarget() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val black = ColorProvider(Color.Black)
        val white = ColorProvider(Color.White)
        val passage = "What small thing do you do differently when you want someone to feel welcome? " +
            "Which part could another person carry forward?"
        val views = GlanceRemoteViews().compose(context, DpSize(194.dp, 243.dp)) {
            WidgetExcerptCard(
                entry = WidgetExcerpt(
                    dateLabel = "16 Dec",
                    calendarName = "Mindfulness",
                    preview = WidgetExcerptPreview(passage, truncated = false),
                    imageUrl = "https://example.org/backdrop.jpg",
                    launch = Intent(context, MainActivity::class.java),
                    speech = Intent(context, ExcerptSpeechActivity::class.java),
                ),
                picture = WidgetPicture(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)),
                colors = WidgetColors(white, black, black),
                backdropColors = WidgetBackdropColors(black, white),
            )
        }.remoteViews
        val root = views.apply(context, FrameLayout(context))
        val density = context.resources.displayMetrics.density
        val exact = View.MeasureSpec.EXACTLY
        root.measure(
            View.MeasureSpec.makeMeasureSpec((194 * density).roundToInt(), exact),
            View.MeasureSpec.makeMeasureSpec((243 * density).roundToInt(), exact),
        )
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)

        val tree = root.viewTree().toList()
        val headerLabels = tree.filterIsInstance<TextView>()
        val title = headerLabels.single { it.text.toString() == "Mindfulness" }
        val date = headerLabels.single { it.text.toString() == "16 Dec" }
        assertEquals(11 * density, title.textSize, 0.5f)
        assertFalse(title.typeface.isBold)
        assertTrue(title.leftInRoot() + title.width <= date.leftInRoot())
        assertEquals(title.layout.width.toFloat(), title.layout.getLineRight(0), 1f)
        assertTrue(date.layout.width > date.layout.getLineWidth(0) + 1)
        assertEquals(0f, date.layout.getLineLeft(0), 1f)
        val backdrop = tree.filterIsInstance<ImageView>().single {
            (it.drawable as? BitmapDrawable)?.bitmap?.width == 4
        }
        val frame = generateSequence<View>(backdrop) { it.parent as? View }.first(View::getClipToOutline)
        assertEquals(frame.width, backdrop.width)
        assertEquals(frame.height + frame.topInRoot(), backdrop.height + backdrop.topInRoot())
        val speaker = tree.single { it.contentDescription?.toString() == context.getString(R.string.read_aloud) }
        val tapSize = (36 * density).roundToInt()
        assertEquals(tapSize, speaker.width)
        assertEquals(tapSize, speaker.height)
        val excerpt = tree.filterIsInstance<ListView>().single()
        val viewport = generateSequence<View>(excerpt) { it.parent as? View }.first { it.paddingTop > 0 }
        assertEquals(viewport.paddingTop, viewport.paddingBottom)
        assertTrue(viewport.paddingBottom < tapSize)
    }

    private fun View.viewTree(): Sequence<View> =
        sequenceOf(this) + if (this is ViewGroup) children.flatMap { it.viewTree() } else emptySequence()

    private fun View.topInRoot(): Int = generateSequence(this) { it.parent as? View }.sumOf { it.top }

    private fun View.leftInRoot(): Int = generateSequence(this) { it.parent as? View }.sumOf { it.left }
}

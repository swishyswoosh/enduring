package app.enduring

import android.graphics.Typeface
import android.view.View
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "xhdpi", manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetExcerptFitTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val body = "Pause and breathe.\nNotice the light.\nFeel your feet.\nListen for a moment."
    private val continuation = "Open in Enduring to keep reading"
    private val widthPx = 284

    @Test fun reservesSpaceForTheContinuationRowWhenResized() {
        val preview = WidgetExcerptPreview(body, truncated = true)
        val floorHeight = height(body, PassageTextSize.MIN) + height(continuation, 13, Typeface.DEFAULT_BOLD) + 28
        val compact = TextView(context).fitWidgetExcerpt(preview, widthPx, floorHeight, 15, continuation)
        val larger = TextView(context).fitWidgetExcerpt(preview, widthPx, floorHeight + 100, 15, continuation)

        assertEquals(12, compact.fontSizeSp)
        assertTrue(compact.fits)
        assertEquals(0, compact.remainingHeightPx)
        assertEquals(15, larger.fontSizeSp)
        assertTrue(larger.fits)
    }

    @Test fun detectsWhenEvenTheFloorNeedsScrolling() {
        val preview = WidgetExcerptPreview(body, truncated = false)
        val viewport = height(body, PassageTextSize.MIN) - 1
        val result = TextView(context).fitWidgetExcerpt(preview, widthPx, viewport, 15, continuation)

        assertEquals(PassageTextSize.MIN, result.fontSizeSp)
        assertFalse(result.fits)
    }

    @Test fun shortExcerptUsesTheAvailableFontSizeWithoutAContinuation() {
        val preview = WidgetExcerptPreview(body, truncated = false)
        val viewport = height(body, 15)
        val result = TextView(context).fitWidgetExcerpt(preview, widthPx, viewport, 15, continuation)

        assertEquals(15, result.fontSizeSp)
        assertTrue(result.fits)
        assertEquals(0, result.remainingHeightPx)

        val extraSpace = TextView(context).fitWidgetExcerpt(preview, widthPx, viewport + 24, 15, continuation)
        assertEquals(15, extraSpace.fontSizeSp)
        assertEquals(24, extraSpace.remainingHeightPx)
    }

    private fun height(text: String, textSizeSp: Int, font: Typeface = Typeface.SERIF): Int {
        val view = TextView(context)
        view.typeface = font
        view.textSize = textSizeSp.toFloat()
        view.text = text
        view.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        return view.measuredHeight
    }
}

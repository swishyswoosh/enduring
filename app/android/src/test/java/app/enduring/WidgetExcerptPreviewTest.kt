package app.enduring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetExcerptPreviewTest {
    @Test
    fun widgetImageResolutionRespectsDisplayAndLayoutBitmapLimits() {
        assertEquals(1394, widgetImageLimit(1080, 2400, sizeCount = 2))
        assertEquals(985, widgetImageLimit(1080, 2400, sizeCount = 4))
        assertEquals(623, widgetImageLimit(540, 960, sizeCount = 1))
        assertEquals(CalendarImages.READER_MAX_DIMENSION, widgetImageLimit(1440, 3200, sizeCount = 2))
    }

    @Test
    fun retainsTheEntireExcerptAtThePreviewLimit() {
        val passage = "a".repeat(32_000)
        val preview = widgetExcerptPreview(passage)
        assertEquals(passage, preview.text)
        assertFalse(preview.truncated)
    }

    @Test
    fun dropsAnEntireSurrogatePairAtThePreviewLimit() {
        val prefix = "a".repeat(31_999)
        val preview = widgetExcerptPreview(prefix + "🌿" + "the rest")
        assertEquals(prefix, preview.text)
        assertTrue(preview.truncated)
    }
}

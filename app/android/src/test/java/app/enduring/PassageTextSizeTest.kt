package app.enduring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PassageTextSizeTest {
    @Test fun automaticIsTheDefaultAndSavedManualSizesStillRestore() {
        assertNull(PassageTextSize.fromPreference(null))
        assertNull(PassageTextSize.fromPreference("unknown"))
        val sizes = mapOf("Small" to 19, "Standard" to 23, "Large" to 27,
            "ExtraLarge" to 32, "24" to 24)
        sizes.forEach { (stored, expected) ->
            assertEquals(expected, PassageTextSize.fromPreference(stored)?.fontSize)
        }
    }

    @Test fun passageSizeStepsByOneAndClampsAtBothEnds() {
        val standard = PassageTextSize.of(23)
        assertEquals(24, standard.adjustBy(1).fontSize)
        assertEquals(22, standard.adjustBy(-1).fontSize)
        assertEquals(12, PassageTextSize.of(12).adjustBy(-1).fontSize)
        assertEquals(40, PassageTextSize.of(40).adjustBy(1).fontSize)
    }

    @Test fun fitUsesTheLargestSizeThatFitsWithATwelvePointFloor() {
        assertEquals(29, fitPassageTextSize { it.fontSize <= 29 }.fontSize)
        assertEquals(12, fitPassageTextSize { false }.fontSize)
        assertEquals(40, fitPassageTextSize { true }.fontSize)
    }

    @Test fun automaticTextOverPicturesUsesStrictlyLessThanHalfTheImageHeight() {
        assertEquals(299, passageViewportHeight(600, limitToHalf = true))
        assertEquals(300, passageViewportHeight(601, limitToHalf = true))
        assertEquals(0, passageViewportHeight(0, limitToHalf = true))
    }

    @Test fun plainTextAndManualSizesKeepTheFullViewport() {
        assertEquals(600, passageViewportHeight(600, limitToHalf = false))
    }
}

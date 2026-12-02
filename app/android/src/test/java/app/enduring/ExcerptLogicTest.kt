package app.enduring

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExcerptLogicTest {
    @Test fun themeSelectionRemembersAPaletteForEachMode() {
        val selection = ThemeSelection.fromPreferences(null, null, null)
            .withTheme(EnduringPalette.Sage)
            .withTheme(EnduringPalette.Cobalt)
        assertEquals(EnduringPalette.Sage, selection.light)
        assertEquals(EnduringPalette.Cobalt, selection.dark)
        assertEquals(EnduringPalette.Cobalt, selection.palette(systemDark = false))
        val automatic = selection.withTheme(EnduringPalette.System)
        assertEquals(EnduringPalette.Sage, automatic.palette(systemDark = false))
        assertEquals(EnduringPalette.Cobalt, automatic.palette(systemDark = true))
    }

    @Test fun existingSageAndInkPreferencesSurviveTheThemeUpdate() {
        val sage = ThemeSelection.fromPreferences("Sage", null, null)
        assertEquals(EnduringPalette.Sage, sage.palette(systemDark = true))
        assertEquals(EnduringPalette.Sage, sage.light)
        assertEquals(EnduringPalette.Ink, sage.dark)
        val ink = ThemeSelection.fromPreferences("Ink", null, null)
        assertEquals(EnduringPalette.Ink, ink.palette(systemDark = false))
        assertEquals(EnduringPalette.Paper, ink.light)
    }

    @Test fun recurringDateResolvesToNextLeapYearWhenNecessary() {
        assertEquals(LocalDate.of(2028, 2, 29), dateForExcerpt(2, 29, 2026))
        assertEquals(LocalDate.of(2026, 12, 31), dateForExcerpt(12, 31, 2026))
    }

    @Test fun queryTreatsFtsOperatorsAsTextAndHandlesPunctuation() {
        assertEquals("\"compassion*\" \"or*\" \"peace*\"", keywordQuery("compassion OR (peace*)"))
        assertEquals("", keywordQuery(" ; * "))
    }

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

    @Test fun imageBackdropMaskKeepsTextReadableInEachTheme() {
        for (theme in EnduringPalette.entries.filterNot { it == EnduringPalette.System }) {
            val colors = excerptBackdropColors(theme)
            val expectedMask = if (theme.isDark) Color.White else Color.Black
            assertEquals(expectedMask, colors.mask.copy(alpha = 1f))
            assertEquals(if (theme.isDark) Color.Black else Color.White, colors.text)
            assertTrue(colors.mask.alpha > 0f && colors.mask.alpha < 1f)
            for (imageColor in listOf(Color.Black, Color.White)) {
                val background = colors.mask.compositeOver(imageColor).luminance()
                val foreground = colors.text.luminance()
                val contrast = (maxOf(background, foreground) + 0.05f) /
                    (minOf(background, foreground) + 0.05f)
                assertTrue("$theme contrast over $imageColor: $contrast", contrast >= 4.5f)
            }
        }
    }
}

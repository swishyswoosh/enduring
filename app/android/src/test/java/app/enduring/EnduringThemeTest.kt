package app.enduring

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnduringThemeTest {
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

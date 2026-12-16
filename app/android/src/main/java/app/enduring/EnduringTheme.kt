package app.enduring

import android.view.Window
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

enum class EnduringPalette(val label: String, val isDark: Boolean = false) {
    System("Follow system"), Paper("Paper"), Sage("Sage"), Ink("Ink", true), Cobalt("Cobalt", true)
}

data class ThemeSelection(
    val active: EnduringPalette,
    val light: EnduringPalette,
    val dark: EnduringPalette,
) {
    fun palette(systemDark: Boolean): EnduringPalette = when {
        active != EnduringPalette.System -> active
        systemDark -> dark
        else -> light
    }

    fun withTheme(theme: EnduringPalette): ThemeSelection = when {
        theme == EnduringPalette.System -> copy(active = theme)
        theme.isDark -> copy(active = theme, dark = theme)
        else -> copy(active = theme, light = theme)
    }

    companion object {
        fun fromPreferences(active: String?, light: String?, dark: String?): ThemeSelection {
            val selection = EnduringPalette.entries.firstOrNull { it.name == active } ?: EnduringPalette.System
            val lightPalette = EnduringPalette.entries.firstOrNull {
                it.name == light && it != EnduringPalette.System && !it.isDark
            } ?: EnduringPalette.Paper
            val darkPalette = EnduringPalette.entries.firstOrNull { it.name == dark && it.isDark }
                ?: EnduringPalette.Ink
            return ThemeSelection(selection, lightPalette, darkPalette).withTheme(selection)
        }
    }
}

internal data class ExcerptBackdropColors(val mask: Color, val text: Color)

internal fun excerptBackdropColors(theme: EnduringPalette): ExcerptBackdropColors {
    val (mask, text) = if (theme.isDark) Color.White to Color.Black else Color.Black to Color.White
    return ExcerptBackdropColors(mask.copy(alpha = 0.56f), text)
}

fun themeColors(theme: EnduringPalette): ColorScheme = when (theme) {
    EnduringPalette.Cobalt -> darkColorScheme(
        primary = Color(0xFFA7C9FF), onPrimary = Color(0xFF102F60),
        background = Color(0xFF101C33), onBackground = Color(0xFFE5EEFF),
        surface = Color(0xFF101C33), onSurface = Color(0xFFE5EEFF),
        surfaceContainer = Color(0xFF192946), onSurfaceVariant = Color(0xFFC2D3F2),
        secondaryContainer = Color(0xFF294777), onSecondaryContainer = Color(0xFFE3EDFF),
        outline = Color(0xFF8BA2CA), outlineVariant = Color(0xFF42597E),
    )
    EnduringPalette.Ink -> darkColorScheme(
        primary = Color(0xFFE9C68A), onPrimary = Color(0xFF402A0B),
        background = Color(0xFF1B1918), onBackground = Color(0xFFF5E9D5),
        surface = Color(0xFF1B1918), onSurface = Color(0xFFF5E9D5),
        surfaceContainer = Color(0xFF272321), onSurfaceVariant = Color(0xFFDFD0BB),
        secondaryContainer = Color(0xFF523C22), onSecondaryContainer = Color(0xFFFFE5B6),
        outline = Color(0xFFAA947C), outlineVariant = Color(0xFF5B4C3D),
    )
    EnduringPalette.Sage -> lightColorScheme(
        primary = Color(0xFF405A39), onPrimary = Color.White,
        background = Color(0xFFE7EBDC), onBackground = Color(0xFF202F1D),
        surface = Color(0xFFE7EBDC), onSurface = Color(0xFF202F1D),
        surfaceContainer = Color(0xFFDCE4CE), onSurfaceVariant = Color(0xFF42503C),
        secondaryContainer = Color(0xFFCCDBBD), onSecondaryContainer = Color(0xFF23351B),
        outline = Color(0xFF67775E), outlineVariant = Color(0xFFA0AE94),
    )
    EnduringPalette.Paper, EnduringPalette.System -> lightColorScheme(
        primary = Color(0xFF85501E), onPrimary = Color.White,
        background = Color(0xFFFBF3E6), onBackground = Color(0xFF322016),
        surface = Color(0xFFFBF3E6), onSurface = Color(0xFF322016),
        surfaceContainer = Color(0xFFF3E7D4), onSurfaceVariant = Color(0xFF604A37),
        secondaryContainer = Color(0xFFF2DDBA), onSecondaryContainer = Color(0xFF492C11),
        outline = Color(0xFF80644D), outlineVariant = Color(0xFFC9AF96),
    )
}

private fun themeFontFamily(theme: EnduringPalette): FontFamily =
    if (theme == EnduringPalette.Sage) FontFamily.SansSerif else FontFamily.Serif

@Composable
fun passageTextStyle(theme: EnduringPalette, size: PassageTextSize): TextStyle =
    MaterialTheme.typography.bodyLarge.copy(
        fontFamily = themeFontFamily(theme),
    ).withPassageTextSize(size)

fun TextStyle.withPassageTextSize(size: PassageTextSize): TextStyle = copy(
    fontSize = size.fontSize.sp,
    lineHeight = (size.fontSize * 1.48).sp,
)

@Composable
fun EnduringTheme(theme: EnduringPalette, content: @Composable () -> Unit) {
    val face = themeFontFamily(theme)
    MaterialTheme(
        colorScheme = themeColors(theme),
        typography = Typography(
            headlineSmall = TextStyle(fontFamily = face, fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium),
            titleLarge = TextStyle(fontFamily = face, fontSize = 27.sp, lineHeight = 34.sp, fontWeight = FontWeight.Medium),
            titleMedium = TextStyle(fontFamily = face, fontSize = 19.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium),
        ),
        content = content,
    )
}

internal fun Window.applySystemBarIconAppearance(darkIcons: Boolean) {
    WindowCompat.getInsetsController(this, decorView).apply {
        isAppearanceLightStatusBars = darkIcons
        isAppearanceLightNavigationBars = darkIcons
    }
}

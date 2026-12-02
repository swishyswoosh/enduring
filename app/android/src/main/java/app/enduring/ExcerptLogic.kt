package app.enduring

import kotlin.jvm.JvmInline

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

@JvmInline
value class PassageTextSize private constructor(val fontSize: Int) {
    fun adjustBy(step: Int): PassageTextSize =
        PassageTextSize(fontSize + step.coerceIn(MIN - fontSize, MAX - fontSize))

    companion object {
        const val MIN = 12
        const val MAX = 40

        fun of(size: Int): PassageTextSize = PassageTextSize(size.coerceIn(MIN, MAX))

        fun fromPreference(value: String?): PassageTextSize? {
            val size = when (value) {
                "Small" -> 19
                "Standard" -> 23
                "Large" -> 27
                "ExtraLarge" -> 32
                else -> value?.toIntOrNull() ?: return null
            }
            return of(size)
        }
    }
}

fun fitPassageTextSize(fits: (PassageTextSize) -> Boolean): PassageTextSize {
    var low = PassageTextSize.MIN
    var high = PassageTextSize.MAX
    while (low < high) {
        val middle = (low + high + 1) / 2
        if (fits(PassageTextSize.of(middle))) {
            low = middle
        } else {
            high = middle - 1
        }
    }
    return PassageTextSize.of(low)
}

internal fun passageViewportHeight(panelHeight: Int, limitToHalf: Boolean): Int =
    if (limitToHalf) (panelHeight - 1).coerceAtLeast(0) / 2 else panelHeight

// Kotlin/Native uses the individual Unicode categories for letters, numbers, and marks.
private val keyword = Regex(
    """[\p{Lu}\p{Ll}\p{Lt}\p{Lm}\p{Lo}\p{Nd}\p{Nl}\p{No}\p{Mn}\p{Mc}\p{Me}]+""",
)

fun keywordQuery(input: String): String = keyword.findAll(input.take(512))
    .take(20)
    .joinToString(" ") { "\"" + it.value.lowercase() + "*\"" }

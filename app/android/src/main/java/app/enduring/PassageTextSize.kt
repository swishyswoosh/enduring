package app.enduring

import kotlin.jvm.JvmInline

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

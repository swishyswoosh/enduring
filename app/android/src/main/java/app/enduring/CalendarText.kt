package app.enduring

internal fun invalidCalendarCharacter(code: Int) =
    code in 0xD800..0xDFFF || code in 0x202A..0x202E || code in 0x2066..0x2069 ||
        Character.isISOControl(code) && code != 9 && code != 10 && code != 13

// Replace disallowed characters in the display copy. Preserve search highlight markers when requested.
internal fun String.safeDisplayText(highlighted: Boolean = false): String {
    var safe: StringBuilder? = null
    var index = 0
    while (index < length) {
        val code = codePointAt(index)
        val isHighlightMarker = highlighted && (code == SEARCH_HIGHLIGHT_START || code == SEARCH_HIGHLIGHT_END)
        if (invalidCalendarCharacter(code) && !isHighlightMarker) {
            if (safe == null) safe = StringBuilder(length).append(this, 0, index)
            safe.append('�')
        } else {
            safe?.appendCodePoint(code)
        }
        index += Character.charCount(code)
    }
    return safe?.toString() ?: this
}

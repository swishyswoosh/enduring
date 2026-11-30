package app.enduring

internal fun speechChunks(text: String, limit: Int): List<String> {
    require(limit >= 2) { "Speech input limit must fit a Unicode code point" }
    return buildList {
        var start = 0
        while (start < text.length) {
            var end = start + minOf(limit, text.length - start)
            if (end < text.length) {
                // Prefer a word break without starting a separate utterance for a few characters.
                val minimumBreak = start + limit / 2
                val breakAt = (end - 1 downTo minimumBreak).firstOrNull { text[it].isWhitespace() }
                if (breakAt != null) {
                    end = breakAt + 1
                } else if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) {
                    end--
                }
            }
            add(text.substring(start, end))
            start = end
        }
    }
}

package app.enduring

object CatalogRules {
    fun excerptYear(month: Int, day: Int, preferredYear: Int): Int {
        if (month != 2 || day != 29) return preferredYear
        return generateSequence(preferredYear) { it + 1 }.first {
            it % 4 == 0 && (it % 100 != 0 || it % 400 == 0)
        }
    }
}

data class SnippetPart(val text: String, val highlighted: Boolean)

fun snippetParts(text: String): List<SnippetPart> = buildList {
    var highlighted = false
    var start = 0
    text.forEachIndexed { index, character ->
        if (character == '\u0001' || character == '\u0002') {
            if (index > start) add(SnippetPart(text.substring(start, index), highlighted))
            highlighted = character == '\u0001'
            start = index + 1
        }
    }
    if (start < text.length) add(SnippetPart(text.substring(start), highlighted))
}

package app.enduring

internal const val MAX_SEARCH_INPUT_LENGTH = 512
internal const val SEARCH_HIGHLIGHT_START = 1
internal const val SEARCH_HIGHLIGHT_END = 2

// Include combining marks so accents written as separate code points stay in the search term.
private val keyword = Regex(
    """[\p{Lu}\p{Ll}\p{Lt}\p{Lm}\p{Lo}\p{Nd}\p{Nl}\p{No}\p{Mn}\p{Mc}\p{Me}]+""",
)

fun keywordQuery(input: String): String = keyword.findAll(input.take(MAX_SEARCH_INPUT_LENGTH))
    .take(20)
    .joinToString(" ") { "\"" + it.value.lowercase() + "*\"" }

data class SnippetPart(val text: String, val highlighted: Boolean)

fun snippetParts(text: String): List<SnippetPart> = buildList {
    var highlighted = false
    var start = 0
    text.forEachIndexed { index, character ->
        if (character.code == SEARCH_HIGHLIGHT_START || character.code == SEARCH_HIGHLIGHT_END) {
            if (index > start) add(SnippetPart(text.substring(start, index), highlighted))
            highlighted = character.code == SEARCH_HIGHLIGHT_START
            start = index + 1
        }
    }
    if (start < text.length) add(SnippetPart(text.substring(start), highlighted))
}

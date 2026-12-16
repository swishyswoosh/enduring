package app.enduring

internal enum class CitationFormat { Plain, Bold, Italic, BoldItalic, Code }

internal data class CitationPart(
    val text: String,
    val format: CitationFormat = CitationFormat.Plain,
    val url: String? = null,
)

private const val LINK_LABEL = """(?<label>[^\[\]\r\n]+)"""
private const val LINK_DESTINATION = """(?<destination><[^<>\s]+>|(?:[^()\s]++|\([^()\s]*+\))++)"""
private const val LINK_TITLE = """(?:[ \t]+(?:"[^"\r\n]*"|'[^'\r\n]*'|\([^()\r\n]*\)))?"""
private const val LINK_TOKEN = """(?<link>(?<image>!)?\[$LINK_LABEL\]\($LINK_DESTINATION$LINK_TITLE[ \t]*\))"""

// Parse inline formatting and links, keeping unsupported syntax as literal text.
// Markdown images render as citation labels.
private val citationToken = Regex(
    """(?<escape>\\[!"#$%&'()*+,\-./:;<=>?@\[\]\\^_`{|}~])""" +
        """|(?<code>`[^`\r\n]+`)""" +
        """|$LINK_TOKEN""" +
        """|(?<auto><(?<address>https?://[^<>\s]+)>)""" +
        """|(?<emphasis>(?<marks>\*{1,3}|(?<![\p{L}\p{N}])_{1,3})(?<emphasized>[^*_\r\n]+?)\k<marks>)""",
    RegexOption.IGNORE_CASE,
)

internal fun citationParts(markdown: String): List<CitationPart> = buildList {
    var previousEnd = 0
    for (match in citationToken.findAll(markdown)) {
        if (match.range.first > previousEnd) {
            add(CitationPart(markdown.substring(previousEnd, match.range.first)))
        }
        val groups = match.groups
        if (groups["link"] != null) {
            val label = groups["label"]!!.value
            val destination = groups["destination"]!!.value.removeSurrounding("<", ">")
            val url = if (groups["image"] == null) citationWebUrl(destination) else null
            citationParts(label).forEach { add(it.copy(url = url)) }
            previousEnd = match.range.last + 1
            continue
        }
        val part = when {
            groups["escape"] != null -> CitationPart(match.value.drop(1))
            groups["code"] != null -> CitationPart(match.value.drop(1).dropLast(1), CitationFormat.Code)
            groups["auto"] != null -> {
                val address = groups["address"]!!.value
                CitationPart(address, url = citationWebUrl(address))
            }
            else -> {
                val format = when (groups["marks"]!!.value.length) {
                    1 -> CitationFormat.Italic
                    2 -> CitationFormat.Bold
                    else -> CitationFormat.BoldItalic
                }
                CitationPart(groups["emphasized"]!!.value, format)
            }
        }
        add(part)
        previousEnd = match.range.last + 1
    }
    if (previousEnd < markdown.length) add(CitationPart(markdown.substring(previousEnd)))
}

private fun citationWebUrl(value: String): String? = try {
    requirePublicHost(requireHttpUrl(value, allowFragment = true)).toASCIIString()
} catch (_: CalendarInputException) {
    null
}

package app.enduring

import java.net.URI
import java.net.URISyntaxException

internal enum class CitationFormat { Plain, Bold, Italic, BoldItalic, Code }

internal data class CitationPart(
    val text: String,
    val format: CitationFormat = CitationFormat.Plain,
    val url: String? = null,
)

// Citations support inline Markdown. Everything outside this subset remains literal text.
private val citationToken = Regex(
    """(?<escape>\\[!"#$%&'()*+,\-./:;<=>?@\[\]\\^_`{|}~])""" +
        """|(?<code>`[^`\r\n]+`)""" +
        """|(?<link>(?<image>!)?\[(?<label>[^\[\]\r\n]+)\]\((?<destination><[^<>\s]+>|(?:[^()\s]++|\([^()\s]*+\))++)(?:[ \t]+(?:"[^"\r\n]*"|'[^'\r\n]*'|\([^()\r\n]*\)))?[ \t]*\))""" +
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

private fun citationWebUrl(value: String): String? {
    val uri = try {
        URI(value)
    } catch (_: URISyntaxException) {
        return null
    }
    if (uri.host.isNullOrBlank() || uri.rawUserInfo != null) return null
    return value.takeIf { uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true) }
}

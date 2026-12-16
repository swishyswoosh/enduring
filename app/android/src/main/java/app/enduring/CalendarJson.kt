package app.enduring

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import java.time.DateTimeException
import java.time.MonthDay

internal const val MAX_EXCERPT_CHARS = 32_768
internal const val MAX_CITATION_CHARS = 4096

internal fun invalidCalendarFeedFormat() = CalendarInputException(
    "Use a JSON array of entries or a JSON object with a version and entries.",
)

internal fun parseCalendarFeed(text: String): CalendarFeed = readJson(text, ::invalidCalendarFeedFormat) { parser ->
    if (parser.isExpectedStartArrayToken) {
        CalendarFeed(null, parser.entries())
    } else {
        var version: Long? = null
        var description: String? = null
        var entries: List<CalendarEntry>? = null
        parser.fields { name ->
            when (name) {
                "version" -> {
                    if (!parser.isExpectedNumberIntToken || parser.longValue <= 0) {
                        throw CalendarInputException("The calendar version must be a positive integer.")
                    }
                    version = parser.longValue
                }
                "description" -> {
                    if (parser.currentToken() != JsonToken.VALUE_STRING) {
                        throw CalendarInputException("The calendar description must be text.")
                    }
                    description = parser.text
                }
                "entries" -> entries = parser.entries()
                else -> parser.skipBoundedValue()
            }
        }
        CalendarFeed(version ?: invalidJsonStructure(), entries ?: invalidJsonStructure(), description)
    }
}

private fun JsonParser.entries(): List<CalendarEntry> {
    if (!isExpectedStartArrayToken) invalidJsonStructure()
    val dates = mutableSetOf<MonthDay>()
    val entries = mutableListOf<CalendarEntry>()
    while (nextToken() != JsonToken.END_ARRAY) {
        if (dates.size == 366) throw CalendarInputException("The calendar can have at most 366 entries.")
        val row = dates.size + 1
        var month = 0
        var day = 0
        var excerpt = ""
        var citation: String? = null
        var image: String? = null
        var blockedImage = false
        fields { name ->
            when (name) {
                "month", "day" -> {
                    if (!isExpectedNumberIntToken) throw CalendarInputException("The $name in entry $row must be an integer.")
                    if (name == "month") month = intValue else day = intValue
                }
                "excerpt" -> excerpt = fieldText(name, row, MAX_EXCERPT_CHARS)
                "citation" -> citation = fieldText(name, row, MAX_CITATION_CHARS)
                "image" -> {
                    image = readEntryImageUrl(row)
                    if (image == null) blockedImage = true
                }
                else -> throw CalendarInputException("Entry $row has an unrecognized field.")
            }
        }
        val date = try {
            MonthDay.of(month, day)
        } catch (_: DateTimeException) {
            throw CalendarInputException("Entry $row has an invalid month or day.")
        }
        if (!dates.add(date)) throw CalendarInputException("The calendar has more than one entry for $month/$day.")
        if (excerpt.isBlank()) {
            if (blockedImage || (image == null && !citation.isNullOrBlank())) continue
            if (image == null) throw CalendarInputException("Entry $row needs an excerpt or an image.")
            excerpt = ""
        }
        entries.add(CalendarEntry(month, day, excerpt, citation, image))
    }
    return entries
}

private fun JsonParser.readEntryImageUrl(row: Int): String? {
    val value = fieldText("image", row, MAX_URL_LENGTH)
    val url = try {
        requireHttpUrl(value)
    } catch (_: CalendarInputException) {
        throw CalendarInputException("The image in entry $row needs a public HTTP(S) URL.")
    }
    return try {
        requirePublicHost(url).toASCIIString()
    } catch (_: CalendarInputException) {
        null
    }
}

private fun JsonParser.fieldText(name: String, row: Int, limit: Int): String {
    if (currentToken() != JsonToken.VALUE_STRING) throw CalendarInputException("The $name in entry $row must be text.")
    val value = text
    if (value.codePointCount(0, value.length) > limit) {
        throw CalendarInputException("The $name in entry $row exceeds $limit characters.")
    }
    var index = 0
    while (index < value.length) {
        val code = value.codePointAt(index)
        if (invalidCalendarCharacter(code)) {
            throw CalendarInputException("The $name in entry $row contains an invalid character.")
        }
        index += Character.charCount(code)
    }
    return value
}

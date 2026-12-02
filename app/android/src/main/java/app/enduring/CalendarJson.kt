package app.enduring

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonFactoryBuilder
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.core.StreamReadFeature
import java.io.IOException
import java.time.DateTimeException
import java.time.MonthDay

internal const val MAX_EXCERPT_CHARS = 32_768
internal const val MAX_CITATION_CHARS = 4096
internal const val MAX_URL_LENGTH = 4096
internal const val MAX_FEED_BYTES = 2 * 1024 * 1024

private val json = JsonFactoryBuilder()
    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
    .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
    .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
    .streamReadConstraints(StreamReadConstraints.builder()
        .maxNestingDepth(12)
        .maxTokenCount(8192)
        .maxDocumentLength(MAX_FEED_BYTES.toLong())
        .maxNumberLength(20)
        .maxNameLength(128)
        .maxStringLength(2 * MAX_EXCERPT_CHARS)
        .build())
    .build()

private fun invalidFormat() = CalendarInputException(
    "Use a JSON array of entries or a JSON object with a version and entries.",
)

private inline fun <T> readJson(text: String, read: (JsonParser) -> T): T {
    if (text.length > MAX_FEED_BYTES) throw CalendarInputException("The calendar exceeds the 2 MB download limit.")
    try {
        json.createParser(text.removePrefix("\uFEFF")).use { parser ->
            parser.nextToken()
            val result = read(parser)
            if (parser.nextToken() != null) throw invalidFormat()
            return result
        }
    } catch (_: IOException) {
        // Parser errors can contain excerpts, calendar URLs or private query parameters.
        throw invalidFormat()
    }
}

private inline fun JsonParser.fields(read: (String) -> Unit) {
    if (currentToken() != JsonToken.START_OBJECT) throw invalidFormat()
    while (nextToken() == JsonToken.FIELD_NAME) {
        val name = currentName()
        nextToken()
        read(name)
    }
    if (currentToken() != JsonToken.END_OBJECT) throw invalidFormat()
}

// Jackson skips unrequested string contents lazily. Force the length limit even in extension metadata.
private fun JsonParser.skipBoundedValue() {
    var depth = 0
    do {
        when (currentToken()) {
            JsonToken.START_ARRAY, JsonToken.START_OBJECT -> depth++
            JsonToken.END_ARRAY, JsonToken.END_OBJECT -> depth--
            JsonToken.VALUE_STRING -> finishToken()
            else -> Unit
        }
        if (depth > 0 && nextToken() == null) throw invalidFormat()
    } while (depth > 0)
}

internal fun parseCalendarFeed(text: String): CalendarFeed = readJson(text) { parser ->
    if (parser.isExpectedStartArrayToken) {
        CalendarFeed(null, parser.entries())
    } else {
        var version: Long? = null
        var description: String? = null
        var entries: List<CalendarFeedEntry>? = null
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
        CalendarFeed(version ?: throw invalidFormat(), entries ?: throw invalidFormat(), description)
    }
}

private fun JsonParser.entries(): List<CalendarFeedEntry> {
    if (!isExpectedStartArrayToken) throw invalidFormat()
    val dates = mutableSetOf<MonthDay>()
    val entries = mutableListOf<CalendarFeedEntry>()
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
                    val value = fieldText(name, row, MAX_URL_LENGTH)
                    val url = try {
                        validateCalendarUrl(value)
                    } catch (_: CalendarInputException) {
                        throw CalendarInputException("The image in entry $row needs a public HTTP(S) URL.")
                    }
                    image = try {
                        requirePublicHost(url).toASCIIString()
                    } catch (_: CalendarInputException) {
                        blockedImage = true
                        null
                    }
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
        entries.add(CalendarFeedEntry(month, day, excerpt, citation, image))
    }
    return entries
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

internal fun matchesRepository(text: String, repositoryId: Long, ownerId: Long): Boolean = readJson(text) { parser ->
    var repositoryMatches = false
    var ownerMatches = false
    parser.fields { name ->
        when (name) {
            "id" -> repositoryMatches = parser.idMatches(repositoryId)
            "owner" -> parser.fields { field ->
                if (field == "id") ownerMatches = parser.idMatches(ownerId)
                else parser.skipBoundedValue()
            }
            else -> parser.skipBoundedValue()
        }
    }
    repositoryMatches && ownerMatches
}

private fun JsonParser.idMatches(expected: Long): Boolean {
    if (!isExpectedNumberIntToken) throw invalidFormat()
    return longValue == expected
}

private fun invalidCalendarCharacter(code: Int) =
    code in 0xD800..0xDFFF || code in 0x202A..0x202E || code in 0x2066..0x2069 ||
        Character.isISOControl(code) && code != 9 && code != 10 && code != 13

// Previously saved text can predate the import limits. Preserve its original bytes in the database.
internal fun String.safeDisplayText(highlighted: Boolean = false): String {
    var safe: StringBuilder? = null
    var index = 0
    while (index < length) {
        val code = codePointAt(index)
        if (invalidCalendarCharacter(code) && !(highlighted && code in 1..2)) {
            if (safe == null) safe = StringBuilder(length).append(this, 0, index)
            safe.append('�')
        } else {
            safe?.appendCodePoint(code)
        }
        index += Character.charCount(code)
    }
    return safe?.toString() ?: this
}

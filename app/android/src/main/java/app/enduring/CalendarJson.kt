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
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val MAX_EXCERPT_CHARS = 32_768
internal const val MAX_CITATION_CHARS = 4096
internal const val MAX_CALENDAR_NAME_LENGTH = 120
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

private const val PUBLISHED_CALENDARS = "data/calendars/"
private const val RAW_ENDURING_REPOSITORY = "https://raw.githubusercontent.com/swishyswoosh/enduring/"
private const val RAW_CATALOG_REPOSITORY = "https://raw.githubusercontent.com/$ENDURING_CATALOG_REPOSITORY_NAME/"
private const val RAW_ENDURING_MAIN = "${RAW_ENDURING_REPOSITORY}main/"
private const val RAW_CATALOG_MAIN = "${RAW_CATALOG_REPOSITORY}main/"
private const val MINDFULNESS_CALENDAR_PATH = "${PUBLISHED_CALENDARS}Mindfulness/Mindfulness.json"
internal const val MINDFULNESS_CALENDAR_URL = "$RAW_ENDURING_MAIN$MINDFULNESS_CALENDAR_PATH"
private val calendarNameBoundary = Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")

internal data class OfficialCalendar(val name: String, val url: String) {
    fun isSaved(calendars: List<SavedCalendar>): Boolean {
        val alias = when {
            url.startsWith(RAW_CATALOG_MAIN) ->
                "${RAW_CATALOG_REPOSITORY}refs/heads/main/" + url.removePrefix(RAW_CATALOG_MAIN)
            url.startsWith(RAW_ENDURING_MAIN) ->
                "${RAW_ENDURING_REPOSITORY}refs/heads/main/" + url.removePrefix(RAW_ENDURING_MAIN)
            else -> url
        }
        return calendars.any { it.url == url || it.url == alias }
    }
}

internal fun parseOfficialCalendarTree(text: String): List<OfficialCalendar> = readJson(text) { parser ->
    var complete = false
    var calendars: List<OfficialCalendar>? = null
    parser.fields { name ->
        when (name) {
            "truncated" -> complete = parser.currentToken() == JsonToken.VALUE_FALSE
            "tree" -> {
                if (!parser.isExpectedStartArrayToken) throw invalidFormat()
                val found = mutableListOf<OfficialCalendar>()
                while (parser.nextToken() != JsonToken.END_ARRAY) {
                    var path = ""
                    var type = ""
                    var mode = ""
                    parser.fields { field ->
                        val value = if (parser.currentToken() == JsonToken.VALUE_STRING) parser.text else {
                            parser.skipBoundedValue()
                            ""
                        }
                        when (field) {
                            "path" -> path = value
                            "type" -> type = value
                            "mode" -> mode = value
                        }
                    }
                    if (type == "blob" && (mode == "100644" || mode == "100755")) {
                        officialCalendar(path)?.let(found::add)
                    }
                }
                calendars = found
            }
            else -> parser.skipBoundedValue()
        }
    }
    if (!complete) throw CalendarInputException("The Enduring calendar list is incomplete.")
    (calendars ?: throw invalidFormat()).distinctBy { it.url }.sortedBy { it.name.lowercase() }
}

private fun officialCalendar(path: String): OfficialCalendar? {
    if (!path.startsWith(PUBLISHED_CALENDARS) || !path.endsWith(".json", ignoreCase = true)) return null
    val parts = path.split('/')
    if (parts.any { part ->
            part.isEmpty() || part.startsWith('.') || part.contains('\\') ||
                part.any(Char::isISOControl) || part.safeDisplayText() != part
        }) return null

    if (path == MINDFULNESS_CALENDAR_PATH) return OfficialCalendar("Mindfulness", MINDFULNESS_CALENDAR_URL)
    val urlBuilder = RAW_CATALOG_MAIN.toHttpUrl().newBuilder()
    parts.forEach(urlBuilder::addPathSegment)
    val url = urlBuilder.build().toString()
    if (url.length > MAX_URL_LENGTH) return null
    val stem = parts.last().dropLast(".json".length)
    val name = when (stem) {
        "AndIQuote", "PhoneHate" -> stem
        "nature-pic-otd" -> "Nature Pic of the Day"
        "ForTodayAndTomorrow" -> "For Today and Tomorrow"
        else -> stem.replace('-', ' ').replace('_', ' ').replace(calendarNameBoundary, " ")
            .trim().replaceFirstChar(Char::titlecase)
    }
    return name.takeIf(String::isNotBlank)?.let { OfficialCalendar(it, url) }
}

internal fun matchesRepository(
    text: String,
    repositoryId: Long,
    ownerId: Long,
    fullName: String,
): Boolean = readJson(text) { parser ->
    var repositoryMatches = false
    var ownerMatches = false
    var nameMatches = false
    parser.fields { name ->
        when (name) {
            "id" -> repositoryMatches = parser.idMatches(repositoryId)
            "full_name" -> {
                nameMatches = parser.currentToken() == JsonToken.VALUE_STRING && parser.text == fullName
                if (!nameMatches) parser.skipBoundedValue()
            }
            "owner" -> parser.fields { field ->
                if (field == "id") ownerMatches = parser.idMatches(ownerId)
                else parser.skipBoundedValue()
            }
            else -> parser.skipBoundedValue()
        }
    }
    repositoryMatches && ownerMatches && nameMatches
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

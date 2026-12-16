package app.enduring

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import java.io.IOException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

private const val ENDURING_CATALOG_REPOSITORY_NAME = "swishyswoosh/enduring-calendars"
private const val ENDURING_CATALOG_REPOSITORY_ID = 1486333407L
private const val ENDURING_OWNER_ID = 5091566L
private const val ENDURING_CATALOG_REPOSITORY = "https://api.github.com/repositories/$ENDURING_CATALOG_REPOSITORY_ID"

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

internal fun parseOfficialCalendarTree(text: String): List<OfficialCalendar> = readJson(text, ::invalidCalendarFeedFormat) { parser ->
    var complete = false
    var calendars: List<OfficialCalendar>? = null
    parser.fields { name ->
        when (name) {
            "truncated" -> complete = parser.currentToken() == JsonToken.VALUE_FALSE
            "tree" -> {
                if (!parser.isExpectedStartArrayToken) invalidJsonStructure()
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
    (calendars ?: invalidJsonStructure()).distinctBy { it.url }.sortedBy { it.name.lowercase() }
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
): Boolean = readJson(text, ::invalidCalendarFeedFormat) { parser ->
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
    if (!isExpectedNumberIntToken) invalidJsonStructure()
    return longValue == expected
}

internal suspend fun downloadOfficialCalendars(client: OkHttpClient = publicFeedClient): List<OfficialCalendar> {
    return try {
        withTimeoutOrNull(TOTAL_DOWNLOAD_MILLIS) {
            val repository = requestEnduringJson(client, ENDURING_CATALOG_REPOSITORY)
            if (!matchesRepository(repository, ENDURING_CATALOG_REPOSITORY_ID, ENDURING_OWNER_ID, ENDURING_CATALOG_REPOSITORY_NAME)) {
                throw CalendarInputException("Couldn’t verify the Enduring calendar repository.")
            }
            parseOfficialCalendarTree(
                requestEnduringJson(client, "$ENDURING_CATALOG_REPOSITORY/git/trees/main?recursive=1"),
            )
        } ?: throw CalendarInputException("The Enduring calendar list timed out.")
    } catch (_: IOException) {
        throw CalendarInputException("Couldn’t load Enduring calendars.")
    }
}

private suspend fun requestEnduringJson(client: OkHttpClient, url: String): String {
    val request = Request.Builder().url(url)
        .cacheControl(CacheControl.FORCE_NETWORK)
        .header("Accept", "application/vnd.github+json")
        .header("Accept-Encoding", "gzip")
        .build()
    return client.newCall(request).readResponse { response ->
        if (response.code != 200 || response.request.url != request.url) {
            throw CalendarInputException("Couldn’t load Enduring calendars.")
        }
        response.calendarText()
    }
}

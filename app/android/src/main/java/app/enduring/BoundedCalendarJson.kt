package app.enduring

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonFactoryBuilder
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.core.StreamReadFeature
import java.io.IOException

internal const val MAX_FEED_BYTES = 2 * 1024 * 1024

private val calendarJsonFactory = JsonFactoryBuilder()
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

private class InvalidJsonStructure : RuntimeException()

internal fun invalidJsonStructure(): Nothing = throw InvalidJsonStructure()

internal fun <T> readJson(
    text: String,
    invalidFormat: () -> CalendarInputException,
    read: (JsonParser) -> T,
): T {
    if (text.length > MAX_FEED_BYTES) throw CalendarInputException("The calendar exceeds the 2 MB download limit.")
    try {
        calendarJsonFactory.createParser(text.removePrefix("\uFEFF")).use { parser ->
            parser.nextToken()
            val result = read(parser)
            if (parser.nextToken() != null) invalidJsonStructure()
            return result
        }
    } catch (_: IOException) {
        // Parser errors can contain excerpts, calendar URLs or private query parameters.
        throw invalidFormat()
    } catch (_: InvalidJsonStructure) {
        throw invalidFormat()
    }
}

internal inline fun JsonParser.fields(read: (String) -> Unit) {
    if (currentToken() != JsonToken.START_OBJECT) invalidJsonStructure()
    while (nextToken() == JsonToken.FIELD_NAME) {
        val name = currentName()
        nextToken()
        read(name)
    }
    if (currentToken() != JsonToken.END_OBJECT) invalidJsonStructure()
}

// Force Jackson to read skipped strings so the length limit still applies.
internal fun JsonParser.skipBoundedValue() {
    var depth = 0
    do {
        when (currentToken()) {
            JsonToken.START_ARRAY, JsonToken.START_OBJECT -> depth++
            JsonToken.END_ARRAY, JsonToken.END_OBJECT -> depth--
            JsonToken.VALUE_STRING -> finishToken()
            else -> Unit
        }
        if (depth > 0 && nextToken() == null) invalidJsonStructure()
    } while (depth > 0)
}

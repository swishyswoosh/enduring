package app.enduring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarJsonTest {
    @Test fun sparseCalendarKeepsLeapDayAndMarkdownCitation() {
        val feed = """[{"month":2,"day":29,"excerpt":"A rare day.","citation":"[Source](https://example.test)"},
            {"month":1,"day":1,"excerpt":"A new day."}]"""
        val entries = parseCalendarFeed(feed).entries
        assertEquals(listOf(2 to 29, 1 to 1), entries.map { it.month to it.day })
        assertEquals("A rare day.", entries[0].body)
        assertEquals("[Source](https://example.test)", entries[0].citation)
        assertEquals(null, entries[1].citation)
    }

    @Test fun versionedCalendarAcceptsTheSameEntriesAsALegacyArray() {
        val entries = """[{"month":1,"day":1,"excerpt":"Pause.","citation":"**Source**"}]"""
        val legacy = parseCalendarFeed(entries)
        val versioned = parseCalendarFeed("""{"version":3,"entries":$entries}""")
        assertEquals(null, legacy.version)
        assertEquals(3L, versioned.version)
        assertEquals(legacy.entries, versioned.entries)
        assertEquals(null, legacy.description)
        assertEquals(null, versioned.description)
    }

    @Test fun retainsThePublisherDescription() {
        val feed = parseCalendarFeed(
            """{"version":1,"description":"A brief pause for every day.","entries":[
                {"month":1,"day":1,"excerpt":"Begin with one breath."}
            ]}""",
        )
        assertEquals("A brief pause for every day.", feed.description)
        assertEquals("Begin with one breath.", feed.entries.single().body)
    }

    @Test fun rejectsNonTextCalendarDescriptions() {
        for (description in listOf("42", "null", "[]", "{}")) {
            assertThrows(CalendarInputException::class.java) {
                parseCalendarFeed("""{"version":1,"description":$description,"entries":[]}""")
            }
        }
    }

    @Test fun rejectsInvalidRevisionNumbers() {
        for (version in listOf("0", "-1", "1.5", "\"1\"", "null", "9223372036854775808")) {
            assertThrows(CalendarInputException::class.java) {
                parseCalendarFeed("""{"version":$version,"entries":[]}""")
            }
        }
    }

    @Test fun acceptsPictureOnlyAndAnExcerptWithABackdrop() {
        val feed = """{"version":1,"entries":[
            {"month":1,"day":1,"image":"http://example.test/first.jpg?key=one%2Btwo"},
            {"month":1,"day":2,"excerpt":"A pause.","image":"https://example.test/backdrop.webp","citation":"**Source**"},
            {"month":1,"day":3,"excerpt":"An ordinary excerpt."}
        ]}"""
        val entries = parseCalendarFeed(feed).entries
        assertEquals("", entries[0].body)
        assertEquals("http://example.test/first.jpg?key=one%2Btwo", entries[0].imageUrl)
        assertEquals("A pause.", entries[1].body)
        assertEquals("https://example.test/backdrop.webp", entries[1].imageUrl)
        assertEquals("**Source**", entries[1].citation)
        assertEquals(null, entries[2].imageUrl)
    }

    @Test fun skipsCitationOnlyDaysAndKeepsTheRestOfTheCalendar() {
        val entries = """[
            {"month":12,"day":1,"excerpt":"Before the gap."},
            {"month":12,"day":2,"citation":"[Source](https://example.test/book)"},
            {"month":12,"day":3,"image":"https://example.test/picture.jpg","citation":"Photo credit."},
            {"month":12,"day":4,"excerpt":"   ","citation":"Another source."}
        ]"""
        for (feed in listOf(entries, """{"version":2,"entries":$entries}""")) {
            val imported = parseCalendarFeed(feed).entries
            assertEquals(listOf(1, 3), imported.map { it.day })
            assertEquals("Before the gap.", imported[0].body)
            assertEquals("https://example.test/picture.jpg", imported[1].imageUrl)
            assertEquals("Photo credit.", imported[1].citation)
        }
    }

    @Test fun skippedCitationStillCountsForDateValidation() {
        val feed = """[{"month":12,"day":1,"citation":"Source."},
            {"month":12,"day":1,"excerpt":"Repeated date."}]"""
        val error = assertThrows(CalendarInputException::class.java) { parseCalendarFeed(feed) }
        assertTrue(error.message.orEmpty().contains("more than one entry for 12/1"))
    }

    @Test fun rejectsEntriesWithoutContentAndInvalidImageUrls() {
        listOf(
            """{"month":1,"day":1,"citation":"   "}""",
            """{"month":1,"day":1,"image":true}""",
            """{"month":1,"day":1,"image":"ftp://example.test/private-image"}""",
            """{"month":1,"day":1,"image":"https://user:private-image@example.test/a","excerpt":"A pause."}""",
            """{"month":1,"day":1,"image":"/a.jpg"}""",
            """{"month":1,"day":1,"image":"https://example.test/a.jpg","excerpt":true}""",
        ).forEach { entry ->
            val error = assertThrows(CalendarInputException::class.java) { parseCalendarFeed("[$entry]") }
            assertFalse(error.message.orEmpty().contains("private-image"))
        }
    }

    @Test fun rejectsInvalidEntryTypesAndDates() {
        val invalidEntries = listOf(
            """{"month":"2","day":29,"excerpt":"A day."}""",
            """{"month":2.0,"day":29,"excerpt":"A day."}""",
            """{"month":2,"day":30,"excerpt":"A day."}""",
            """{"month":4,"day":31,"excerpt":"A day."}""",
            """{"month":2,"day":29,"excerpt":"   "}""",
            """{"month":2,"day":29,"excerpt":true}""",
            """{"month":2,"day":29,"excerpt":"A day.","citation":2}""",
            """{month:2,"day":29,"excerpt":"A day."}""",
        )
        invalidEntries.forEach { entry ->
            assertThrows(entry, CalendarInputException::class.java) { parseCalendarFeed("[$entry]") }
        }
    }

    @Test fun reportsDuplicateDateWithoutDisplayingPrivateExcerpt() {
        val duplicate = """[{"month":2,"day":29,"excerpt":"private marker"},
            {"month":2,"day":29,"excerpt":"Second excerpt"}]"""
        val error = assertThrows(CalendarInputException::class.java) { parseCalendarFeed(duplicate) }
        assertTrue(error.message.orEmpty().contains("2/29"))
        assertFalse(error.message.orEmpty().contains("private marker"))
        assertEquals(null, error.cause)
    }

    @Test fun rejectsNonArrayMalformedAndTrailingDataWithoutLeakingInput() {
        listOf("{}", "[{private-marker}]", "[] private-marker",
            """[{"month":1,"day":1,"excerpt":"private-marker${'\n'}after"}]""").forEach { feed ->
            val error = assertThrows(CalendarInputException::class.java) { parseCalendarFeed(feed) }
            assertFalse(error.message.orEmpty().contains("private-marker"))
            assertEquals(null, error.cause)
        }
    }

    @Test fun keepsEscapedLineBreakAndQuoteInExcerpt() {
        val entries = parseCalendarFeed("""[{"month":1,"day":1,"excerpt":"First line.\n\"Second line.\""}]""").entries
        assertEquals("First line.\n\"Second line.\"", entries.single().body)
    }
}

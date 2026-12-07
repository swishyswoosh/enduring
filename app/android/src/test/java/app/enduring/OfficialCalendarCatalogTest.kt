package app.enduring

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialCalendarCatalogTest {
    @Test fun discoversPublishedCalendarsAndUsesTheirMainBranchUrls() {
        val calendars = parseOfficialCalendarTree(
            """{"truncated":false,"tree":[
                {"path":"data/calendars/PhoneHate/PhoneHate.json","type":"blob","mode":"100644"},
                {"path":"data/calendars/NaturePicOTD/nature-pic-otd.json","type":"blob","mode":"100644"},
                {"path":"data/calendars/ForTodayAndTomorrow/ForTodayAndTomorrow.json","type":"blob","mode":"100644"},
                {"path":"data/calendars/A New Calendar/A New Calendar.json","type":"blob","mode":"100644"},
                {"path":"data/calendars/AndIQuote/AndIQuote.json","type":"blob","mode":"100644"},
                {"path":"data/calendars/Mindfulness/Mindfulness.json","type":"blob","mode":"100644"},
                {"path":"elsewhere/Private.json","type":"blob","mode":"100644"},
                {"path":"data/calendars/../Outside.json","type":"blob","mode":"100644"},
                {"path":"data/calendars/Other/Symlink.json","type":"blob","mode":"120000"},
                {"path":"data/calendars/Other/Directory.json","type":"tree","mode":"040000"},
                {"path":"data/calendars/Other/README.md","type":"blob","mode":"100644"}
            ]}""",
        )
        assertEquals(
            listOf("A New Calendar", "AndIQuote", "For Today and Tomorrow", "Mindfulness", "Nature Pic of the Day", "PhoneHate"),
            calendars.map { it.name },
        )
        assertEquals(
            "https://raw.githubusercontent.com/swishyswoosh/enduring-calendars/main/data/calendars/A%20New%20Calendar/A%20New%20Calendar.json",
            calendars.first().url,
        )
    }

    @Test fun recognizesSavedFeedUrlsWithoutHidingFeedsThatMovedToAnotherRepository() {
        val calendars = parseOfficialCalendarTree(
            """{"truncated":false,"tree":[
                {"path":"data/calendars/Mindfulness/Mindfulness.json","type":"blob","mode":"100644"},
                {"path":"data/calendars/PhoneHate/PhoneHate.json","type":"blob","mode":"100644"}
            ]}""",
        )
        val mindfulness = calendars.first()
        val phoneHate = calendars.last()
        assertEquals(
            "https://raw.githubusercontent.com/swishyswoosh/enduring/main/data/calendars/Mindfulness/Mindfulness.json",
            mindfulness.url,
        )
        assertTrue(mindfulness.isSaved(listOf(SavedCalendar(DEFAULT_CALENDAR_ID, "My calendar", mindfulness.url))))
        assertFalse(mindfulness.isSaved(listOf(SavedCalendar(DEFAULT_CALENDAR_ID, "Mindfulness", "https://example.org/other.json"))))
        assertFalse(mindfulness.isSaved(listOf(SavedCalendar("custom", "Mindfulness", "https://example.org/other.json"))))
        val alias = phoneHate.url.replace("/main/", "/refs/heads/main/")
        val oldUrl = phoneHate.url.replace("/enduring-calendars/", "/enduring/")
        val oldAlias = oldUrl.replace("/main/", "/refs/heads/main/")
        for (url in listOf(phoneHate.url, alias)) {
            assertTrue(phoneHate.isSaved(listOf(SavedCalendar("custom", "Renamed", url))))
        }
        for (url in listOf(oldUrl, oldAlias)) {
            assertFalse(phoneHate.isSaved(listOf(SavedCalendar("custom", "Renamed", url))))
        }
        assertFalse(phoneHate.isSaved(listOf(SavedCalendar("custom", "PhoneHate", "https://example.org/other.json"))))
    }

    @Test fun aPartialGitHubTreeIsNotPresentedAsTheCompleteCatalog() {
        assertThrows(CalendarInputException::class.java) {
            parseOfficialCalendarTree("""{"truncated":true,"tree":[]}""")
        }
    }

    @Test fun loadsTheCatalogOnlyAfterVerifyingTheRepositoryIdentity() = runBlocking {
        val requests = mutableListOf<String>()
        val client = githubClient(
            ownerId = 5091566, repositoryName = "swishyswoosh/enduring-calendars",
            requests = requests,
        )

        assertEquals(listOf("Daily Wisdom"), downloadOfficialCalendars(client).map { it.name })
        assertEquals(listOf("/repositories/1486333407", "/repositories/1486333407/git/trees/main"), requests)
    }

    @Test fun aDifferentOwnerOrRepositoryNameCannotSupplyOfficialCalendars() {
        val untrusted = listOf(
            Triple(1486333407L, 1L, "swishyswoosh/enduring-calendars"),
            Triple(1486333407L, 5091566L, "swishyswoosh/enduring"),
            Triple(1478838228L, 5091566L, "swishyswoosh/enduring-calendars"),
        )
        for ((id, owner, name) in untrusted) {
            val requests = mutableListOf<String>()
            val client = githubClient(owner, name, requests, repositoryId = id)
            assertThrows(CalendarInputException::class.java) { runBlocking { downloadOfficialCalendars(client) } }
            assertEquals(listOf("/repositories/1486333407"), requests)
        }
    }

    private fun githubClient(
        ownerId: Long,
        repositoryName: String,
        requests: MutableList<String>,
        repositoryId: Long = 1486333407L,
    ): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("api.github.com", request.url.host)
            requests += request.url.encodedPath
            val body = when {
                request.url.encodedPath == "/repositories/1486333407" ->
                    """{"id":$repositoryId,"full_name":"$repositoryName","owner":{"id":$ownerId}}"""
                else -> {
                    assertEquals("1", request.url.queryParameter("recursive"))
                    """{"truncated":false,"tree":[{"path":"data/calendars/DailyWisdom/DailyWisdom.json","type":"blob","mode":"100644"}]}"""
                }
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody())
                .build()
        }.build()
}

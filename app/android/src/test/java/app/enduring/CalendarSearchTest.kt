package app.enduring

import androidx.paging.PagingSource
import androidx.paging.testing.asSnapshot
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CalendarSearchTest {
    @Test fun commonPrefixStartsWithOnePageOfHighlightedResults() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val store = ExcerptStore.open(context)
        try {
            val dao = store.calendars()
            insertResults(dao)
            val repo = CalendarRepository(context, store)
            val hits = repo.observeSearch("gar", null).asSnapshot()
            assertEquals(40, hits.size)
            assertEquals(listOf("a", "b"), hits.take(2).map { it.calendarId })
            assertTrue(hits.all { hit -> snippetParts(hit.excerpt).any {
                it.highlighted && it.text == "Garden"
            } })
            val all = repo.observeSearch("gar", null).asSnapshot { scrollTo(89) }
            assertEquals(90, all.map { it.id }.toSet().size)
            assertEquals(listOf("a", "b"), all.takeLast(2).map { it.calendarId })
            val filtered = repo.observeSearch("gar", "b").asSnapshot { scrollTo(44) }
            assertEquals(45, filtered.size)
            assertTrue(filtered.all { it.calendarId == "b" })
        } finally {
            store.close()
        }
    }

    @Test fun changingStoredExcerptsInvalidatesAnOpenSearch() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val store = ExcerptStore.open(context)
        try {
            val dao = store.calendars()
            insertResults(dao)
            val source = dao.search(keywordQuery("gar"), null)
            val first = source.load(PagingSource.LoadParams.Refresh(null, 40, false))
            assertTrue(first is PagingSource.LoadResult.Page)
            val invalidated = CompletableDeferred<Unit>()
            source.registerInvalidatedCallback { invalidated.complete(Unit) }
            dao.deleteExcerpts("a")
            withTimeout(3_000) { invalidated.await() }
            val repo = CalendarRepository(context, store)
            val refreshed = repo.observeSearch("gar", null).asSnapshot { scrollTo(44) }
            assertEquals(45, refreshed.size)
            assertTrue(refreshed.all { it.calendarId == "b" })
        } finally {
            store.close()
        }
    }

    private suspend fun insertResults(dao: CalendarDao) {
        for (id in listOf("b", "a")) {
            dao.insertCalendar(SavedCalendar(id, "Same name", "https://example.org/$id"))
            dao.insertExcerpts((1L..45L).map { day ->
                val date = LocalDate.of(2024, 1, 1).plusDays(day - 1)
                StoredExcerpt(calendarId = id, month = date.monthValue, day = date.dayOfMonth,
                    body = "Garden quote $day.", citation = null, imageUrl = null)
            })
        }
    }
}

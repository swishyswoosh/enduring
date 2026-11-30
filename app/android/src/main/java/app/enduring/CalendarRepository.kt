package app.enduring

import android.content.Context
import androidx.room.withTransaction
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val DEFAULT_CALENDAR_ID = "bundled"

class CalendarRepository private constructor(
    private val context: Context,
    private val store: ExcerptStore,
) {
    private val dao = store.calendars()
    private val preferences = EnduringPreferences(context)
    private val defaultCalendarLock = Mutex()
    // Serialize changes to the same calendar without holding a Room transaction during downloads.
    private val calendarLocks = Array(32) { Mutex() }
    private fun lockFor(id: String): Mutex = calendarLocks[Math.floorMod(id.hashCode(), calendarLocks.size)]

    fun observeCalendars(): Flow<List<SavedCalendar>> = dao.observeCalendars()

    // The app can ship a revised asset over an existing installation.
    private var bundledCalendarReady = false

    suspend fun ensureDefault() = lockFor(DEFAULT_CALENDAR_ID).withLock {
        if (bundledCalendarReady) return@withLock
        val saved = dao.calendar(DEFAULT_CALENDAR_ID)
        if (saved == null && dao.firstCalendar() != null) {
            // A replacement calendar remains after the user removes the bundled calendar.
            bundledCalendarReady = true
            return@withLock
        }
        val bundled = SavedCalendar(DEFAULT_CALENDAR_ID, "Daily Pause", url = null)
        val entries = withContext(Dispatchers.IO) {
            val text = context.assets.open("default-calendar.json").use { readCalendarText(it) }
            parseCalendarFeed(text).sortedWith(compareBy(CalendarFeedEntry::month, CalendarFeedEntry::day))
        }
        store.withTransaction {
            if (saved == null) {
                dao.insertCalendar(bundled)
                insertExcerpts(DEFAULT_CALENDAR_ID, entries)
            } else {
                if (saved != bundled) dao.updateCalendar(bundled)
                if (dao.calendarEntries(DEFAULT_CALENDAR_ID) != entries) {
                    replaceExcerpts(DEFAULT_CALENDAR_ID, entries)
                }
            }
        }
        bundledCalendarReady = true
    }

    suspend fun calendar(id: String): SavedCalendar? = dao.calendar(id)

    suspend fun firstCalendar(): SavedCalendar? = dao.firstCalendar()

    suspend fun selectCalendar(id: String): Boolean = defaultCalendarLock.withLock {
        if (dao.calendar(id) == null) return@withLock false
        withContext(Dispatchers.IO) { preferences.saveCalendarId(id) }
    }

    suspend fun addCalendar(name: String, url: String): SavedCalendar {
        val displayName = calendarName(name)
        val endpoint = validateCalendarUrl(url)
        val calendar = SavedCalendar(UUID.randomUUID().toString(), displayName, endpoint.toASCIIString())
        val entries = fetch(endpoint)
        store.withTransaction {
            dao.insertCalendar(calendar)
            insertExcerpts(calendar.id, entries)
        }
        notifyWidgets()
        return calendar
    }

    suspend fun updateCalendar(id: String, name: String, url: String): SavedCalendar {
        val displayName = calendarName(name)
        val endpoint = validateCalendarUrl(url)
        val saved = lockFor(id).withLock {
            val previous = editableCalendar(id)
            val updated = previous.copy(name = displayName, url = endpoint.toASCIIString())
            if (updated.url == previous.url) {
                if (updated.name != previous.name) dao.updateCalendar(updated)
            } else {
                val entries = fetch(endpoint)
                store.withTransaction {
                    dao.updateCalendar(updated)
                    replaceExcerpts(id, entries)
                }
            }
            updated
        }
        notifyWidgets()
        return saved
    }

    suspend fun refreshCalendar(id: String) {
        lockFor(id).withLock {
            val previous = editableCalendar(id)
            val entries = fetch(validateCalendarUrl(checkNotNull(previous.url)))
            store.withTransaction { replaceExcerpts(id, entries) }
        }
        notifyWidgets()
    }

    suspend fun deleteCalendar(id: String) {
        defaultCalendarLock.withLock {
            val defaultId = preferences.calendarId
            if (id == defaultId || dao.calendar(defaultId) == null) {
                throw CalendarInputException("Choose another default calendar before removing this one.")
            }
            lockFor(id).withLock { dao.deleteCalendar(id) }
        }
        notifyWidgets()
    }

    fun observeExcerpt(calendarId: String, month: Int, day: Int): Flow<Excerpt?> =
        dao.observeExcerpt(calendarId, month, day)

    fun observeSearch(terms: String, calendarId: String?): Flow<List<SearchHit>> {
        val query = keywordQuery(terms)
        return if (query.isEmpty()) flowOf(emptyList()) else dao.observeSearch(query, calendarId)
    }

    suspend fun forDate(calendarId: String, month: Int, day: Int): Excerpt? =
        dao.forDate(calendarId, month, day)

    internal suspend fun refreshRemoteCalendars() {
        for (id in dao.remoteIds()) {
            try {
                refreshCalendar(id)
            } catch (_: CalendarInputException) {
                // Leave the last valid data in place and continue with the other feeds.
            }
        }
    }

    private suspend fun editableCalendar(id: String): SavedCalendar {
        val calendar = dao.calendar(id) ?: throw CalendarInputException("This calendar no longer exists.")
        if (calendar.url == null) throw CalendarInputException("The bundled calendar has no feed URL.")
        return calendar
    }

    private fun calendarName(value: String): String = value.trim().takeIf { it.isNotEmpty() }
        ?: throw CalendarInputException("Enter a calendar name.")

    private suspend fun fetch(endpoint: URI): List<CalendarFeedEntry> =
        downloadCalendar(endpoint)

    private suspend fun replaceExcerpts(id: String, entries: List<CalendarFeedEntry>) {
        dao.deleteExcerpts(id)
        insertExcerpts(id, entries)
    }

    private suspend fun insertExcerpts(id: String, entries: List<CalendarFeedEntry>) {
        dao.insertExcerpts(entries.map { entry ->
            StoredExcerpt(calendarId = id, month = entry.month, day = entry.day, body = entry.body, citation = entry.citation)
        })
    }

    private suspend fun notifyWidgets() {
        try {
            refreshEnduringWidgets(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The calendar is already saved. Widgets can recover on the next redraw.
        }
    }

    companion object {
        @Volatile private var singleton: CalendarRepository? = null

        fun open(context: Context): CalendarRepository = singleton ?: synchronized(this) {
            singleton ?: CalendarRepository(context.applicationContext, ExcerptStore.open(context))
                .also { singleton = it }
        }
    }
}

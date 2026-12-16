package app.enduring

import android.content.Context
import android.net.ConnectivityManager
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import androidx.room.withTransaction
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

const val BUNDLED_CALENDAR_ID = "bundled"
internal const val MAX_CALENDAR_NAME_LENGTH = 120

class CalendarRepository internal constructor(
    private val context: Context,
    private val store: ExcerptStore,
    private val client: OkHttpClient = feedClient,
) {
    private val dao = store.calendars()
    private val preferences = EnduringPreferences(context)
    private val calendarSelectionLock = Mutex()
    // Use a fixed number of locks even as calendars are added and removed.
    private val calendarLocks = Array(32) { Mutex() }
    private fun lockFor(id: String): Mutex = calendarLocks[Math.floorMod(id.hashCode(), calendarLocks.size)]

    fun observeCalendars(): Flow<List<SavedCalendar>> = dao.observeCalendars()

    internal fun observeRefreshFailures(): Flow<List<CalendarRefreshFailure>> = dao.observeRefreshFailures()

    private var initialCalendarReady = false

    suspend fun seedBundledCalendarIfEmpty() = calendarSelectionLock.withLock {
        if (initialCalendarReady) return@withLock
        if (dao.firstCalendar() != null) {
            initialCalendarReady = true
            return@withLock
        }
        val endpoint = requireHttpUrl(MINDFULNESS_CALENDAR_URL)
        val initial = withContext(Dispatchers.IO) {
            val text = context.assets.open("default-calendar.json").use { readCalendarText(it) }
            CalendarFeedPayload(parseCalendarFeed(text), validators = null)
        }
        val bundled = SavedCalendar(BUNDLED_CALENDAR_ID, "Mindfulness", endpoint.toASCIIString())
        val seeded = store.withTransaction {
            if (dao.firstCalendar() != null) return@withTransaction false
            insertCalendarWithPayload(bundled, initial)
            true
        }
        initialCalendarReady = true
        if (seeded) CalendarRefreshJob.scheduleInitial(context)
    }

    suspend fun calendar(id: String): SavedCalendar? = dao.calendar(id)

    suspend fun firstCalendar(): SavedCalendar? = dao.firstCalendar()

    suspend fun selectCalendar(id: String): Boolean = calendarSelectionLock.withLock {
        if (dao.calendar(id) == null) return@withLock false
        withContext(Dispatchers.IO) { preferences.saveSelectedCalendarId(id) }
    }

    suspend fun addCalendar(name: String, url: String): SavedCalendar {
        val displayName = calendarName(name)
        val endpoint = requireHttpUrl(url)
        val check = downloadCalendar(endpoint, client = client)
        val downloaded = checkNotNull(check.payload)
        val calendar = SavedCalendar(UUID.randomUUID().toString(), displayName, endpoint.toASCIIString(), check.confirmedRoute.toStoredAddress())
        store.withTransaction {
            insertCalendarWithPayload(calendar, downloaded)
        }
        notifyWidgets()
        return calendar
    }

    suspend fun updateCalendar(id: String, name: String, url: String): SavedCalendar {
        val endpoint = requireHttpUrl(url)
        val saved = lockFor(id).withLock {
            val previous = dao.calendar(id) ?: throw CalendarInputException("This calendar no longer exists.")
            val displayName = if (name == previous.name) name else calendarName(name)
            val updated = previous.copy(name = displayName, url = endpoint.toASCIIString())
            val sameUrl = updated.url == previous.url
            val renamed = updated.name != previous.name
            val publicRename = renamed && savedCalendarRoute(endpoint, previous.savedRoute) == CalendarRoute.PublicOnly
            val verifiedPublic = previous.savedRoute == CalendarRoute.PublicOnly && dao.refreshFailure(id) == null
            if (sameUrl && (publicRename || verifiedPublic)) {
                if (renamed) dao.updateCalendar(updated)
                updated
            } else {
                val check = downloadCalendar(endpoint, client = client)
                val downloaded = checkNotNull(check.payload)
                val confirmed = updated.copy(privateOriginAddress = check.confirmedRoute.toStoredAddress())
                store.withTransaction {
                    dao.updateCalendar(confirmed)
                    applyFeed(id, downloaded, dao.feedState(id), sameUrl)
                    dao.clearRefreshFailure(id)
                }
                confirmed
            }
        }
        notifyWidgets()
        return saved
    }

    internal suspend fun refreshInitialCalendar() {
        val id = BUNDLED_CALENDAR_ID
        val lock = lockFor(id)
        val snapshot = lock.withLock {
            val calendar = dao.calendar(id)?.takeIf { it.url == MINDFULNESS_CALENDAR_URL } ?: return
            refreshSnapshot(calendar)
        }
        // Download outside the calendar lock so edits can proceed while the request runs.
        val result = requestRefresh(snapshot)
        val changed = lock.withLock {
            val current = dao.calendar(id) ?: return@withLock false
            if (current.url != snapshot.url || refreshSnapshot(current) != snapshot) return@withLock false
            applyRefresh(current, snapshot, result)
        }
        if (changed) notifyWidgets()
    }

    internal suspend fun refreshRemoteCalendars(skipInitial: Boolean = false) {
        for (id in dao.remoteIds()) {
            if (id == BUNDLED_CALENDAR_ID && (skipInitial || CalendarRefreshJob.initialPending(context))) continue
            try {
                refreshCalendar(id)
            } catch (_: CalendarInputException) {
                // Leave the last valid data in place and continue with the other feeds.
            }
        }
    }

    private suspend fun refreshCalendar(id: String) {
        val changed = lockFor(id).withLock {
            val calendar = dao.calendar(id) ?: throw CalendarInputException("This calendar no longer exists.")
            val snapshot = refreshSnapshot(calendar)
            applyRefresh(calendar, snapshot, requestRefresh(snapshot))
        }
        if (changed) notifyWidgets()
    }

    private suspend fun refreshSnapshot(calendar: SavedCalendar) = RefreshSnapshot(
        url = calendar.url ?: throw CalendarInputException("This calendar has no update URL."),
        route = calendar.savedRoute,
        previous = dao.feedState(calendar.id),
        failure = dao.refreshFailure(calendar.id),
    )

    private suspend fun requestRefresh(snapshot: RefreshSnapshot): Result<CalendarCheck> {
        val url = snapshot.url
        if (snapshot.failure?.blocksUpdates(url) == true) throw updatesPaused()
        if (!hasNetwork()) throw CalendarInputException("Connect to the internet to check for updates.")
        return try {
            val endpoint = requireHttpUrl(url)
            Result.success(downloadCalendar(
                endpoint, client = client, validators = snapshot.previous?.validators?.forRequest(),
                route = savedCalendarRoute(endpoint, snapshot.route),
            ))
        } catch (invalid: CalendarInputException) {
            Result.failure(invalid)
        }
    }

    private suspend fun applyRefresh(
        calendar: SavedCalendar,
        snapshot: RefreshSnapshot,
        result: Result<CalendarCheck>,
    ): Boolean {
        val id = calendar.id
        val check = result.getOrElse { invalid ->
            if (hasNetwork()) {
                val next = nextRefreshFailure(
                    id, calendarResourceKey(snapshot.url), snapshot.failure, System.currentTimeMillis(),
                )
                dao.saveRefreshFailure(next)
                if (next.isPaused) throw updatesPaused()
            }
            throw invalid
        }
        return store.withTransaction {
            val contentChanged = check.payload?.let { applyFeed(id, it, snapshot.previous) } ?: false
            if (calendar.savedRoute != check.confirmedRoute) {
                dao.updateCalendar(calendar.copy(privateOriginAddress = check.confirmedRoute.toStoredAddress()))
            }
            if (snapshot.failure != null) dao.clearRefreshFailure(id)
            contentChanged
        }
    }

    private data class RefreshSnapshot(
        val url: String,
        val route: CalendarRoute,
        val previous: CalendarFeedState?,
        val failure: CalendarRefreshFailure?,
    )

    internal suspend fun enableCalendarUpdates(id: String) = lockFor(id).withLock {
        val calendar = dao.calendar(id) ?: throw CalendarInputException("This calendar no longer exists.")
        if (dao.refreshFailure(id)?.blocksUpdates(calendar.url) == true) {
            dao.clearRefreshFailure(id)
        }
    }

    private fun hasNetwork(): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null

    private fun updatesPaused() = CalendarInputException("Updates paused after repeated failures.")

    suspend fun deleteCalendar(id: String) {
        calendarSelectionLock.withLock {
            val selectedId = preferences.selectedCalendarId
            if (id == selectedId || dao.calendar(selectedId) == null) {
                throw CalendarInputException("Select another calendar before removing this one.")
            }
            lockFor(id).withLock { dao.deleteCalendar(id) }
        }
        notifyWidgets()
    }

    fun observeExcerpt(calendarId: String, month: Int, day: Int): Flow<Excerpt?> =
        dao.observeExcerpt(calendarId, month, day).map { it?.forDisplay() }

    fun observeSearch(terms: String, calendarId: String?): Flow<PagingData<SearchHit>> {
        val query = keywordQuery(terms)
        if (query.isEmpty()) return flowOf(PagingData.empty())
        val config = PagingConfig(
            pageSize = 40,
            initialLoadSize = 40,
            prefetchDistance = 10,
            enablePlaceholders = false,
            maxSize = 120,
        )
        return Pager(config) { dao.search(query, calendarId) }.flow.map { page ->
            page.map { hit ->
                withContext(Dispatchers.Default) { hit.copy(excerpt = hit.excerpt.safeDisplayText(highlighted = true)) }
            }
        }
    }

    suspend fun forDate(calendarId: String, month: Int, day: Int): Excerpt? =
        dao.forDate(calendarId, month, day)?.forDisplay()

    private fun Excerpt.forDisplay() = copy(body = body.safeDisplayText(), citation = citation?.safeDisplayText())

    private fun calendarName(value: String): String {
        val name = value.trim()
        if (name.isEmpty()) throw CalendarInputException("Enter a calendar name.")
        if (name.length > MAX_CALENDAR_NAME_LENGTH) {
            throw CalendarInputException("Use a calendar name of $MAX_CALENDAR_NAME_LENGTH characters or fewer.")
        }
        return name
    }

    private suspend fun applyFeed(
        id: String,
        downloaded: CalendarFeedPayload,
        previous: CalendarFeedState?,
        sameUrl: Boolean = true,
    ): Boolean {
        val currentVersion = previous?.version
        val nextVersion = downloaded.feed.version
        if (sameUrl && currentVersion != null && (nextVersion == null || nextVersion < currentVersion)) return false

        val entries = downloaded.feed.entriesByDate()
        val changed = dao.calendarEntries(id) != entries
        if (sameUrl && currentVersion != null && nextVersion == currentVersion && changed) return false
        if (changed) replaceExcerpts(id, entries)
        saveFeedState(id, downloaded, previous)
        return changed
    }

    private suspend fun saveFeedState(id: String, downloaded: CalendarFeedPayload, previous: CalendarFeedState?) {
        val validators = downloaded.validators?.let { StoredFeedValidators(it.resourceKey, it.etag, it.lastModified) }
        val state = CalendarFeedState(id, downloaded.feed.version, validators)
        if (state.version == null && state.validators == null) {
            if (previous != null) dao.deleteFeedState(id)
        } else if (state != previous) {
            dao.saveFeedState(state)
        }
    }

    private suspend fun insertCalendarWithPayload(calendar: SavedCalendar, payload: CalendarFeedPayload) {
        dao.insertCalendar(calendar)
        insertExcerpts(calendar.id, payload.feed.entriesByDate())
        saveFeedState(calendar.id, payload, previous = null)
    }

    private suspend fun replaceExcerpts(id: String, entries: List<CalendarEntry>) {
        dao.deleteExcerpts(id)
        insertExcerpts(id, entries)
    }

    private suspend fun insertExcerpts(id: String, entries: List<CalendarEntry>) {
        dao.insertExcerpts(entries.map { entry ->
            StoredExcerpt(
                calendarId = id, month = entry.month, day = entry.day, body = entry.body,
                citation = entry.citation, imageUrl = entry.imageUrl,
            )
        })
    }

    private suspend fun notifyWidgets() {
        try {
            refreshEnduringWidgets(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The calendar change is already committed. Widgets can pick it up on their next redraw.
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

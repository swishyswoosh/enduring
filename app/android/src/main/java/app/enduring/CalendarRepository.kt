package app.enduring

import android.content.Context
import android.net.ConnectivityManager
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

const val DEFAULT_CALENDAR_ID = "bundled"

internal fun shouldInstallBundledFeed(assetVersion: Long?, downloaded: CalendarFeedState?): Boolean =
    downloaded == null || (assetVersion != null && assetVersion > (downloaded.version ?: 0))

class CalendarRepository internal constructor(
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

    internal fun observeRefreshFailures(): Flow<List<CalendarRefreshFailure>> = dao.observeRefreshFailures()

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
        val bundled = SavedCalendar(DEFAULT_CALENDAR_ID, "Mindfulness", url = null)
        val asset = withContext(Dispatchers.IO) {
            val text = context.assets.open("default-calendar.json").use { readCalendarText(it) }
            parseCalendarFeed(text)
        }
        store.withTransaction {
            if (saved == null) {
                dao.insertCalendar(bundled)
                insertExcerpts(DEFAULT_CALENDAR_ID, asset.entriesByDate())
            } else {
                if (saved != bundled) dao.updateCalendar(bundled)
                val downloaded = dao.feedState(DEFAULT_CALENDAR_ID)
                if (shouldInstallBundledFeed(asset.version, downloaded)) {
                    val entries = asset.entriesByDate()
                    if (dao.calendarEntries(DEFAULT_CALENDAR_ID) != entries) {
                        replaceExcerpts(DEFAULT_CALENDAR_ID, entries)
                    }
                    if (downloaded != null) dao.deleteFeedState(DEFAULT_CALENDAR_ID)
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
        val check = downloadCalendar(endpoint)
        val downloaded = checkNotNull(check.calendar)
        val calendar = SavedCalendar(UUID.randomUUID().toString(), displayName, endpoint.toASCIIString(), check.connectedPrivatePeer)
        store.withTransaction {
            dao.insertCalendar(calendar)
            insertExcerpts(calendar.id, downloaded.feed.entriesByDate())
            saveFeedState(calendar.id, downloaded, previous = null)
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
            val renamed = updated.name != previous.name
            val publicRename = renamed && savedOriginAddress(endpoint, previous.privateOriginAddress) == ""
            val verifiedPublic = previous.privateOriginAddress == "" && dao.refreshFailure(id) == null
            if (updated.url == previous.url && (publicRename || verifiedPublic)) {
                if (renamed) dao.updateCalendar(updated)
                updated
            } else {
                val check = downloadCalendar(endpoint)
                val downloaded = checkNotNull(check.calendar)
                val confirmed = updated.copy(privateOriginAddress = check.connectedPrivatePeer)
                store.withTransaction {
                    dao.updateCalendar(confirmed)
                    applyFeed(id, downloaded, dao.feedState(id))
                    dao.clearRefreshFailure(id)
                }
                confirmed
            }
        }
        notifyWidgets()
        return saved
    }

    private suspend fun refreshCalendar(id: String) {
        val changed = lockFor(id).withLock {
            val calendar = dao.calendar(id) ?: throw CalendarInputException("This calendar no longer exists.")
            val url = calendar.url
            val failure = dao.refreshFailure(id)
            if (failure?.blocksUpdates(url) == true) throw updatesPaused()
            if (!hasNetwork()) throw CalendarInputException("Connect to the internet to check for updates.")

            val previous = dao.feedState(id)
            val check = try {
                if (id == DEFAULT_CALENDAR_ID) {
                    downloadMindfulness(validators = previous?.validators)
                } else {
                    val endpoint = validateCalendarUrl(url ?: throw CalendarInputException("This calendar has no update URL."))
                    downloadCalendar(endpoint, validators = previous?.validators,
                        privatePeer = savedOriginAddress(endpoint, calendar.privateOriginAddress))
                }
            } catch (invalid: CalendarInputException) {
                if (url != null && hasNetwork()) {
                    val next = nextRefreshFailure(id, calendarResourceKey(url), failure, System.currentTimeMillis())
                    dao.saveRefreshFailure(next)
                    if (next.isPaused) throw updatesPaused()
                }
                throw invalid
            }

            store.withTransaction {
                val contentChanged = check.calendar?.let { applyFeed(id, it, previous) } ?: false
                if (url != null && calendar.privateOriginAddress != check.connectedPrivatePeer) {
                    dao.updateCalendar(calendar.copy(privateOriginAddress = check.connectedPrivatePeer))
                }
                if (failure != null) dao.clearRefreshFailure(id)
                contentChanged
            }
        }
        if (changed) notifyWidgets()
    }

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
        dao.observeExcerpt(calendarId, month, day).map { it?.forDisplay() }

    fun observeSearch(terms: String, calendarId: String?): Flow<List<SearchHit>> {
        val query = keywordQuery(terms)
        return if (query.isEmpty()) flowOf(emptyList()) else dao.observeSearch(query, calendarId).map { hits ->
            hits.map { it.copy(excerpt = it.excerpt.safeDisplayText(highlighted = true)) }
        }
    }

    suspend fun forDate(calendarId: String, month: Int, day: Int): Excerpt? =
        dao.forDate(calendarId, month, day)?.forDisplay()

    private fun Excerpt.forDisplay() = copy(body = body.safeDisplayText(), citation = citation?.safeDisplayText())

    internal suspend fun refreshRemoteCalendars() {
        val remoteIds = dao.remoteIds()
        val bundled = dao.calendar(DEFAULT_CALENDAR_ID)
        val ids = if (bundled != null) remoteIds + bundled.id else remoteIds
        for (id in ids) {
            try {
                refreshCalendar(id)
            } catch (_: CalendarInputException) {
                // Leave the last valid data in place and continue with the other feeds.
            }
        }
    }

    private suspend fun editableCalendar(id: String): SavedCalendar {
        val calendar = dao.calendar(id) ?: throw CalendarInputException("This calendar no longer exists.")
        if (calendar.url == null) throw CalendarInputException("The bundled calendar cannot be edited.")
        return calendar
    }

    private fun calendarName(value: String): String = value.trim().takeIf { it.isNotEmpty() }
        ?: throw CalendarInputException("Enter a calendar name.")

    private suspend fun applyFeed(
        id: String,
        downloaded: DownloadedCalendar,
        previous: CalendarFeedState?,
    ): Boolean {
        val entries = downloaded.feed.entriesByDate()
        val changed = dao.calendarEntries(id) != entries
        if (changed) replaceExcerpts(id, entries)
        saveFeedState(id, downloaded, previous)
        return changed
    }

    private suspend fun saveFeedState(id: String, downloaded: DownloadedCalendar, previous: CalendarFeedState?) {
        val state = CalendarFeedState(id, downloaded.feed.version, downloaded.validators)
        // Keep a marker for bundled downloads even when the server sends an unversioned array without validators.
        if (id != DEFAULT_CALENDAR_ID && state.version == null && state.validators == null) {
            if (previous != null) dao.deleteFeedState(id)
        } else if (state != previous) {
            dao.saveFeedState(state)
        }
    }

    private suspend fun replaceExcerpts(id: String, entries: List<CalendarFeedEntry>) {
        dao.deleteExcerpts(id)
        insertExcerpts(id, entries)
    }

    private suspend fun insertExcerpts(id: String, entries: List<CalendarFeedEntry>) {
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

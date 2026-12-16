package app.enduring

import android.content.Context
import androidx.paging.PagingSource
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Embedded
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "calendar")
data class SavedCalendar(
    @PrimaryKey val id: String,
    val name: String,
    val url: String?,
    val privateOriginAddress: String? = null,
) {
    override fun toString(): String = "SavedCalendar(id=$id)"
}

@Entity(
    tableName = "calendar_feed_state",
    foreignKeys = [ForeignKey(
        entity = SavedCalendar::class,
        parentColumns = ["id"],
        childColumns = ["calendarId"],
        onDelete = ForeignKey.CASCADE,
    )],
)
internal data class CalendarFeedState(
    @PrimaryKey val calendarId: String,
    val version: Long?,
    @Embedded val validators: StoredFeedValidators?,
)

internal data class StoredFeedValidators(
    @ColumnInfo(name = "resourceKey") val resourceKey: String,
    @ColumnInfo(name = "etag") val etag: String?,
    @ColumnInfo(name = "lastModified") val lastModified: String?,
) {
    fun forRequest() = CalendarValidators(resourceKey, etag, lastModified)
}

internal val SavedCalendar.savedRoute: CalendarRoute
    get() = when (val address = privateOriginAddress) {
        null -> CalendarRoute.VerifyPeer
        "" -> CalendarRoute.PublicOnly
        else -> CalendarRoute.SavedPeer(address)
    }

internal fun CalendarRoute.toStoredAddress(): String? = when (this) {
    CalendarRoute.VerifyPeer -> null
    CalendarRoute.PublicOnly -> ""
    is CalendarRoute.SavedPeer -> address
}

@Entity(
    tableName = "calendar_refresh_failure",
    foreignKeys = [ForeignKey(
        entity = SavedCalendar::class,
        parentColumns = ["id"],
        childColumns = ["calendarId"],
        onDelete = ForeignKey.CASCADE,
    )],
)
internal data class CalendarRefreshFailure(
    @PrimaryKey val calendarId: String,
    val endpointKey: String,
    val firstFailureAtMillis: Long,
    val isPaused: Boolean,
)

@Entity(
    tableName = "excerpt",
    foreignKeys = [ForeignKey(
        entity = SavedCalendar::class,
        parentColumns = ["id"],
        childColumns = ["calendarId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["calendarId", "month", "day"], unique = true)],
)
internal data class StoredExcerpt(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val calendarId: String,
    val month: Int,
    val day: Int,
    val body: String,
    val citation: String?,
    val imageUrl: String?,
)

data class Excerpt(val body: String, val citation: String?, val imageUrl: String? = null)

@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61, contentEntity = StoredExcerpt::class)
@Entity(tableName = "excerpt_search")
internal data class ExcerptIndex(val body: String)

data class SearchHit(
    val id: Long,
    val calendarId: String,
    val month: Int,
    val day: Int,
    val excerpt: String,
)

// Bound values inside SQLite so rows saved by older versions cannot exhaust a CursorWindow.
// Only a complete URL is usable. Truncating one could send the request to a different resource.
private const val DISPLAY_CONTENT = """
    substr(body, 1, $MAX_EXCERPT_CHARS) AS body,
    substr(citation, 1, $MAX_CITATION_CHARS) AS citation,
    CASE
        WHEN length(imageUrl) <= $MAX_URL_LENGTH AND instr(imageUrl, char(0)) = 0 THEN imageUrl
    END AS imageUrl
"""

// SQLite substr stops at NUL. Mark rows containing NUL and read one character past each limit
// so invalid legacy rows remain distinguishable from valid entries.
private const val COMPARISON_CONTENT = """
    CASE
        WHEN instr(body, char(0)) OR instr(citation, char(0)) OR instr(imageUrl, char(0)) THEN char(3)
        ELSE substr(body, 1, $MAX_EXCERPT_CHARS + 1)
    END AS body,
    substr(citation, 1, $MAX_CITATION_CHARS + 1) AS citation,
    substr(imageUrl, 1, $MAX_URL_LENGTH + 1) AS imageUrl
"""

@Dao
internal interface CalendarDao {
    @Query("SELECT * FROM calendar ORDER BY url IS NOT NULL, name COLLATE NOCASE, id")
    fun observeCalendars(): Flow<List<SavedCalendar>>

    @Query("SELECT * FROM calendar ORDER BY url IS NOT NULL, name COLLATE NOCASE, id LIMIT 1")
    suspend fun firstCalendar(): SavedCalendar?

    @Query("SELECT * FROM calendar WHERE id = :id")
    suspend fun calendar(id: String): SavedCalendar?

    @Query("SELECT month, day, $COMPARISON_CONTENT FROM excerpt WHERE calendarId = :calendarId ORDER BY month, day")
    suspend fun calendarEntries(calendarId: String): List<CalendarEntry>

    @Query("SELECT id FROM calendar WHERE url IS NOT NULL ORDER BY id")
    suspend fun remoteIds(): List<String>

    @Query("SELECT * FROM calendar_feed_state WHERE calendarId = :id")
    suspend fun feedState(id: String): CalendarFeedState?

    @Upsert
    suspend fun saveFeedState(state: CalendarFeedState)

    @Query("DELETE FROM calendar_feed_state WHERE calendarId = :id")
    suspend fun deleteFeedState(id: String)

    @Query("SELECT * FROM calendar_refresh_failure WHERE calendarId = :id")
    suspend fun refreshFailure(id: String): CalendarRefreshFailure?

    @Query("SELECT * FROM calendar_refresh_failure")
    fun observeRefreshFailures(): Flow<List<CalendarRefreshFailure>>

    @Upsert
    suspend fun saveRefreshFailure(failure: CalendarRefreshFailure)

    @Query("DELETE FROM calendar_refresh_failure WHERE calendarId = :id")
    suspend fun clearRefreshFailure(id: String)

    @Insert
    suspend fun insertCalendar(calendar: SavedCalendar)

    @Update
    suspend fun updateCalendar(calendar: SavedCalendar)

    @Query("DELETE FROM calendar WHERE id = :id")
    suspend fun deleteCalendar(id: String)

    @Insert
    suspend fun insertExcerpts(excerpts: List<StoredExcerpt>)

    @Query("DELETE FROM excerpt WHERE calendarId = :calendarId")
    suspend fun deleteExcerpts(calendarId: String)

    @Query("SELECT $DISPLAY_CONTENT FROM excerpt WHERE calendarId = :calendarId AND month = :month AND day = :day")
    fun observeExcerpt(calendarId: String, month: Int, day: Int): Flow<Excerpt?>

    @Query("SELECT $DISPLAY_CONTENT FROM excerpt WHERE calendarId = :calendarId AND month = :month AND day = :day")
    suspend fun forDate(calendarId: String, month: Int, day: Int): Excerpt?

    @Query("""
        SELECT excerpt.id, calendarId, month, day,
               CASE WHEN instr(excerpt.body, char($SEARCH_HIGHLIGHT_START)) OR instr(excerpt.body, char($SEARCH_HIGHLIGHT_END))
                    THEN replace(
                        replace(substr(excerpt.body, 1, 4096), char($SEARCH_HIGHLIGHT_START), '�'),
                        char($SEARCH_HIGHLIGHT_END), '�'
                    )
                    ELSE substr(
                        snippet(excerpt_search, char($SEARCH_HIGHLIGHT_START), char($SEARCH_HIGHLIGHT_END), '…', -1, 22),
                        1, 4096
                    )
               END AS excerpt
        FROM excerpt_search JOIN excerpt ON excerpt_search.rowid = excerpt.id
        JOIN calendar ON calendar.id = excerpt.calendarId
        WHERE excerpt_search MATCH :terms AND (:calendarId IS NULL OR excerpt.calendarId = :calendarId)
        ORDER BY month, day, calendar.url IS NOT NULL, calendar.name COLLATE NOCASE, calendar.id
    """)
    fun search(terms: String, calendarId: String?): PagingSource<Int, SearchHit>
}

@Database(
    entities = [
        SavedCalendar::class, StoredExcerpt::class, ExcerptIndex::class,
        CalendarFeedState::class, CalendarRefreshFailure::class,
    ],
    version = 7,
    exportSchema = false,
)
internal abstract class ExcerptStore : RoomDatabase() {
    abstract fun calendars(): CalendarDao

    companion object {
        fun open(context: Context): ExcerptStore = Room.databaseBuilder(
            context.applicationContext, ExcerptStore::class.java, "calendars.db",
        ).addExcerptMigrations().build()
    }
}

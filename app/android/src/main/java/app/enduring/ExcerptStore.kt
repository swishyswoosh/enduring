package app.enduring

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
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
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "calendar")
data class SavedCalendar(
    @PrimaryKey val id: String,
    val name: String,
    val url: String?,
) {
    override fun toString(): String = "SavedCalendar(id=$id)"
}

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
)

data class Excerpt(val body: String, val citation: String?)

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

@Dao
internal interface CalendarDao {
    @Query("SELECT * FROM calendar ORDER BY url IS NOT NULL, name COLLATE NOCASE, id")
    fun observeCalendars(): Flow<List<SavedCalendar>>

    @Query("SELECT * FROM calendar ORDER BY url IS NOT NULL, name COLLATE NOCASE, id LIMIT 1")
    suspend fun firstCalendar(): SavedCalendar?

    @Query("SELECT * FROM calendar WHERE id = :id")
    suspend fun calendar(id: String): SavedCalendar?

    @Query("SELECT month, day, body, citation FROM excerpt WHERE calendarId = :calendarId ORDER BY month, day")
    suspend fun calendarEntries(calendarId: String): List<CalendarFeedEntry>

    @Query("SELECT id FROM calendar WHERE url IS NOT NULL ORDER BY id")
    suspend fun remoteIds(): List<String>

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

    @Query("SELECT body, citation FROM excerpt WHERE calendarId = :calendarId AND month = :month AND day = :day")
    fun observeExcerpt(calendarId: String, month: Int, day: Int): Flow<Excerpt?>

    @Query("SELECT body, citation FROM excerpt WHERE calendarId = :calendarId AND month = :month AND day = :day")
    suspend fun forDate(calendarId: String, month: Int, day: Int): Excerpt?

    @Query("""
        SELECT excerpt.id, calendarId, month, day,
               snippet(excerpt_search, char(1), char(2), '…', -1, 22) AS excerpt
        FROM excerpt_search JOIN excerpt ON excerpt_search.rowid = excerpt.id
        JOIN calendar ON calendar.id = excerpt.calendarId
        WHERE excerpt_search MATCH :terms AND (:calendarId IS NULL OR excerpt.calendarId = :calendarId)
        ORDER BY month, day, calendar.url IS NOT NULL, calendar.name COLLATE NOCASE, calendar.id
    """)
    fun observeSearch(terms: String, calendarId: String?): Flow<List<SearchHit>>
}

@Database(entities = [SavedCalendar::class, StoredExcerpt::class, ExcerptIndex::class], version = 1, exportSchema = false)
internal abstract class ExcerptStore : RoomDatabase() {
    abstract fun calendars(): CalendarDao

    companion object {
        fun open(context: Context): ExcerptStore = Room.databaseBuilder(
            context.applicationContext, ExcerptStore::class.java, "calendars.db",
        ).build()
    }
}

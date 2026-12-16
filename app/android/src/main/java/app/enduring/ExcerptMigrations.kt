package app.enduring

import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal fun RoomDatabase.Builder<ExcerptStore>.addExcerptMigrations(): RoomDatabase.Builder<ExcerptStore> =
    addMigrations(
        migrateFeedState,
        migrateRefreshFailures,
        migrateFailureWindow,
        migrateImages,
        migrateOriginAddress,
        migrateMindfulnessUrl,
    )

private val migrateFeedState = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE calendar_feed_state (
                calendarId TEXT NOT NULL PRIMARY KEY,
                version INTEGER,
                resourceKey TEXT,
                etag TEXT,
                lastModified TEXT,
                FOREIGN KEY(calendarId) REFERENCES calendar(id) ON DELETE CASCADE
            )
        """.trimIndent())
    }
}

private val migrateRefreshFailures = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE calendar_refresh_failure (
                calendarId TEXT NOT NULL PRIMARY KEY,
                endpointKey TEXT NOT NULL,
                consecutiveFailures INTEGER NOT NULL,
                FOREIGN KEY(calendarId) REFERENCES calendar(id) ON DELETE CASCADE
            )
        """.trimIndent())
    }
}

private val migrateFailureWindow = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE calendar_refresh_failure RENAME TO old_refresh_failure")
        db.execSQL("""
            CREATE TABLE calendar_refresh_failure (
                calendarId TEXT NOT NULL PRIMARY KEY,
                endpointKey TEXT NOT NULL,
                firstFailureAtMillis INTEGER NOT NULL,
                isPaused INTEGER NOT NULL,
                FOREIGN KEY(calendarId) REFERENCES calendar(id) ON DELETE CASCADE
            )
        """.trimIndent())
        // Carry forward pauses from the old count-based rule. Its rows store an endpoint and a failure count.
        db.execSQL("""
            INSERT INTO calendar_refresh_failure (calendarId, endpointKey, firstFailureAtMillis, isPaused)
            SELECT calendarId, endpointKey, 0, 1 FROM old_refresh_failure
            WHERE consecutiveFailures >= 3 AND calendarId != '$BUNDLED_CALENDAR_ID'
        """.trimIndent())
        db.execSQL("DROP TABLE old_refresh_failure")
    }
}

private val migrateImages = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE excerpt ADD COLUMN imageUrl TEXT")
    }
}

private val migrateOriginAddress = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE calendar ADD COLUMN privateOriginAddress TEXT")
    }
}

private val migrateMindfulnessUrl = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "UPDATE calendar SET url = ? WHERE id = ? AND url IS NULL",
            arrayOf(MINDFULNESS_CALENDAR_URL, BUNDLED_CALENDAR_ID),
        )
    }
}

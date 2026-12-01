package app.enduring

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarRefreshFailureTest {
    private val url = "https://example.test/calendar.json?token=private"
    private val endpoint = calendarResourceKey(url)
    private val start = 1_700_000_000_000L
    private val cutoff = start + TimeUnit.DAYS.toMillis(30)

    @Test fun sourcePausesOnAFailedCheckAtOrAfterThirtyDays() {
        val first = nextRefreshFailure("saved", endpoint, null, start)
        val next = nextRefreshFailure("saved", endpoint, first, start + 1)
        val beforeCutoff = nextRefreshFailure("saved", endpoint, next, cutoff - 1)
        val paused = nextRefreshFailure("saved", endpoint, beforeCutoff, cutoff)

        assertEquals(start, beforeCutoff.firstFailureAtMillis)
        assertFalse(beforeCutoff.blocksUpdates(url))
        assertTrue(paused.blocksUpdates(url))
        assertEquals(paused, nextRefreshFailure("saved", endpoint, paused, cutoff + 1))
    }

    @Test fun aReplacementEndpointOrClearedFailureStartsANewWindow() {
        val first = nextRefreshFailure("saved", endpoint, null, start)
        val paused = nextRefreshFailure("saved", endpoint, first, cutoff)
        val replacement = "https://example.test/replacement.json"

        assertFalse(paused.blocksUpdates(replacement))
        assertFalse(paused.endpointKey.contains("private"))
        assertEquals(cutoff, nextRefreshFailure("saved", calendarResourceKey(replacement), paused, cutoff).firstFailureAtMillis)
        assertFalse(nextRefreshFailure("saved", endpoint, null, cutoff).blocksUpdates(url))
    }
}

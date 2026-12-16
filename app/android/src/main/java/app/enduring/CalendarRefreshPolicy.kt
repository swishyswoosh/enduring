package app.enduring

import java.util.concurrent.TimeUnit

private val calendarRefreshFailureWindowMillis = TimeUnit.DAYS.toMillis(30)

internal fun CalendarRefreshFailure.blocksUpdates(url: String?): Boolean =
    isPaused && url != null && endpointKey == calendarResourceKey(url)

internal fun nextRefreshFailure(
    id: String,
    endpointKey: String,
    previous: CalendarRefreshFailure?,
    failedAtMillis: Long,
): CalendarRefreshFailure {
    val matching = previous?.takeIf { it.endpointKey == endpointKey }
    if (matching?.isPaused == true) return matching

    val firstFailureAtMillis = matching?.firstFailureAtMillis ?: failedAtMillis
    return CalendarRefreshFailure(
        id, endpointKey, firstFailureAtMillis,
        isPaused = failedAtMillis - firstFailureAtMillis >= calendarRefreshFailureWindowMillis,
    )
}

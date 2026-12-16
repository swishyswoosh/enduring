package app.enduring

internal data class CalendarEntry(
    val month: Int,
    val day: Int,
    val body: String,
    val citation: String?,
    val imageUrl: String?,
)

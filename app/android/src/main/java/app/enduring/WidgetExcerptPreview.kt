package app.enduring

internal data class WidgetExcerptPreview(val text: String, val truncated: Boolean)

internal fun widgetExcerptPreview(text: String): WidgetExcerptPreview {
    // RemoteViews serializes the preview across Binder, potentially for multiple widget sizes.
    val limit = 32_000
    if (text.length <= limit) return WidgetExcerptPreview(text, truncated = false)
    val end = if (text[limit - 1].isHighSurrogate() && text[limit].isLowSurrogate()) limit - 1 else limit
    return WidgetExcerptPreview(text.substring(0, end), truncated = true)
}

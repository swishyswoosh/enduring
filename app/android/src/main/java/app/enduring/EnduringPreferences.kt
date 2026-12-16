package app.enduring

import android.content.Context

class EnduringPreferences(context: Context) {
    private val settings = context.applicationContext.getSharedPreferences("enduring", Context.MODE_PRIVATE)

    val selectedCalendarId: String
        get() = settings.getString("calendar_id", null) ?: BUNDLED_CALENDAR_ID

    fun saveSelectedCalendarId(id: String): Boolean {
        if (id == selectedCalendarId) return true
        val previous = selectedCalendarId
        if (settings.edit().putString("calendar_id", id).commit()) return true
        settings.edit().putString("calendar_id", previous).apply()
        return false
    }

    var themeSelection: ThemeSelection
        get() = ThemeSelection.fromPreferences(
            settings.getString("theme", null),
            settings.getString("light_theme", null),
            settings.getString("dark_theme", null),
        )
        set(value) {
            settings.edit()
                .putString("theme", value.active.name)
                .putString("light_theme", value.light.name)
                .putString("dark_theme", value.dark.name)
                .apply()
        }

    var passageTextSize: PassageTextSize?
        get() = PassageTextSize.fromPreference(settings.getString("passage_text_size", null))
        set(value) { settings.edit().putString("passage_text_size", value?.fontSize?.toString()).apply() }
}

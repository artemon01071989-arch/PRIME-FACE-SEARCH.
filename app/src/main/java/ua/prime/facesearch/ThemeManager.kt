package ua.prime.facesearch

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists user settings (theme, notifications, etc.) via SharedPreferences.
 *
 * Using SharedPreferences instead of DataStore for simplicity and testability.
 */
object ThemeManager {
    private const val PREFS_NAME = "prime_face_search_settings"
    private const val KEY_THEME = "selected_theme"
    private const val KEY_NOTIFICATIONS = "notifications_enabled"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getTheme(context: Context): AppTheme {
        val name = prefs(context).getString(KEY_THEME, AppTheme.EYE_OF_GOD.name)
        return AppTheme.fromName(name ?: AppTheme.EYE_OF_GOD.name)
    }

    fun setTheme(context: Context, theme: AppTheme) {
        prefs(context).edit().putString(KEY_THEME, theme.name).apply()
    }

    fun isNotificationsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOTIFICATIONS, true)

    fun setNotificationsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOTIFICATIONS, enabled).apply()
    }
}

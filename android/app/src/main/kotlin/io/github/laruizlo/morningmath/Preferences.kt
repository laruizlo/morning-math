package io.github.laruizlo.morningmath

import android.content.Context

/** The settings that only concern this phone. */
class Preferences(context: Context) {
    private val stored = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)

    var notify: Boolean
        get() = stored.getBoolean("notify", true)
        set(value) = stored.edit().putBoolean("notify", value).apply()

    var wifiOnly: Boolean
        get() = stored.getBoolean("wifi_only", false)
        set(value) = stored.edit().putBoolean("wifi_only", value).apply()

    var hoursBetweenChecks: Int
        get() = stored.getInt("hours_between_checks", 2)
        set(value) = stored.edit().putInt("hours_between_checks", value).apply()

    var daysKept: Int
        get() = stored.getInt("days_kept", MOST_DAYS)
        set(value) = stored.edit().putInt("days_kept", value).apply()

    companion object {
        val HOURS = listOf(1, 2, 6, 12, 24)

        /** GitHub allows 60 requests an hour without an account, and the first sync needs one for each day. */
        const val MOST_DAYS = 30
        val DAYS = listOf(7, 14, MOST_DAYS)
    }
}

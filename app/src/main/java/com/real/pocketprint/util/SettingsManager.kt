package com.real.pocketprint.util

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists app-level preferences such as Developer Mode in SharedPreferences.
 */
class SettingsManager(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("pocketprint_settings", Context.MODE_PRIVATE)
    private val _developerModeEnabled = MutableStateFlow(prefs.getBoolean(KEY_DEVELOPER_MODE, false))
    val developerModeEnabled: StateFlow<Boolean> = _developerModeEnabled.asStateFlow()

    private val _hasSeenWelcome = MutableStateFlow(prefs.getBoolean(KEY_HAS_SEEN_WELCOME, false))
    val hasSeenWelcome: StateFlow<Boolean> = _hasSeenWelcome.asStateFlow()

    fun setDeveloperModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEVELOPER_MODE, enabled).apply()
        _developerModeEnabled.value = enabled
    }

    fun setHasSeenWelcome(seen: Boolean) {
        prefs.edit().putBoolean(KEY_HAS_SEEN_WELCOME, seen).apply()
        _hasSeenWelcome.value = seen
    }

    private companion object {
        const val KEY_DEVELOPER_MODE = "developer_mode_enabled"
        const val KEY_HAS_SEEN_WELCOME = "has_seen_welcome"
    }
}

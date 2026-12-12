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

    fun setDeveloperModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEVELOPER_MODE, enabled).apply()
        _developerModeEnabled.value = enabled
    }

    private companion object {
        const val KEY_DEVELOPER_MODE = "developer_mode_enabled"
    }
}

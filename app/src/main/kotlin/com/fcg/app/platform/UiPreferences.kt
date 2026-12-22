package com.fcg.app.platform

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppTheme { SYSTEM, LIGHT, DARK }

enum class GridDensity { STANDARD, COMPACT }

enum class ReducedMotionMode { SYSTEM, REDUCED, FULL }

/**
 * UI-only preferences approved for P2.1 (SharedPreferences, no sensitive or backup data). Nothing
 * here is a source of truth for media, permissions, backup or authentication.
 */
data class UiPreferencesState(
    val onboardingCompleted: Boolean = false,
    val mediaPermissionRequested: Boolean = false,
    val theme: AppTheme = AppTheme.SYSTEM,
    val gridDensity: GridDensity = GridDensity.STANDARD,
    val reducedMotion: ReducedMotionMode = ReducedMotionMode.SYSTEM,
)

class UiPreferences(context: Context, name: String = PREFERENCES_NAME) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<UiPreferencesState> = _state.asStateFlow()

    @Synchronized
    fun setOnboardingCompleted(completed: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETED, completed).apply()
        _state.value = read()
    }

    @Synchronized
    fun setMediaPermissionRequested(requested: Boolean) {
        prefs.edit().putBoolean(KEY_MEDIA_PERMISSION_REQUESTED, requested).apply()
        _state.value = read()
    }

    @Synchronized
    fun setTheme(theme: AppTheme) {
        prefs.edit().putString(KEY_THEME, theme.name).apply()
        _state.value = read()
    }

    @Synchronized
    fun setGridDensity(density: GridDensity) {
        prefs.edit().putString(KEY_GRID_DENSITY, density.name).apply()
        _state.value = read()
    }

    @Synchronized
    fun setReducedMotion(mode: ReducedMotionMode) {
        prefs.edit().putString(KEY_REDUCED_MOTION, mode.name).apply()
        _state.value = read()
    }

    private fun read(): UiPreferencesState = UiPreferencesState(
        onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false),
        mediaPermissionRequested = prefs.getBoolean(KEY_MEDIA_PERMISSION_REQUESTED, false),
        theme = enumOrDefault(prefs.getString(KEY_THEME, null), AppTheme.SYSTEM),
        gridDensity = enumOrDefault(prefs.getString(KEY_GRID_DENSITY, null), GridDensity.STANDARD),
        reducedMotion = enumOrDefault(prefs.getString(KEY_REDUCED_MOTION, null), ReducedMotionMode.SYSTEM),
    )

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, fallback: T): T =
        raw?.let { value -> enumValues<T>().firstOrNull { it.name == value } } ?: fallback

    companion object {
        const val PREFERENCES_NAME = "fcg_ui_preferences"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        private const val KEY_MEDIA_PERMISSION_REQUESTED = "media_permission_requested"
        private const val KEY_THEME = "theme"
        private const val KEY_GRID_DENSITY = "grid_density"
        private const val KEY_REDUCED_MOTION = "reduced_motion"
    }
}

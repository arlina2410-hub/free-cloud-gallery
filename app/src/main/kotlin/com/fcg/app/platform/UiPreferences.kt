package com.fcg.app.platform

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppTheme { SYSTEM, LIGHT, DARK }

/**
 * Photo-wall column levels over [2, 3, 4, 5, 6] (P2.4 §5.6). [AUTO] resolves columns from the
 * window width. [STANDARD]/[COMPACT] are the retired P2.1 values kept only for one-time
 * migration; they never appear in new UI.
 */
enum class GridDensity {
    STANDARD,
    COMPACT,
    AUTO,
    LEVEL_2,
    LEVEL_3,
    LEVEL_4,
    LEVEL_5,
    LEVEL_6,
    ;

    companion object {
        val levels: List<GridDensity> = listOf(AUTO, LEVEL_2, LEVEL_3, LEVEL_4, LEVEL_5, LEVEL_6)

        /** Migration map from the retired P2.1 values: STANDARD → auto, COMPACT → one denser. */
        fun migratedFrom(raw: String?): GridDensity? = when (raw) {
            "STANDARD" -> AUTO
            "COMPACT" -> LEVEL_3
            else -> null
        }
    }
}

enum class ReducedMotionMode { SYSTEM, REDUCED, FULL }

/**
 * UI-only preferences (SharedPreferences; nothing here is a source of truth for media,
 * permissions, backup or authentication). P2.4 adds presentation-only appearance controls:
 * grid density level, AMOLED dark, dynamic colour opt-in and backup status on thumbnails.
 */
data class UiPreferencesState(
    val onboardingCompleted: Boolean = false,
    val mediaPermissionRequested: Boolean = false,
    val theme: AppTheme = AppTheme.SYSTEM,
    val gridDensity: GridDensity = GridDensity.AUTO,
    val reducedMotion: ReducedMotionMode = ReducedMotionMode.SYSTEM,
    val amoledDark: Boolean = false,
    val dynamicColor: Boolean = false,
    val showBackupStatusOnThumbnails: Boolean = true,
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

    @Synchronized
    fun setAmoledDark(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AMOLED_DARK, enabled).apply()
        _state.value = read()
    }

    @Synchronized
    fun setDynamicColor(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
        _state.value = read()
    }

    @Synchronized
    fun setShowBackupStatusOnThumbnails(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BACKUP_STATUS_THUMBNAILS, enabled).apply()
        _state.value = read()
    }

    private fun read(): UiPreferencesState {
        // One-time migration of the retired GridDensity values: STANDARD → auto,
        // COMPACT → one level denser. Onboarding/theme/reduced-motion values untouched.
        val rawDensity = prefs.getString(KEY_GRID_DENSITY, null)
        val density = when {
            rawDensity == null -> GridDensity.AUTO
            rawDensity == "STANDARD" || rawDensity == "COMPACT" -> {
                val migrated = GridDensity.migratedFrom(rawDensity) ?: GridDensity.AUTO
                prefs.edit().putString(KEY_GRID_DENSITY, migrated.name).apply()
                migrated
            }
            else -> enumOrDefault(rawDensity, GridDensity.AUTO)
        }
        return UiPreferencesState(
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false),
            mediaPermissionRequested = prefs.getBoolean(KEY_MEDIA_PERMISSION_REQUESTED, false),
            theme = enumOrDefault(prefs.getString(KEY_THEME, null), AppTheme.SYSTEM),
            gridDensity = density,
            reducedMotion = enumOrDefault(prefs.getString(KEY_REDUCED_MOTION, null), ReducedMotionMode.SYSTEM),
            amoledDark = prefs.getBoolean(KEY_AMOLED_DARK, false),
            dynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, false),
            showBackupStatusOnThumbnails = prefs.getBoolean(KEY_BACKUP_STATUS_THUMBNAILS, true),
        )
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, fallback: T): T =
        raw?.let { value -> enumValues<T>().firstOrNull { it.name == value } } ?: fallback

    companion object {
        const val PREFERENCES_NAME = "fcg_ui_preferences"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        private const val KEY_MEDIA_PERMISSION_REQUESTED = "media_permission_requested"
        private const val KEY_THEME = "theme"
        private const val KEY_GRID_DENSITY = "grid_density"
        private const val KEY_REDUCED_MOTION = "reduced_motion"
        private const val KEY_AMOLED_DARK = "amoled_dark"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val KEY_BACKUP_STATUS_THUMBNAILS = "backup_status_thumbnails"
    }
}

package com.fcg.app.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fcg.app.uniquePreferenceName
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UiPreferencesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun defaultsAreQuietArchivistSystemThemeAndStandardDensity() {
        val prefs = UiPreferences(context, uniquePreferenceName())
        val state = prefs.state.value
        assertThat(state.onboardingCompleted).isFalse()
        assertThat(state.mediaPermissionRequested).isFalse()
        assertThat(state.theme).isEqualTo(AppTheme.SYSTEM)
        assertThat(state.gridDensity).isEqualTo(GridDensity.STANDARD)
        assertThat(state.reducedMotion).isEqualTo(ReducedMotionMode.SYSTEM)
    }

    @Test
    fun allUiPreferencesPersistAcrossInstances() {
        val name = uniquePreferenceName()
        val prefs = UiPreferences(context, name)
        prefs.setOnboardingCompleted(true)
        prefs.setMediaPermissionRequested(true)
        prefs.setTheme(AppTheme.DARK)
        prefs.setGridDensity(GridDensity.COMPACT)
        prefs.setReducedMotion(ReducedMotionMode.REDUCED)

        val reopened = UiPreferences(context, name)
        val state = reopened.state.value
        assertThat(state.onboardingCompleted).isTrue()
        assertThat(state.mediaPermissionRequested).isTrue()
        assertThat(state.theme).isEqualTo(AppTheme.DARK)
        assertThat(state.gridDensity).isEqualTo(GridDensity.COMPACT)
        assertThat(state.reducedMotion).isEqualTo(ReducedMotionMode.REDUCED)
        assertThat(prefs.state.value).isEqualTo(state)
    }

    @Test
    fun unknownOrCorruptStoredValuesFallBackToDefaults() {
        val name = uniquePreferenceName()
        val raw = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        raw.edit()
            .putString("theme", "NOT_A_THEME")
            .putString("grid_density", "")
            .putString("reduced_motion", "bogus")
            .commit()
        val state = UiPreferences(context, name).state.value
        assertThat(state.theme).isEqualTo(AppTheme.SYSTEM)
        assertThat(state.gridDensity).isEqualTo(GridDensity.STANDARD)
        assertThat(state.reducedMotion).isEqualTo(ReducedMotionMode.SYSTEM)
    }
}

package com.fcg.app.ui.settings

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fcg.app.BuildConfig
import com.fcg.app.platform.AppTheme
import com.fcg.app.platform.GridDensity
import com.fcg.app.platform.ReducedMotionMode
import com.fcg.app.platform.UiPreferences
import com.fcg.app.platform.UiPreferencesState
import com.fcg.app.uniquePreferenceName
import com.fcg.app.ui.designsystem.FcgTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class SettingsScreenTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun displayPreferencesPersistThroughUiPreferences() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val name = uniquePreferenceName()
        val prefs = UiPreferences(context, name)
        rule.setContent {
            val state by prefs.state.collectAsState()
            FcgTheme(darkTheme = false) {
                SettingsScreen(
                    preferences = state,
                    onSetTheme = prefs::setTheme,
                    onSetGridDensity = prefs::setGridDensity,
                    onSetReducedMotion = prefs::setReducedMotion,
                )
            }
        }
        rule.onNodeWithText("Display & accessibility").performScrollTo().performClick()
        rule.onNodeWithText("Dark").performScrollTo().performClick()
        assertThat(prefs.state.value.theme).isEqualTo(AppTheme.DARK)
        rule.onNodeWithText("Light").performScrollTo().performClick()
        assertThat(prefs.state.value.theme).isEqualTo(AppTheme.LIGHT)

        rule.onNodeWithText("Compact").performScrollTo().performClick()
        assertThat(prefs.state.value.gridDensity).isEqualTo(GridDensity.COMPACT)
        rule.onNodeWithText("Standard").performScrollTo().performClick()
        assertThat(prefs.state.value.gridDensity).isEqualTo(GridDensity.STANDARD)

        rule.onNodeWithText("Reduced").performScrollTo().performClick()
        assertThat(prefs.state.value.reducedMotion).isEqualTo(ReducedMotionMode.REDUCED)
        rule.onNodeWithText("Full").performScrollTo().performClick()
        assertThat(prefs.state.value.reducedMotion).isEqualTo(ReducedMotionMode.FULL)

        // Reopening the same preferences file proves the choices are persisted, not just in memory.
        val reopened = UiPreferences(context, name)
        assertThat(reopened.state.value.theme).isEqualTo(AppTheme.LIGHT)
        assertThat(reopened.state.value.gridDensity).isEqualTo(GridDensity.STANDARD)
        assertThat(reopened.state.value.reducedMotion).isEqualTo(ReducedMotionMode.FULL)
    }

    @Test
    fun helpTransparencyIsTruthfulAndHasNoProhibitedClaimsOrUnsupportedControls() {
        rule.setContent {
            FcgTheme(darkTheme = false) {
                SettingsScreen(
                    preferences = UiPreferencesState(),
                    onSetTheme = {},
                    onSetGridDensity = {},
                    onSetReducedMotion = {},
                )
            }
        }
        rule.onNodeWithText("Help & transparency").performClick()
        rule.onNodeWithText("Local Gallery first").assertExists()
        rule.onNodeWithText("Telegram backup is optional").assertExists()
        val combined = allText(rule).joinToString("\n").lowercase()
        assertThat(combined).doesNotContain("unlimited")
        assertThat(combined).doesNotContain("end-to-end")
        assertThat(combined).doesNotContain("encrypted")
        assertThat(combined).doesNotContain("military-grade")
        assertThat(combined).contains("no ads, analytics or telemetry")
        assertThat(combined).contains("any telegram backup is unaffected")
        assertThat(combined).contains("this build does not include telegram sign-in")
        assertThat(combined).contains("version ${BuildConfig.VERSION_NAME.lowercase()}")

        // Unsupported features are absent, never disabled or fake controls.
        rule.onNodeWithText("Sign in").assertDoesNotExist()
        rule.onNodeWithText("Connect Telegram").assertDoesNotExist()
        rule.onNodeWithText("Edit").assertDoesNotExist()
        rule.onNodeWithText("Backup now").assertDoesNotExist()
    }

    private fun allText(rule: ComposeContentTestRule): List<String> {
        val result = ArrayList<String>()
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
            .fetchSemanticsNodes().forEach { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.forEach { result += it.text }
            }
        return result
    }
}

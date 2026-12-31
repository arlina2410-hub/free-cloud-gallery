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
import com.fcg.app.ui.backup.BackupRoute
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.data.CacheUsage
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
    fun backupLinksOpenRealBackupRoutesAndCacheControlsCallCallbacks() {
        val opened = mutableListOf<BackupRoute>()
        var refreshCalls = 0
        var clearCalls = 0
        rule.setContent {
            FcgTheme(darkTheme = false) {
                SettingsScreen(
                    preferences = UiPreferencesState(),
                    onSetTheme = {},
                    onSetGridDensity = {},
                    onSetReducedMotion = {},
                    onOpenBackupRoute = { opened += it },
                    cacheUsage = CacheUsage(
                        totalBytes = 5L * 1024L * 1024L,
                        maxBytes = 512L * 1024L * 1024L,
                        entryCount = 2,
                    ),
                    onClearCache = { clearCalls++ },
                    onRefreshCache = { refreshCalls++ },
                )
            }
        }
        val expected = linkedMapOf(
            "Connection & account" to BackupRoute.CONNECTION,
            "Backup destinations" to BackupRoute.DESTINATIONS,
            "Backup rules" to BackupRoute.RULES,
            "Queue & status" to BackupRoute.QUEUE,
            "Backup Gallery" to BackupRoute.GALLERY,
            "Recovery & remote deletion" to BackupRoute.RECOVERY,
        )
        for ((label, route) in expected) {
            rule.onNodeWithText(label).performScrollTo().performClick()
            assertThat(opened.last()).isEqualTo(route)
        }
        assertThat(opened).containsExactlyElementsIn(expected.values).inOrder()

        rule.onNodeWithText("Remote viewing cache").performScrollTo().assertExists()
        rule.onNodeWithText("5.00 MB used of 512 MB · 2 cached item(s)").performScrollTo().assertExists()
        rule.onNodeWithText(
            "Bound app-private cache for originals you explicitly request in the remote viewer. Clearing it never deletes Telegram backups, local media, hidden state or restored files.",
        ).performScrollTo().assertExists()
        rule.onNodeWithText("Refresh usage").performScrollTo().performClick()
        rule.onNodeWithText("Clear app cache").performScrollTo().performClick()
        assertThat(refreshCalls).isEqualTo(1)
        assertThat(clearCalls).isEqualTo(1)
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
        rule.onNodeWithText("Help & transparency").performScrollTo().performClick()
        rule.onNodeWithText("Local Gallery first").assertExists()
        rule.onNodeWithText("Telegram backup is optional").assertExists()
        rule.onNodeWithText("Separate copies, separate actions").assertExists()
        rule.onNodeWithText("How backup status is shown").assertExists()
        rule.onNodeWithText("Backup Gallery protection and cache").assertExists()
        rule.onNodeWithText("What the app lock does and does not protect").assertExists()
        rule.onNodeWithText("Archive recovery").assertExists()
        rule.onNodeWithText("Not included in this build").assertExists()
        val combined = allText(rule).joinToString("\n").lowercase()
        assertThat(combined).doesNotContain("unlimited")
        assertThat(combined).doesNotContain("military-grade")
        assertThat(combined).doesNotContain("this build does not include telegram sign-in")
        // NFR-021 disclosure must truthfully negate E2EE/invisibility claims rather than merely omit
        // the terms or imply that the local app lock encrypts/hides Telegram-side content.
        assertThat(combined).contains(
            "does not make telegram saved messages or private-channel content end-to-end encrypted",
        )
        assertThat(combined).contains("does not make backups invisible to telegram")
        assertThat(combined).contains("does not add end-to-end encryption to telegram-backed content")
        assertThat(combined).doesNotContain("end-to-end encrypted backups")
        assertThat(combined).doesNotContain("backups are encrypted")
        assertThat(combined).doesNotContain("users cannot see your backups")
        assertThat(combined).contains("no ads, analytics or telemetry")
        assertThat(combined).contains("any telegram backup is unaffected")
        assertThat(combined).contains("never compresses, transcodes or splits")
        assertThat(combined).contains("no photo editor, no local gallery lock")
        assertThat(combined).contains("device screen lock authentication")
        assertThat(combined).contains("version ${BuildConfig.VERSION_NAME.lowercase()}")

        // No fake/unsupported controls are shown; real backup controls live on their own screens.
        rule.onNodeWithText("Sign in").assertDoesNotExist()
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

package com.fcg.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fcg.app.platform.AppTheme
import com.fcg.app.platform.GridDensity
import com.fcg.app.platform.PermissionUiStatus
import com.fcg.app.platform.ReducedMotionMode
import com.fcg.app.platform.UiPreferencesState
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.app.ui.local.GalleryCallbacks
import com.fcg.app.ui.local.GalleryUiState
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class FcgAppShellTest {
    @get:Rule
    val rule = createComposeRule()

    private fun showShell(widthQualifier: String? = null) {
        rule.setContent {
            FcgTheme(darkTheme = false) {
                AppShell(
                    state = GalleryUiState(
                        permissionStatus = PermissionUiStatus.FULL,
                        isLoading = false,
                        isLoadedOnce = true,
                    ),
                    callbacks = GalleryCallbacks(),
                    preferences = UiPreferencesState(),
                    compactDensity = false,
                    onSetTheme = {},
                    onSetGridDensity = {},
                    onSetReducedMotion = {},
                )
            }
        }
    }

    @Test
    fun shellHasLocalBackupAndSettingsTabsWithLockedBackupGalleryByDefault() {
        showShell()
        rule.onNodeWithText("Local").assertExists()
        rule.onNodeWithText("Backup").assertExists()
        rule.onNodeWithText("Settings").assertExists()
        // Local Gallery empty state is shown by default.
        rule.onNodeWithText("No photos or videos found").assertExists()

        rule.onNodeWithText("Backup").performClick()
        // Backup Gallery defaults to the locked gate and never composes confirmed remote rows.
        rule.onNodeWithText("Backup Gallery is locked").assertExists()
        rule.onNodeWithText("Unlock Backup Gallery").assertExists()
        assertThat(rule.onAllNodesWithText("Confirmed backups").fetchSemanticsNodes()).isEmpty()
        rule.onNodeWithText("Recovery").assertExists()

        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Local gallery settings").assertExists()
        rule.onNodeWithText("Telegram backup").assertExists()
        rule.onNodeWithText("Backup Gallery").assertExists()
        rule.onNodeWithText("Recovery & remote deletion").assertExists()
        rule.onNodeWithText("Remote viewing cache").assertExists()

        rule.onNodeWithText("Local").performClick()
        rule.onNodeWithText("No photos or videos found").assertExists()
    }

    @Test
    fun settingsBackupLinkOpensTheRequestedBackupSection() {
        showShell()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Backup rules").performClick()
        rule.onNodeWithText("Rules").assertExists()
        // The requested section is selected, but locked sections show only the gate.
        rule.onNodeWithText("Backup Gallery is locked").assertExists()
        assertThat(rule.onAllNodesWithText("Automatic backup rules").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-xhdpi")
    fun expandedWidthUsesNavigationRailWithSameThreeTabs() {
        showShell()
        rule.onNodeWithText("Local").assertExists()
        rule.onNodeWithText("Backup").assertExists()
        rule.onNodeWithText("Settings").assertExists()
        val localBounds = rule.onNodeWithText("Local").fetchSemanticsNode().boundsInRoot
        val backupBounds = rule.onNodeWithText("Backup").fetchSemanticsNode().boundsInRoot
        val settingsBounds = rule.onNodeWithText("Settings").fetchSemanticsNode().boundsInRoot
        // Rail sits at the leading edge instead of a full-width bottom bar.
        assertThat(localBounds.left).isLessThan(200f)
        assertThat(backupBounds.left).isLessThan(200f)
        assertThat(settingsBounds.left).isLessThan(200f)
        assertThat(localBounds.bottom).isLessThan(400f)
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Local gallery settings").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun compactWidthUsesBottomBarAcrossWidth() {
        showShell()
        val localBounds = rule.onNodeWithText("Local").fetchSemanticsNode().boundsInRoot
        val backupBounds = rule.onNodeWithText("Backup").fetchSemanticsNode().boundsInRoot
        val settingsBounds = rule.onNodeWithText("Settings").fetchSemanticsNode().boundsInRoot
        // Bottom bar sits near the bottom of a 640dp-tall screen (xhdpi = 2x px density).
        assertThat(localBounds.top).isGreaterThan(1000f)
        assertThat(backupBounds.top).isGreaterThan(1000f)
        assertThat(settingsBounds.top).isGreaterThan(1000f)
        assertThat(backupBounds.left).isGreaterThan(localBounds.left)
        assertThat(settingsBounds.left).isGreaterThan(backupBounds.left)
    }
}

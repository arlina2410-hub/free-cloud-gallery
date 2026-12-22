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
    fun shellHasOnlyLocalAndSettingsTabsAndNoBackupTab() {
        showShell()
        rule.onNodeWithText("Local").assertExists()
        rule.onNodeWithText("Settings").assertExists()
        assertThat(rule.onAllNodesWithText("Backup").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("Backup Gallery").fetchSemanticsNodes()).isEmpty()
        // Local Gallery empty state is shown by default.
        rule.onNodeWithText("No photos or videos found").assertExists()

        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Local gallery settings").assertExists()
        rule.onNodeWithText("Telegram backup").assertExists()
        rule.onNodeWithText(
            "Telegram backup is not set up in this build. Connection, destination, rules, queue, Backup Gallery and restore controls are not available yet, and no media is uploaded.",
        ).assertExists()

        rule.onNodeWithText("Local").performClick()
        rule.onNodeWithText("No photos or videos found").assertExists()
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-xhdpi")
    fun expandedWidthUsesNavigationRailWithSameTwoTabs() {
        showShell()
        rule.onNodeWithText("Local").assertExists()
        rule.onNodeWithText("Settings").assertExists()
        val localBounds = rule.onNodeWithText("Local").fetchSemanticsNode().boundsInRoot
        val settingsBounds = rule.onNodeWithText("Settings").fetchSemanticsNode().boundsInRoot
        // Rail sits at the leading edge instead of a full-width bottom bar.
        assertThat(localBounds.left).isLessThan(200f)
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
        val settingsBounds = rule.onNodeWithText("Settings").fetchSemanticsNode().boundsInRoot
        // Bottom bar sits near the bottom of a 640dp-tall screen (xhdpi = 2x px density).
        assertThat(localBounds.top).isGreaterThan(1000f)
        assertThat(settingsBounds.top).isGreaterThan(1000f)
        assertThat(settingsBounds.left).isGreaterThan(localBounds.left)
    }
}

package com.fcg.app.ui.local

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fcg.app.platform.PermissionUiStatus
import com.fcg.app.ui.designsystem.FcgTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class LocalGalleryScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private fun state(
        permissionStatus: PermissionUiStatus = PermissionUiStatus.FULL,
        filters: GalleryFilters = GalleryFilters(),
        discovery: DiscoveryState = DiscoveryState(),
        totalCount: Int = 0,
        isLoading: Boolean = false,
    ) = GalleryUiState(
        permissionStatus = permissionStatus,
        filters = filters,
        discovery = discovery,
        totalCount = totalCount,
        isLoading = isLoading,
        isLoadedOnce = true,
    )

    private fun show(state: GalleryUiState, callbacks: GalleryCallbacks = GalleryCallbacks()) {
        rule.setContent {
            FcgTheme(darkTheme = false) {
                LocalGalleryScreen(state = state, callbacks = callbacks)
            }
        }
    }

    @Test
    fun permissionRequiredInitialStateOffersTruthfulAllowSettingsAndRefreshActions() {
        var allow = 0
        var settings = 0
        var refresh = 0
        show(
            state(PermissionUiStatus.DENIED_REQUESTABLE),
            GalleryCallbacks(
                onRequestPermission = { allow++ },
                onOpenSettings = { settings++ },
                onRefresh = { refresh++ },
            ),
        )
        rule.onNodeWithText("See your photos and videos").assertExists()
        rule.onNodeWithText("Allow access").performScrollTo().performClick()
        rule.onNodeWithText("Open Android settings").performScrollTo().performClick()
        rule.onNodeWithText("Refresh").performScrollTo().performClick()
        assertThat(allow).isEqualTo(1)
        assertThat(settings).isEqualTo(1)
        assertThat(refresh).isEqualTo(1)
    }

    @Test
    fun permanentDenialLeadsWithSettingsInsteadOfRepeatedPrompt() {
        var settings = 0
        show(
            state(PermissionUiStatus.DENIED_PERMANENT),
            GalleryCallbacks(onOpenSettings = { settings++ }),
        )
        rule.onNodeWithText("Media access is off").assertExists()
        rule.onNodeWithText("Open Android settings").performScrollTo().performClick()
        assertThat(settings).isEqualTo(1)
        rule.onNodeWithText("Allow access").assertDoesNotExist()
    }

    @Test
    fun partialSelectedAccessEmptyStateIsDistinctFromDenial() {
        var allow = 0
        show(
            state(PermissionUiStatus.PARTIAL),
            GalleryCallbacks(onRequestPermission = { allow++ }),
        )
        rule.onNodeWithText("No items in your selected access").assertExists()
        rule.onNodeWithText("Manage selection").performScrollTo().performClick()
        assertThat(allow).isEqualTo(1)
    }

    @Test
    fun filteredEmptyStateOffersClearFilters() {
        var clear = 0
        show(
            state(filters = GalleryFilters(search = "x")),
            GalleryCallbacks(onClearFilters = { clear++ }),
        )
        rule.onNodeWithText("No items match these filters").assertExists()
        rule.onNodeWithText("Clear filters").performScrollTo().performClick()
        assertThat(clear).isEqualTo(1)
    }

    @Test
    fun hiddenEmptyStateLeadsBackToGallery() {
        var exitHidden = 0
        show(
            state(filters = GalleryFilters(visibility = com.fcg.core.model.LocalMediaVisibility.HIDDEN)),
            GalleryCallbacks(onExitHiddenMode = { exitHidden++ }),
        )
        rule.onNodeWithText("No hidden items").assertExists()
        rule.onNodeWithText("Back to gallery").performScrollTo().performClick()
        assertThat(exitHidden).isEqualTo(1)
    }

    @Test
    fun discoveryFailureOffersTruthfulRefresh() {
        var refresh = 0
        show(
            state(discovery = DiscoveryState(failed = true), totalCount = 0),
            GalleryCallbacks(onRefresh = { refresh++ }),
        )
        rule.onNodeWithText("Local media couldn't be read").assertExists()
        rule.onNodeWithText("Refresh").performScrollTo().performClick()
        assertThat(refresh).isEqualTo(1)
    }

    @Test
    fun genuinelyEmptyFullAccessLibraryIsDistinctFromFilteredEmpty() {
        var refresh = 0
        show(
            state(totalCount = 0),
            GalleryCallbacks(onRefresh = { refresh++ }),
        )
        rule.onNodeWithText("No photos or videos found").assertExists()
        rule.onNodeWithText("Refresh").performScrollTo().performClick()
        assertThat(refresh).isEqualTo(1)
    }

    @Test
    fun partialAccessBannerExplainsLimitedVisibilityForExistingItems() {
        show(
            state(PermissionUiStatus.PARTIAL, totalCount = 2).copy(
                entries = listOf(
                    LocalMediaEntryUi(
                        com.fcg.app.testItem("lm_1", "a.jpg"),
                        com.fcg.core.model.LocalBackupRelation.NOT_BACKED_UP,
                    ),
                ),
            ),
        )
        rule.onNodeWithText("You allowed access to selected photos and videos only.").assertExists()
        assertThat(rule.onAllNodesWithText("Not backed up").fetchSemanticsNodes()).isNotEmpty()
    }
}

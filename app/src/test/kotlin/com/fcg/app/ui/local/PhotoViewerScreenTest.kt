package com.fcg.app.ui.local

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fcg.app.testItem
import com.fcg.app.ui.designsystem.FcgMotion
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalBackupRelation
import com.fcg.core.model.LocalMediaId
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class PhotoViewerScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private fun entry(item: com.fcg.core.model.LocalMediaItem) =
        LocalMediaEntryUi(item, LocalBackupRelation.NOT_BACKED_UP)

    @Test
    fun missingPhotoShowsTruthfulPlaceholderInsteadOfBrokenImage() {
        val missing = testItem("lm_missing", "gone.jpg", access = LocalAccessState.MISSING)
        var share = 0
        var delete = 0
        var hide = 0
        val viewer = ViewerState(listOf(entry(missing)), missing.id)
        val callbacks = GalleryCallbacks(
            onShareItem = { share++ },
            onRequestDeleteItem = { delete++ },
            onSetItemHidden = { _, _ -> hide++ },
        )
        rule.setContent {
            FcgTheme(darkTheme = false) {
                PhotoViewerScreen(
                    viewer = viewer,
                    permissionDenied = false,
                    callbacks = callbacks,
                )
            }
        }
        rule.onNodeWithText("File is no longer accessible").assertExists()
        rule.onNodeWithText("gone.jpg").assertExists()
        rule.onNodeWithText("1 of 1").assertExists()
        rule.onNodeWithText("Share").performClick()
        assertThat(share).isEqualTo(0)
        rule.onNodeWithText("Delete local").performClick()
        assertThat(delete).isEqualTo(1)
        rule.onNodeWithContentDescription("Hide photo").performClick()
        assertThat(hide).isEqualTo(1)
    }

    @Test
    fun permissionDeniedBlocksShareAndDeleteInViewer() {
        val photo = testItem("lm_p", "photo.jpg")
        var share = 0
        var delete = 0
        var close = 0
        val viewer = ViewerState(listOf(entry(photo)), photo.id)
        val callbacks = GalleryCallbacks(
            onShareItem = { share++ },
            onRequestDeleteItem = { delete++ },
            onCloseViewer = { close++ },
        )
        rule.setContent {
            FcgTheme(darkTheme = false) {
                PhotoViewerScreen(
                    viewer = viewer,
                    permissionDenied = true,
                    callbacks = callbacks,
                )
            }
        }
        rule.onNodeWithText("Media access is off").assertExists()
        rule.onNodeWithText("Share").performClick()
        rule.onNodeWithText("Delete local").performClick()
        assertThat(share).isEqualTo(0)
        assertThat(delete).isEqualTo(0)
        rule.onNodeWithContentDescription("Back to gallery").performClick()
        assertThat(close).isEqualTo(1)
    }

    @Test
    fun zoomButtonsToggleAndNavigationMovesBetweenAdjacentPhotos() {
        val first = testItem("lm_a", "first.jpg", capture = 2_000L)
        val second = testItem("lm_b", "second.jpg", capture = 1_000L)
        val entries = listOf(entry(first), entry(second))
        var viewer by mutableStateOf(ViewerState(entries, first.id))
        val pageChanges = ArrayList<LocalMediaId>()
        val callbacks = GalleryCallbacks(onViewerPageChanged = { id ->
            pageChanges += id
            viewer = viewer.copy(currentId = id)
        })
        rule.setContent {
            FcgTheme(darkTheme = false, motion = FcgMotion.None) {
                PhotoViewerScreen(
                    viewer = viewer,
                    permissionDenied = false,
                    callbacks = callbacks,
                )
            }
        }
        rule.onNodeWithText("1 of 2").assertExists()
        rule.onNodeWithText("first.jpg").assertExists()
        rule.onNodeWithContentDescription("Previous photo").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Zoom out").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Zoom in").performClick()
        rule.onNodeWithContentDescription("Zoom out").assertIsEnabled()
        rule.onNodeWithContentDescription("Reset zoom").assertIsEnabled()
        rule.onNodeWithContentDescription("Reset zoom").performClick()
        rule.onNodeWithContentDescription("Zoom out").assertIsNotEnabled()

        rule.onNodeWithContentDescription("Next photo").performClick()
        rule.waitForIdle()
        assertThat(pageChanges).containsExactly(second.id)
        rule.onNodeWithText("2 of 2").assertExists()
        rule.onNodeWithText("second.jpg").assertExists()
        rule.onNodeWithContentDescription("Next photo").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Previous photo").assertIsEnabled()
    }
}

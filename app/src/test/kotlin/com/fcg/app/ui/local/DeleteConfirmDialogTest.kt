package com.fcg.app.ui.local

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fcg.app.ui.designsystem.FcgTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class DeleteConfirmDialogTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun singleDeleteDialogNamesLocalCopyAndKeepsBackupSafeWithCancelAction() {
        var confirms = 0
        var cancels = 0
        rule.setContent {
            FcgTheme(darkTheme = false) {
                LocalDeleteConfirmDialog(
                    count = 1,
                    onConfirm = { confirms++ },
                    onCancel = { cancels++ },
                )
            }
        }
        rule.onNodeWithText("Delete local file?").assertExists()
        rule.onNodeWithText("Delete local copy").assertExists()
        rule.onNodeWithText("Cancel").assertExists()
        rule.onNodeWithText("Any Telegram backup is unaffected and will not be deleted. This cannot be undone for the local copy.")
            .assertExists()

        rule.onNodeWithText("Cancel").performClick()
        assertThat(cancels).isEqualTo(1)
        assertThat(confirms).isEqualTo(0)

        rule.onNodeWithText("Delete local copy").performClick()
        assertThat(confirms).isEqualTo(1)
    }

    @Test
    fun batchDeleteDialogReportsCountAndSeparatesLocalDeleteFromBackup() {
        var confirms = 0
        var cancels = 0
        rule.setContent {
            FcgTheme(darkTheme = false) {
                LocalDeleteConfirmDialog(
                    count = 3,
                    onConfirm = { confirms++ },
                    onCancel = { cancels++ },
                )
            }
        }
        rule.onNodeWithText("Delete 3 local files?").assertExists()
        rule.onNodeWithText("Delete 3 local copies").performClick()
        assertThat(confirms).isEqualTo(1)
        assertThat(cancels).isEqualTo(0)
    }
}

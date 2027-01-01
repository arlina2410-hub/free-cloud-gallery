package com.fcg.app

import android.view.WindowManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class MainActivityWindowFlagsTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun assertNoSecureWindowFlag() {
        rule.runOnUiThread {
            val flags = rule.activity.window.attributes.flags
            assertThat(flags and WindowManager.LayoutParams.FLAG_SECURE).isEqualTo(0)
        }
    }

    @Test
    fun mainActivityNeverAppliesSecureWindowFlagAcrossOnboardingAndAllTabs() {
        assertNoSecureWindowFlag()

        rule.onNodeWithText("Continue").performClick()
        rule.waitForIdle()
        assertNoSecureWindowFlag()
        rule.onNodeWithText("Continue with Local Gallery").performClick()
        rule.waitForIdle()
        assertNoSecureWindowFlag()

        // The previous implementation enabled FLAG_SECURE whenever the Backup tab was visible.
        rule.onNodeWithText("Backup").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Backup Gallery is locked").assertExists()
        assertNoSecureWindowFlag()

        rule.onNodeWithText("Settings").performClick()
        rule.waitForIdle()
        assertNoSecureWindowFlag()

        rule.onNodeWithText("Local").performClick()
        rule.waitForIdle()
        assertNoSecureWindowFlag()
    }
}

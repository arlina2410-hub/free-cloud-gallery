package com.fcg.app.ui.onboarding

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fcg.app.ui.designsystem.FcgTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class OnboardingScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private fun content(onContinue: () -> Unit = {}) {
        rule.setContent {
            FcgTheme(darkTheme = false) {
                OnboardingScreen(onContinueWithLocalGallery = onContinue)
            }
        }
    }

    @Test
    fun onboardingNeverRequestsPermissionAndContinuesWithoutTelegram() {
        var continued = false
        content { continued = true }

        rule.onNodeWithText("Your local gallery, under your control").assertExists()
        rule.onNodeWithText("Local first. Telegram optional.").assertExists()
        // No permission or settings action is offered during onboarding, so nothing can be requested.
        rule.onNodeWithText("Allow access").assertDoesNotExist()
        rule.onNodeWithText("Open Android settings").assertDoesNotExist()
        rule.onNodeWithText("Backup Gallery").assertDoesNotExist()
        assertThat(continued).isFalse()

        rule.onNodeWithText("Continue").performScrollTo().performClick()
        rule.onNodeWithText("Access your photos and videos").assertExists()
        rule.onNodeWithText("No backup starts here").assertExists()
        rule.onNodeWithText("Continue with Local Gallery").performScrollTo().performClick()
        assertThat(continued).isTrue()
    }

    @Test
    fun onboardingCopyMakesNoUnlimitedOrEncryptionOverclaims() {
        content()
        val texts = allTexts(rule)
        val combined = texts.joinToString(" ").lowercase()
        assertThat(combined).doesNotContain("unlimited")
        assertThat(combined).doesNotContain("end-to-end")
        assertThat(combined).doesNotContain("encrypted")
        assertThat(combined).contains("nothing is backed up")
    }
}

private fun allTexts(rule: ComposeContentTestRule): List<String> {
    val result = ArrayList<String>()
    rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
        .fetchSemanticsNodes().forEach { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { result += it.text }
        }
    return result
}

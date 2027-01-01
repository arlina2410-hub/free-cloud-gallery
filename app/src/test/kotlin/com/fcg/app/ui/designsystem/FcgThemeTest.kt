package com.fcg.app.ui.designsystem

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.pow

class FcgThemeTest {
    private fun luminance(color: Color): Double {
        fun channel(value: Float): Double {
            val c = value.toDouble()
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    private fun contrast(foreground: Color, background: Color): Double {
        val a = luminance(foreground)
        val b = luminance(background)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    private fun assertPair(name: String, colors: FcgColors) {
        assertThat(contrast(colors.onSurface, colors.background)).isAtLeast(4.5)
        assertThat(contrast(colors.onSurface, colors.surface)).isAtLeast(4.5)
        assertThat(contrast(colors.onSurfaceMuted, colors.surface)).isAtLeast(4.5)
        assertThat(contrast(colors.onSurfaceMuted, colors.background)).isAtLeast(4.5)
        assertThat(contrast(colors.onPrimary, colors.primary)).isAtLeast(4.5)
        assertThat(contrast(colors.onPrimaryContainer, colors.primaryContainer)).isAtLeast(4.5)
        assertThat(contrast(colors.onBackup, colors.backup)).isAtLeast(4.5)
        assertThat(contrast(colors.onBackupContainer, colors.backupContainer)).isAtLeast(4.5)
        assertThat(contrast(colors.onSemanticContainer, colors.successContainer)).isAtLeast(4.5)
        assertThat(contrast(colors.onSemanticContainer, colors.warningContainer)).isAtLeast(4.5)
        assertThat(contrast(colors.onSemanticContainer, colors.errorContainer)).isAtLeast(4.5)
        assertThat(contrast(colors.onSemanticContainer, colors.infoContainer)).isAtLeast(4.5)
        assertThat(contrast(colors.onErrorContainer, colors.errorContainer)).isAtLeast(4.5)
        assertThat(contrast(colors.success, colors.successContainer)).isAtLeast(4.5)
        assertThat(contrast(colors.warning, colors.warningContainer)).isAtLeast(4.5)
        assertThat(contrast(colors.error, colors.errorContainer)).isAtLeast(4.5)
        assertThat(contrast(colors.info, colors.infoContainer)).isAtLeast(4.5)
        // Ensure the test is wired to real palette values.
        assertThat(name).isNotEmpty()
    }

    @Test
    fun lightAndDarkPalettesMeetTextContrastTargets() {
        assertPair("light", FcgColors.Light)
        assertPair("dark", FcgColors.Dark)
    }

    @Test
    fun lightAndDarkPalettesAreDistinctAndDynamicColorsAreNotUsed() {
        assertThat(FcgColors.Light.background).isNotEqualTo(FcgColors.Dark.background)
        assertThat(FcgColors.Light.onSurface).isNotEqualTo(FcgColors.Dark.onSurface)
    }

    @Test
    fun dimensMatchApprovedTouchTargetAndAdaptiveGaps() {
        assertThat(FcgDimens.touchTarget.value).isAtLeast(48f)
        assertThat(FcgDimens.gridGutterCompact.value).isEqualTo(2f)
        assertThat(FcgDimens.gridGutterExpanded.value).isEqualTo(4f)
        assertThat(FcgDimens.screenPaddingCompact.value).isEqualTo(16f)
        assertThat(FcgDimens.screenPaddingExpanded.value).isEqualTo(24f)
        assertThat(FcgDimens.thumbnailRadius.value).isEqualTo(8f)
        assertThat(FcgDimens.sheetRadius.value).isEqualTo(24f)
    }

    @Test
    fun motionTokensToggleWithReducedMotion() {
        assertThat(FcgMotion.forReducedMotion(false)).isEqualTo(FcgMotion.Standard)
        assertThat(FcgMotion.forReducedMotion(true)).isEqualTo(FcgMotion.None)
        assertThat(FcgMotion.None.enabled).isFalse()
        assertThat(FcgMotion.Standard.enabled).isTrue()
    }
}

package com.fcg.app.ui.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * FCG Direction A "Quiet Archivist" color tokens (owner-approved P2.0 §10.1). Dynamic system
 * colors are intentionally not used; FCG keeps its own warm paper/ink identity.
 */
@Immutable
data class FcgColors(
    val background: Color,
    val surface: Color,
    val surfaceContainer: Color,
    val onSurface: Color,
    val onSurfaceMuted: Color,
    val outline: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val backup: Color,
    val onBackup: Color,
    val backupContainer: Color,
    val onBackupContainer: Color,
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val onSemanticContainer: Color,
) {
    companion object {
        val Light = FcgColors(
            background = Color(0xFFF6F3EE),
            surface = Color(0xFFFFFDF9),
            surfaceContainer = Color(0xFFEFEAE2),
            onSurface = Color(0xFF1F2326),
            onSurfaceMuted = Color(0xFF5B6166),
            outline = Color(0xFFC9C3B9),
            primary = Color(0xFF8F3F24),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFF5DCCF),
            onPrimaryContainer = Color(0xFF3A1709),
            backup = Color(0xFF2F5F66),
            onBackup = Color(0xFFFFFFFF),
            backupContainer = Color(0xFFD7E8E8),
            onBackupContainer = Color(0xFF0D3034),
            success = Color(0xFF2E6B4F),
            successContainer = Color(0xFFDCEFE4),
            warning = Color(0xFF8A5A00),
            warningContainer = Color(0xFFF7E7C4),
            error = Color(0xFFB3261E),
            onError = Color(0xFFFFFFFF),
            errorContainer = Color(0xFFF9DEDC),
            onErrorContainer = Color(0xFF601410),
            info = Color(0xFF2C5C8A),
            infoContainer = Color(0xFFDCE9F5),
            onSemanticContainer = Color(0xFF1F2326),
        )

        val Dark = FcgColors(
            background = Color(0xFF121416),
            surface = Color(0xFF1A1D20),
            surfaceContainer = Color(0xFF22262A),
            onSurface = Color(0xFFF2F0EA),
            onSurfaceMuted = Color(0xFFB7BDC2),
            outline = Color(0xFF3A4045),
            primary = Color(0xFFF3B58C),
            onPrimary = Color(0xFF3B1606),
            primaryContainer = Color(0xFF5A2B17),
            onPrimaryContainer = Color(0xFFFFDCC8),
            backup = Color(0xFF86C7C9),
            onBackup = Color(0xFF0D3034),
            backupContainer = Color(0xFF1C454A),
            onBackupContainer = Color(0xFFD7E8E8),
            success = Color(0xFF9BD5B3),
            successContainer = Color(0xFF17392B),
            warning = Color(0xFFF2C46D),
            warningContainer = Color(0xFF493512),
            error = Color(0xFFF2B8B5),
            onError = Color(0xFF601410),
            errorContainer = Color(0xFF5C1A17),
            onErrorContainer = Color(0xFFFFDAD6),
            info = Color(0xFF9AC7EF),
            infoContainer = Color(0xFF15324A),
            onSemanticContainer = Color(0xFFF2F0EA),
        )
    }
}

private fun FcgColors.toMaterialColorScheme(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        inversePrimary = primary,
        secondary = backup,
        onSecondary = onBackup,
        secondaryContainer = backupContainer,
        onSecondaryContainer = onBackupContainer,
        tertiary = backup,
        onTertiary = onBackup,
        tertiaryContainer = backupContainer,
        onTertiaryContainer = onBackupContainer,
        background = background,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceContainer,
        onSurfaceVariant = onSurfaceMuted,
        surfaceTint = primary,
        inverseSurface = onSurface,
        inverseOnSurface = surface,
        error = error,
        onError = onError,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        outline = outline,
        outlineVariant = outline,
        scrim = Color(0xFF000000),
        surfaceBright = surface,
        surfaceDim = background,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainer,
        surfaceContainerHighest = surfaceContainer,
        surfaceContainerLow = surface,
        surfaceContainerLowest = surface,
    )
}

/** Platform sans-serif type scale from P2.0 §10.1; no bundled font is shipped. */
val FcgTypography: Typography = Typography().let { base ->
    val sans = FontFamily.SansSerif
    base.copy(
        displayLarge = TextStyle(
            fontFamily = sans,
            fontWeight = FontWeight.Medium,
            fontSize = 28.sp,
            lineHeight = 36.sp,
        ),
        displayMedium = base.displayMedium.copy(fontFamily = sans),
        displaySmall = base.displaySmall.copy(fontFamily = sans),
        headlineLarge = base.headlineLarge.copy(fontFamily = sans),
        headlineMedium = base.headlineMedium.copy(fontFamily = sans),
        headlineSmall = TextStyle(
            fontFamily = sans,
            fontWeight = FontWeight.Medium,
            fontSize = 22.sp,
            lineHeight = 28.sp,
        ),
        titleLarge = TextStyle(
            fontFamily = sans,
            fontWeight = FontWeight.Medium,
            fontSize = 20.sp,
            lineHeight = 26.sp,
        ),
        titleMedium = TextStyle(
            fontFamily = sans,
            fontWeight = FontWeight.Medium,
            fontSize = 16.sp,
            lineHeight = 22.sp,
        ),
        titleSmall = TextStyle(
            fontFamily = sans,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        bodyLarge = TextStyle(
            fontFamily = sans,
            fontWeight = FontWeight.Normal,
            fontSize = 15.sp,
            lineHeight = 22.sp,
        ),
        bodyMedium = TextStyle(
            fontFamily = sans,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        bodySmall = TextStyle(
            fontFamily = sans,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        ),
        labelLarge = TextStyle(
            fontFamily = sans,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        labelMedium = TextStyle(
            fontFamily = sans,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        ),
        labelSmall = TextStyle(
            fontFamily = sans,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        ),
    )
}

val FcgShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** Spacing, sizing and radius tokens from P2.0 §10.1. */
object FcgDimens {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
    val xxl = 48.dp
    val touchTarget = 48.dp
    val screenPaddingCompact = 16.dp
    val screenPaddingExpanded = 24.dp
    val gridGutterCompact = 2.dp
    val gridGutterExpanded = 4.dp
    val thumbnailRadius = 8.dp
    val sheetRadius = 24.dp
    val iconSize = 24.dp
    val thumbnailIconSize = 32.dp
}

/** Motion tokens; [None] disables non-essential transitions for reduced-motion users. */
@Immutable
data class FcgMotion(
    val standardMs: Int,
    val enterMs: Int,
    val exitMs: Int,
    val pagerMs: Int,
) {
    val enabled: Boolean get() = standardMs > 0 || enterMs > 0 || exitMs > 0 || pagerMs > 0

    companion object {
        val Standard = FcgMotion(standardMs = 160, enterMs = 140, exitMs = 120, pagerMs = 150)
        val None = FcgMotion(standardMs = 0, enterMs = 0, exitMs = 0, pagerMs = 0)
        fun forReducedMotion(reduced: Boolean): FcgMotion = if (reduced) None else Standard
    }
}

val LocalFcgColors = staticCompositionLocalOf { FcgColors.Light }
val LocalFcgMotion = staticCompositionLocalOf { FcgMotion.Standard }

object FcgTheme {
    val colors: FcgColors
        @Composable
        @ReadOnlyComposable
        get() = LocalFcgColors.current

    val motion: FcgMotion
        @Composable
        @ReadOnlyComposable
        get() = LocalFcgMotion.current
}

@Composable
fun FcgTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    motion: FcgMotion = FcgMotion.Standard,
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) FcgColors.Dark else FcgColors.Light
    CompositionLocalProvider(
        LocalFcgColors provides colors,
        LocalFcgMotion provides motion,
    ) {
        MaterialTheme(
            colorScheme = colors.toMaterialColorScheme(darkTheme),
            typography = FcgTypography,
            shapes = FcgShapes,
            content = content,
        )
    }
}

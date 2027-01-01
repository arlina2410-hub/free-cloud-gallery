package com.fcg.app.ui.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.fcg.app.ui.designsystem.lumenTypography

/**
 * Lumen color tokens (P2.4 §5.1). Dark-first graphite neutrals with an ultramarine Iris primary,
 * Tide teal for the Backup vault and Ember as the tertiary accent. Semantic states are always
 * paired with icons and text — never colour alone. Dynamic colour is opt-in (Android 12+) and
 * keeps success/warning/error plus the Tide vault accent fixed.
 */
@Immutable
data class FcgColors(
    val background: Color,
    val surface: Color,
    val surfaceDim: Color,
    val surfaceContainerLowest: Color,
    val surfaceContainerLow: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val outlineVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val success: Color,
    val onSuccessContainer: Color,
    val successContainer: Color,
    val warning: Color,
    val onWarningContainer: Color,
    val warningContainer: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val scrim: Color,
) {
    /** Viewer canvas is always pure black in every theme (§9.3). */
    val viewerCanvas: Color get() = Color.Black

    // ---- P2.4 migration shims (Quiet Archivist names). Deprecated; removed once every screen
    // ---- reads Lumen roles directly. Do not use in new code.
    @Deprecated("Lumen: use onSurfaceVariant", ReplaceWith("onSurfaceVariant"))
    val onSurfaceMuted: Color get() = onSurfaceVariant
    @Deprecated("Lumen: use secondary (Tide)", ReplaceWith("secondary"))
    val backup: Color get() = secondary
    @Deprecated("Lumen: use onSecondary", ReplaceWith("onSecondary"))
    val onBackup: Color get() = onSecondary
    @Deprecated("Lumen: use secondaryContainer", ReplaceWith("secondaryContainer"))
    val backupContainer: Color get() = secondaryContainer
    @Deprecated("Lumen: use onSecondaryContainer", ReplaceWith("onSecondaryContainer"))
    val onBackupContainer: Color get() = onSecondaryContainer
    @Deprecated("Lumen: use tertiary (Ember)", ReplaceWith("tertiary"))
    val info: Color get() = tertiary
    @Deprecated("Lumen: use tertiaryContainer", ReplaceWith("tertiaryContainer"))
    val infoContainer: Color get() = tertiaryContainer
    @Deprecated("Lumen: use onSurface", ReplaceWith("onSurface"))
    val onSemanticContainer: Color get() = onSurface

    companion object {
        val Light = FcgColors(
            background = Color(0xFFF6F5FD),
            surface = Color(0xFFFBFAFF),
            surfaceDim = Color(0xFFF6F5FD),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFF2F1FB),
            surfaceContainer = Color(0xFFECEBF7),
            surfaceContainerHigh = Color(0xFFE5E4F2),
            surfaceContainerHighest = Color(0xFFDEDDEC),
            onSurface = Color(0xFF18181F),
            onSurfaceVariant = Color(0xFF48465C),
            outline = Color(0xFF78768E),
            outlineVariant = Color(0xFFC8C5DA),
            primary = Color(0xFF574FE0),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFE4E0FF),
            onPrimaryContainer = Color(0xFF130A6F),
            secondary = Color(0xFF006E67),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFF9CF2E9),
            onSecondaryContainer = Color(0xFF00201E),
            tertiary = Color(0xFF8A5100),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFFFDCC6),
            onTertiaryContainer = Color(0xFF2E1500),
            success = Color(0xFF1E6B41),
            onSuccessContainer = Color(0xFF00210F),
            successContainer = Color(0xFFBCF3D0),
            warning = Color(0xFF7A5A00),
            onWarningContainer = Color(0xFF261A00),
            warningContainer = Color(0xFFFFDF9C),
            error = Color(0xFFBA1A1A),
            onError = Color(0xFFFFFFFF),
            errorContainer = Color(0xFFFFDAD6),
            onErrorContainer = Color(0xFF410002),
            scrim = Color(0xFF000000),
        )

        val Dark = FcgColors(
            background = Color(0xFF0B0B10),
            surface = Color(0xFF101017),
            surfaceDim = Color(0xFF0B0B10),
            surfaceContainerLowest = Color(0xFF08080D),
            surfaceContainerLow = Color(0xFF14141C),
            surfaceContainer = Color(0xFF191922),
            surfaceContainerHigh = Color(0xFF20202B),
            surfaceContainerHighest = Color(0xFF282834),
            onSurface = Color(0xFFEFEDF9),
            onSurfaceVariant = Color(0xFFC6C3D8),
            outline = Color(0xFF4B495F),
            outlineVariant = Color(0xFF2E2C3D),
            primary = Color(0xFFC3BFFF),
            onPrimary = Color(0xFF2A2370),
            primaryContainer = Color(0xFF433CA6),
            onPrimaryContainer = Color(0xFFE9E5FF),
            secondary = Color(0xFF7EDBD0),
            onSecondary = Color(0xFF003733),
            secondaryContainer = Color(0xFF0F554F),
            onSecondaryContainer = Color(0xFFA5F2E9),
            tertiary = Color(0xFFFFB68E),
            onTertiary = Color(0xFF562300),
            tertiaryContainer = Color(0xFF7A3800),
            onTertiaryContainer = Color(0xFFFFDCC8),
            success = Color(0xFF8EDBA8),
            onSuccessContainer = Color(0xFFB5F5CD),
            successContainer = Color(0xFF12492B),
            warning = Color(0xFFF6C66C),
            onWarningContainer = Color(0xFFFFE2A8),
            warningContainer = Color(0xFF5C4200),
            error = Color(0xFFFFB4AB),
            onError = Color(0xFF690005),
            errorContainer = Color(0xFF93000A),
            onErrorContainer = Color(0xFFFFDAD6),
            scrim = Color(0xFF000000),
        )

        /** AMOLED variant: dark roles with pure-black canvas tiers (§5.1). */
        val DarkAmoled: FcgColors = Dark.copy(
            background = Color(0xFF000000),
            surface = Color(0xFF000000),
            surfaceDim = Color(0xFF000000),
            surfaceContainerLowest = Color(0xFF000000),
            surfaceContainerLow = Color(0xFF0A0A0E),
            surfaceContainer = Color(0xFF121218),
            surfaceContainerHigh = Color(0xFF1B1B23),
            surfaceContainerHighest = Color(0xFF24242F),
        )
    }
}

/** Map Lumen roles onto the Material 3 scheme without collapsing any container/outline role. */
private fun FcgColors.toMaterialColorScheme(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        inversePrimary = primary,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = background,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceContainer,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = primary,
        inverseSurface = onSurface,
        inverseOnSurface = background,
        error = error,
        onError = onError,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        outline = outline,
        outlineVariant = outlineVariant,
        scrim = scrim,
        surfaceBright = surfaceContainerHigh,
        surfaceDim = surfaceDim,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainerLowest = surfaceContainerLowest,
    )
}

/** Opt-in dynamic colour (Android 12+): system schemes map onto accent/outline roles only. */
private fun dynamicFcgColors(context: android.content.Context, dark: Boolean): FcgColors {
    val base = if (dark) FcgColors.Dark else FcgColors.Light
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return base
    val scheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    return base.copy(
        primary = scheme.primary,
        onPrimary = scheme.onPrimary,
        primaryContainer = scheme.primaryContainer,
        onPrimaryContainer = scheme.onPrimaryContainer,
        secondary = base.secondary,
        onSecondary = base.onSecondary,
        secondaryContainer = base.secondaryContainer,
        onSecondaryContainer = base.onSecondaryContainer,
        tertiary = scheme.tertiary,
        onTertiary = scheme.onTertiary,
        tertiaryContainer = scheme.tertiaryContainer,
        onTertiaryContainer = scheme.onTertiaryContainer,
        outline = scheme.outline,
        outlineVariant = scheme.outlineVariant,
    )
}

val FcgShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Lumen shape scale (§5.3): xs 6 → pill, plus named shapes used across screens. */
object FcgShape {
    val xs = RoundedCornerShape(6.dp)
    val sm = RoundedCornerShape(10.dp)
    val md = RoundedCornerShape(14.dp)
    val lg = RoundedCornerShape(20.dp)
    val xl = RoundedCornerShape(28.dp)
    val xxl = RoundedCornerShape(36.dp)
    val pill = RoundedCornerShape(50)
    val tileDense = RoundedCornerShape(2.dp)
    val tileSpacious = RoundedCornerShape(8.dp)
    val iconButton = RoundedCornerShape(20.dp)
}

/** Spacing, sizing and radius tokens (§5.3). */
object FcgDimens {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp
    val huge = 40.dp
    val massive = 56.dp
    val hero = 72.dp
    val touchTarget = 48.dp
    val screenPaddingCompact = 16.dp
    val screenPaddingExpanded = 24.dp
    val tileGap = 2.dp
    val tileGapWide = 8.dp
    val gridGutterCompact = 2.dp
    val gridGutterExpanded = 4.dp
    val thumbnailRadius = 2.dp
    val sheetRadius = 28.dp
    val iconSize = 24.dp
    val thumbnailIconSize = 32.dp
    val navBarHeight = 64.dp
    val navBarRadius = 36.dp
}

/**
 * Motion tokens (§5.4): spatial springs for movement/shape, fixed-duration fx tweens for colour
 * and alpha. [None] collapses every spec to a snap/≤ 90 ms fade for reduced-motion users.
 */
@Immutable
data class FcgMotion(
    val spatialFast: androidx.compose.animation.core.FiniteAnimationSpec<Float>,
    val spatialDefault: androidx.compose.animation.core.FiniteAnimationSpec<Float>,
    val spatialSlow: androidx.compose.animation.core.FiniteAnimationSpec<Float>,
    val fxFastMs: Int,
    val fxDefaultMs: Int,
    val fxSlowMs: Int,
) {
    val enabled: Boolean get() = fxFastMs > 0 || fxDefaultMs > 0 || fxSlowMs > 0

    companion object {
        private val SnapFloat = androidx.compose.animation.core.snap<Float>()

        val Standard = FcgMotion(
            spatialFast = androidx.compose.animation.core.spring(
                dampingRatio = 0.9f,
                stiffness = 1400f,
            ),
            spatialDefault = androidx.compose.animation.core.spring(
                dampingRatio = 0.8f,
                stiffness = 700f,
            ),
            spatialSlow = androidx.compose.animation.core.spring(
                dampingRatio = 0.7f,
                stiffness = 320f,
            ),
            fxFastMs = 90,
            fxDefaultMs = 180,
            fxSlowMs = 300,
        )

        /** Reduced motion: springs snap, fades stay ≤ 90 ms. */
        val None = FcgMotion(
            spatialFast = SnapFloat,
            spatialDefault = SnapFloat,
            spatialSlow = SnapFloat,
            fxFastMs = 0,
            fxDefaultMs = 90,
            fxSlowMs = 90,
        )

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

/**
 * Lumen theme entry. [amoled] switches the dark theme to the pure-black variant; [dynamicColor]
 * opts into Android 12+ dynamic colour with semantic/vault roles kept fixed. Defaults preserve
 * existing call sites and tests.
 */
@Composable
fun FcgTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    motion: FcgMotion = FcgMotion.Standard,
    amoled: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors = when {
        dynamicColor -> dynamicFcgColors(context, darkTheme)
        darkTheme && amoled -> FcgColors.DarkAmoled
        darkTheme -> FcgColors.Dark
        else -> FcgColors.Light
    }
    CompositionLocalProvider(
        LocalFcgColors provides colors,
        LocalFcgMotion provides motion,
    ) {
        MaterialTheme(
            colorScheme = colors.toMaterialColorScheme(darkTheme),
            typography = lumenTypography(),
            shapes = FcgShapes,
            content = content,
        )
    }
}

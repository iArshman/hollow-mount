package com.hollow.mount.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.hollow.mount.isolation.model.DarkThemeSurface

// ============================================================================
// Monochrome Material 3 Schemes (Light · Standard Dark · AMOLED Black)
// ============================================================================

private val IsoVaultLightScheme = lightColorScheme(
    primary = MonoPrimaryLight,
    onPrimary = MonoOnPrimaryLight,
    primaryContainer = MonoPrimaryContainerLight,
    onPrimaryContainer = MonoOnPrimaryContainerLight,

    secondary = MonoSecondaryLight,
    onSecondary = Color.White,
    secondaryContainer = MonoSecondaryContainerLight,
    onSecondaryContainer = MonoSecondaryLight,

    tertiary = MonoTertiaryLight,
    onTertiary = Color.White,
    tertiaryContainer = MonoTertiaryContainerLight,
    onTertiaryContainer = MonoSecondaryLight,

    background = MonoBackgroundLight,
    onBackground = MonoOnBackgroundLight,
    surface = MonoSurfaceLight,
    onSurface = MonoOnSurfaceLight,
    surfaceVariant = MonoSurfaceVariantLight,
    onSurfaceVariant = MonoOnSurfaceVariantLight,

    surfaceContainerLowest = MonoSurfaceContainerLowestLight,
    surfaceContainerLow = MonoSurfaceContainerLowLight,
    surfaceContainer = MonoSurfaceContainerLight,
    surfaceContainerHigh = MonoSurfaceContainerHighLight,
    surfaceContainerHighest = MonoSurfaceContainerHighestLight,

    outline = MonoOutlineLight,
    outlineVariant = MonoOutlineVariantLight,
    inverseSurface = MonoInverseSurfaceLight,
    inverseOnSurface = Color.White,

    error = MonoErrorLight,
    onError = Color.White,
    errorContainer = MonoErrorContainerLight,
    onErrorContainer = MonoOnErrorContainerLight
)

private val IsoVaultNormalDarkScheme = darkColorScheme(
    primary = NormalPrimaryDark,
    onPrimary = NormalOnPrimaryDark,
    primaryContainer = NormalPrimaryContainerDark,
    onPrimaryContainer = NormalOnPrimaryContainerDark,

    secondary = NormalSecondaryDark,
    onSecondary = NormalOnPrimaryDark,
    secondaryContainer = NormalSecondaryContainerDark,
    onSecondaryContainer = NormalOnSurfaceDark,

    tertiary = NormalTertiaryDark,
    onTertiary = NormalOnPrimaryDark,
    tertiaryContainer = NormalTertiaryContainerDark,
    onTertiaryContainer = NormalOnSurfaceDark,

    background = NormalBackgroundDark,
    onBackground = NormalOnBackgroundDark,
    surface = NormalSurfaceDark,
    onSurface = NormalOnSurfaceDark,
    surfaceVariant = NormalSurfaceVariantDark,
    onSurfaceVariant = NormalOnSurfaceVariantDark,

    surfaceContainerLowest = NormalSurfaceContainerLowestDark,
    surfaceContainerLow = NormalSurfaceContainerLowDark,
    surfaceContainer = NormalSurfaceContainerDark,
    surfaceContainerHigh = NormalSurfaceContainerHighDark,
    surfaceContainerHighest = NormalSurfaceContainerHighestDark,

    outline = NormalOutlineDark,
    outlineVariant = NormalOutlineVariantDark,
    inverseSurface = NormalInverseSurfaceDark,
    inverseOnSurface = NormalOnPrimaryDark,

    error = NormalErrorDark,
    onError = Color.White,
    errorContainer = NormalErrorContainerDark,
    onErrorContainer = NormalOnErrorContainerDark
)

private val IsoVaultAmoledDarkScheme = darkColorScheme(
    primary = MonoPrimaryDark,
    onPrimary = MonoOnPrimaryDark,
    primaryContainer = MonoPrimaryContainerDark,
    onPrimaryContainer = MonoOnPrimaryContainerDark,

    secondary = MonoSecondaryDark,
    onSecondary = MonoOnPrimaryDark,
    secondaryContainer = MonoSecondaryContainerDark,
    onSecondaryContainer = Color.White,

    tertiary = MonoTertiaryDark,
    onTertiary = MonoOnPrimaryDark,
    tertiaryContainer = MonoTertiaryContainerDark,
    onTertiaryContainer = Color.White,

    background = MonoBackgroundDark,
    onBackground = MonoOnBackgroundDark,
    surface = MonoSurfaceDark,
    onSurface = MonoOnSurfaceDark,
    surfaceVariant = MonoSurfaceVariantDark,
    onSurfaceVariant = MonoOnSurfaceVariantDark,

    surfaceContainerLowest = MonoSurfaceContainerLowestDark,
    surfaceContainerLow = MonoSurfaceContainerLowDark,
    surfaceContainer = MonoSurfaceContainerDark,
    surfaceContainerHigh = MonoSurfaceContainerHighDark,
    surfaceContainerHighest = MonoSurfaceContainerHighestDark,

    outline = MonoOutlineDark,
    outlineVariant = MonoOutlineVariantDark,
    inverseSurface = MonoInverseSurfaceDark,
    inverseOnSurface = MonoOnPrimaryDark,

    error = MonoErrorDark,
    onError = Color.White,
    errorContainer = MonoErrorContainerDark,
    onErrorContainer = MonoOnErrorContainerDark
)

// ============================================================================
// Material 3 Expressive Shapes: 8 · 12 · 20 · 24 · 28 dp
// ============================================================================

val IsoVaultProShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun IsoVaultTheme(
    darkTheme: Boolean = true,
    darkSurface: DarkThemeSurface = DarkThemeSurface.NORMAL_DARK,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) {
                val baseDynamic = dynamicDarkColorScheme(context)
                if (darkSurface == DarkThemeSurface.AMOLED) {
                    // Dynamic Material You accents on pure #000000 AMOLED screen background
                    baseDynamic.copy(
                        background = Color(0xFF000000),
                        surfaceContainerLowest = Color(0xFF000000),
                        surface = Color(0xFF121215),
                        surfaceContainerLow = Color(0xFF101013),
                        surfaceContainer = Color(0xFF18181C),
                        surfaceContainerHigh = Color(0xFF212126),
                        surfaceContainerHighest = Color(0xFF2B2B31)
                    )
                } else {
                    // Dynamic Material You on Standard non-AMOLED Play Store dark surface
                    baseDynamic
                }
            } else {
                dynamicLightColorScheme(context)
            }
        }
        darkTheme && darkSurface == DarkThemeSurface.AMOLED -> IsoVaultAmoledDarkScheme
        darkTheme -> IsoVaultNormalDarkScheme
        else -> IsoVaultLightScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
                window.setBackgroundDrawable(ColorDrawable(colorScheme.background.toArgb()))
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = IsoVaultProShapes,
        content = content
    )
}

package com.v2ray.ang.ui.components

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalRippleThemeConfiguration
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.RippleDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.AngApplication
import com.v2ray.ang.data.repository.theme.ThemeStore
import com.v2ray.ang.di.PlatformDependencies
import com.v2ray.ang.enums.settings.AppThemeMode
import kotlinx.coroutines.flow.StateFlow

// Light color scheme with color comments
private val LightColor = lightColorScheme(
    primary = Color(0xFF000000), // Black
    onPrimary = Color(0xFFFFFFFF), // White
    primaryContainer = Color(0xFFE0E0E0), // Light Gray
    onPrimaryContainer = Color(0xFF000000), // Black
    secondary = Color(0xFFF97910), // Orange
    onSecondary = Color(0xFFFFFFFF), // White
    secondaryContainer = Color(0xFFFFE8D6), // Pale Orange
    onSecondaryContainer = Color(0xFF2B1700), // Dark Brown
    tertiary = Color(0xFF009966), // Green
    onTertiary = Color(0xFFFFFFFF), // White
    tertiaryContainer = Color(0xFFA0F2D0), // Light Green
    onTertiaryContainer = Color(0xFF00201A), // Dark Teal
    error = Color(0xFFBA1A1A), // Red
    errorContainer = Color(0xFFFFDAD6), // Light Red
    onError = Color(0xFFFFFFFF), // White
    onErrorContainer = Color(0xFF410002), // Dark Red
    background = Color(0xFFFEF7FF), // Material 3 surface tone 98
    onBackground = Color(0xFF1D1B20), // Material 3 on-surface
    surface = Color(0xFFFEF7FF), // Material 3 surface tone 98
    onSurface = Color(0xFF1D1B20), // Material 3 on-surface
    surfaceVariant = Color(0xFFE7E0EC), // Light Purple Gray
    onSurfaceVariant = Color(0xFF49454F), // Dark Gray
    outline = Color(0xFF79747E), // Medium Gray
    outlineVariant = Color(0xFFCAC4D0), // Light Gray
    inverseSurface = Color(0xFF313033), // Dark Gray
    inverseOnSurface = Color(0xFFF4EFF4), // Very Light Gray
    inversePrimary = Color(0xFFC0C0C0), // Silver Gray
    scrim = Color(0xFF000000), // Black
    surfaceTint = Color(0xFF000000), // Black
    surfaceContainerLowest = Color(0xFFFFFFFF), // Material 3 surface tone 100
    surfaceContainerLow = Color(0xFFF7F2FA), // Material 3 surface tone 96
    surfaceContainer = Color(0xFFF3EDF7), // Material 3 surface tone 94
    surfaceContainerHigh = Color(0xFFECE6F0), // Material 3 surface tone 92
    surfaceContainerHighest = Color(0xFFE6E0E9) // Material 3 surface tone 90
)

// Dark color scheme with color comments
private val DarkColor = darkColorScheme(
    primary = Color(0xFFC0C0C0), // Silver Gray
    onPrimary = Color(0xFF303030), // Dark Gray
    primaryContainer = Color(0xFF474747), // Gray
    onPrimaryContainer = Color(0xFFE0E0E0), // Light Gray
    secondary = Color(0xFFF97910), // Orange
    onSecondary = Color(0xFF4E2600), // Dark Brown
    secondaryContainer = Color(0xFF6F3800), // Brown
    onSecondaryContainer = Color(0xFFFFE8D6), // Pale Orange
    tertiary = Color(0xFF83D6B5), // Mint Green
    onTertiary = Color(0xFF00382E), // Dark Teal
    tertiaryContainer = Color(0xFF005143), // Teal
    onTertiaryContainer = Color(0xFFA0F2D0), // Light Green
    error = Color(0xFFFFB4AB), // Light Red
    errorContainer = Color(0xFF93000A), // Dark Red
    onError = Color(0xFF690005), // Deep Red
    onErrorContainer = Color(0xFFFFDAD6), // Light Red
    background = Color(0xFF141218), // Material 3 surface tone 6
    onBackground = Color(0xFFE6E0E9), // Material 3 on-surface
    surface = Color(0xFF141218), // Material 3 surface tone 6
    onSurface = Color(0xFFE6E0E9), // Material 3 on-surface
    surfaceVariant = Color(0xFF49454F), // Dark Gray
    onSurfaceVariant = Color(0xFFCAC4D0), // Light Gray
    outline = Color(0xFF938F99), // Grayish Purple
    outlineVariant = Color(0xFF49454F), // Dark Gray
    inverseSurface = Color(0xFFE6E1E5), // Light Gray
    inverseOnSurface = Color(0xFF141218), // Material 3 surface tone 6
    inversePrimary = Color(0xFF000000), // Black
    scrim = Color(0xFF000000), // Black
    surfaceTint = Color(0xFFC0C0C0), // Silver Gray
    surfaceContainerLowest = Color(0xFF0F0D13), // Material 3 surface tone 4
    surfaceContainerLow = Color(0xFF1D1B20), // Material 3 surface tone 10
    surfaceContainer = Color(0xFF211F26), // Material 3 surface tone 12
    surfaceContainerHigh = Color(0xFF2B2930), // Material 3 surface tone 17
    surfaceContainerHighest = Color(0xFF36343B) // Material 3 surface tone 22
)

/**
 * Semantic colors used across the app (toasts, dividers, ping state, etc.)
 */
@Immutable
data class AppSemanticColors(
    val pingBad: Color,
    val divider: Color,
    val toastBackground: Color,
    val toastSuccess: Color,
    val toastError: Color,
    val toastInfo: Color,
    val toastContent: Color,
    val onCameraPreview: Color
)

private val LightSemanticColors = AppSemanticColors(
    pingBad = Color(0xFFFF0099),   // Pink Red
    divider = Color(0xFFE0E0E0),    // Light Gray
    toastBackground = Color(0xB3353A3E), // Dark Gray (70%)
    toastSuccess = Color(0xB3388E3C), // Green (70%)
    toastError = Color(0xB3D50000),   // Red (70%)
    toastInfo = Color(0xB33F51B5),    // Indigo Blue (70%)
    toastContent = Color.White,      // White
    onCameraPreview = Color.White
)

private val DarkSemanticColors = AppSemanticColors(
    pingBad = Color(0xFFFF0099),
    divider = Color(0xFF424242),
    toastBackground = Color(0xB34A4F54),
    toastSuccess = Color(0xB3388E3C),
    toastError = Color(0xB3D50000),
    toastInfo = Color(0xB33F51B5),
    toastContent = Color.White,
    onCameraPreview = Color.White
)

// Additional global color constants (used elsewhere in the app)
val colorConfigType = Color(0xFFF97910) // Orange
val colorFabActive = Color(0xFFF97910)  // Orange

// Composition locals
val LocalAppColors = staticCompositionLocalOf { LightSemanticColors }
val LocalDarkTheme = staticCompositionLocalOf { false }

/**
 * UI-facing facade over [ThemeStore]. Kept as an object so existing call sites (application
 * bootstrap, settings screen) stay valid; the instance itself comes from the Hilt graph.
 */
object ThemeManager {
    private val store: ThemeStore by lazy {
        PlatformDependencies.themeStore(AngApplication.application)
    }

    val mode: StateFlow<AppThemeMode> get() = store.themeMode
    val dynamicColorEnabled: StateFlow<Boolean> get() = store.dynamicColorEnabled
    val isDynamicColorSupported: Boolean get() = store.isDynamicColorSupported

    fun setMode(mode: AppThemeMode) = store.setThemeModeAsync(mode)

    fun setDynamicColorEnabled(enabled: Boolean) = store.setDynamicColorEnabledAsync(enabled)

    fun refresh() = store.refresh()
}

/**
 * Resolve whether dark theme should be applied based on user preference and system setting.
 */
@Composable
fun resolveDarkTheme(): Boolean {
    val systemDark = isSystemInDarkTheme()
    if (LocalInspectionMode.current) return systemDark
    val mode by ThemeManager.mode.collectAsStateWithLifecycle()
    return when (mode) {
        AppThemeMode.Light -> false
        AppThemeMode.Dark -> true
        AppThemeMode.System -> systemDark
    }
}

/**
 * App theme composable that provides MaterialTheme, semantic colors, and snackbar support.
 *
 * Monet dynamic color is opt-in and silently ignored below Android 12; the semantic palette
 * (toasts, dividers, ping colors) stays brand-owned in both cases.
 */
@Composable
fun AppTheme(
    darkTheme: Boolean = resolveDarkTheme(),
    configureSystemBars: Boolean = true,
    content: @Composable () -> Unit
) {
    val inspectionMode = LocalInspectionMode.current
    val dynamicColor = !inspectionMode && ThemeManager.dynamicColorEnabled.collectAsStateWithLifecycle().value
    AppThemeContent(darkTheme, dynamicColor, configureSystemBars && !inspectionMode, content)
}

@Composable
private fun AppThemeContent(
    darkTheme: Boolean,
    dynamicColor: Boolean,
    configureSystemBars: Boolean,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val useDynamicColor = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colorScheme = remember(useDynamicColor, darkTheme, context) {
        when {
            useDynamicColor && darkTheme -> dynamicDarkColorScheme(context)
            useDynamicColor -> dynamicLightColorScheme(context)
            darkTheme -> DarkColor
            else -> LightColor
        }
    }
    val semanticColors = if (darkTheme) DarkSemanticColors else LightSemanticColors
    val snackbarController = rememberAppSnackbarController()
    val view = LocalView.current

    if (configureSystemBars && !view.isInEditMode) {
        LaunchedEffect(view, darkTheme) {
            val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalDarkTheme provides darkTheme,
        LocalAppColors provides semanticColors,
        LocalAppSnackbar provides snackbarController,
        LocalRippleThemeConfiguration provides RippleDefaults.InsetFocusRingThemeConfiguration
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (!LocalInspectionMode.current) AppSnackbarBridge(controller = snackbarController)
                content()
                AppSnackbarHost(hostState = snackbarController.hostState)
            }
        }
    }
}

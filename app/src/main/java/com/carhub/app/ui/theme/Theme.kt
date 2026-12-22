package com.carhub.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// CarHub Dark Cockpit (Tesla Dark Neumorphism + Sentry Matte Obsidian) & High-Contrast Daylight Anti-Glare
val EmeraldPrimaryLight = Color(0xFF15803D)
val EmeraldPrimaryDark = Color(0xFF22C55E)
val TealSecondaryLight = Color(0xFF0284C7)
val TealSecondaryDark = Color(0xFF38BDF8)
val AmberWarning = Color(0xFFF59E0B)
val RoseAlert = Color(0xFFEF4444)

private val DarkColors = darkColorScheme(
    primary = EmeraldPrimaryDark,
    onPrimary = Color(0xFF06251B),
    primaryContainer = Color(0xFF13362A),
    onPrimaryContainer = Color(0xFFECFDF5),
    secondary = TealSecondaryDark,
    onSecondary = Color(0xFF061A26),
    secondaryContainer = Color(0xFF102438),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFFF59E0B),
    tertiaryContainer = Color(0xFF2A1D17),
    onTertiaryContainer = Color(0xFFFFEDD5),
    background = Color(0xFF09100E),
    surface = Color(0xFF121C19),
    surfaceVariant = Color(0xFF172420),
    onBackground = Color(0xFFECFDF5),
    onSurface = Color(0xFFECFDF5),
    onSurfaceVariant = Color(0xFFA7C4B6),
    outline = Color(0xFF23332C),
    error = Color(0xFFEF4444),
    errorContainer = Color(0xFF450A14),
    onErrorContainer = Color(0xFFFFE4E6),
)

private val LightColors = lightColorScheme(
    primary = EmeraldPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCBF0D2),
    onPrimaryContainer = Color(0xFF10231C),
    secondary = TealSecondaryLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCEEFF),
    onSecondaryContainer = Color(0xFF0F2540),
    tertiary = Color(0xFFD97706),
    tertiaryContainer = Color(0xFFFFE7D1),
    onTertiaryContainer = Color(0xFF2E1D12),
    background = Color(0xFFF5F8F6),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFEDF3EF),
    onBackground = Color(0xFF10231C),
    onSurface = Color(0xFF10231C),
    onSurfaceVariant = Color(0xFF476356),
    outline = Color(0xFFCBD8D1),
    error = RoseAlert,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun CarHubTheme(
    themeMode: String = "system",
    preferDarkForCar: Boolean = false,
    isAutomotiveScreen: Boolean = false,
    darkTheme: Boolean = when (themeMode) {
        "dark" -> true
        "light" -> false
        // In-Car Head Unit / Android Auto follows vehicle headlight ILL day/night state (isSystemInDarkTheme());
        // Mobile Phone defaults to Dark Cockpit theme ("โทนดำ Design ที่ส่งไป").
        else -> if (isAutomotiveScreen) isSystemInDarkTheme() else if (preferDarkForCar) true else true
    },
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}

package com.wizscreensync.app.ui.theme

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext

/**
 * Dynamic Material You dark theme that smoothly adapts its tonal palette
 * to the active bulb/sync color (works on Android TV 9+ as well as Android 12+ phones).
 */
@Composable
fun WizScreenSyncTheme(
    seedColor: Color = WizAccent,
    useSystemDynamic: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current

    // Keep seed color readable in dark Material You surfaces
    val safeSeed = remember(seedColor) {
        val lum = seedColor.luminance()
        when {
            lum < 0.04f -> WizAccent
            lum > 0.88f -> lerp(seedColor, WizAccent, 0.45f)
            else -> seedColor
        }
    }

    val animPrimary by animateColorAsState(
        targetValue = lerp(safeSeed, Color.White, 0.22f),
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "m3_primary"
    )
    val animContainer by animateColorAsState(
        targetValue = lerp(safeSeed, Color.Black, 0.68f),
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "m3_container"
    )
    val animSurfaceTint by animateColorAsState(
        targetValue = lerp(WizSurface, safeSeed, 0.06f),
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "m3_surface"
    )
    val animSurfaceVariant by animateColorAsState(
        targetValue = lerp(WizSurfaceVariant, safeSeed, 0.09f),
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "m3_surface_var"
    )

    val colorScheme = if (useSystemDynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && seedColor == WizAccent) {
        dynamicDarkColorScheme(context).copy(
            background = WizDarkBackground,
            surface = animSurfaceTint,
            surfaceVariant = animSurfaceVariant
        )
    } else {
        darkColorScheme(
            primary = animPrimary,
            onPrimary = if (animPrimary.luminance() > 0.55f) Color(0xFF0E0E14) else Color.White,
            primaryContainer = animContainer,
            onPrimaryContainer = Color.White,
            secondary = lerp(animPrimary, WizAmber, 0.3f),
            onSecondary = Color.Black,
            secondaryContainer = lerp(animContainer, WizSurfaceVariant, 0.5f),
            onSecondaryContainer = WizTextPrimary,
            background = WizDarkBackground,
            onBackground = WizTextPrimary,
            surface = animSurfaceTint,
            onSurface = WizTextPrimary,
            surfaceVariant = animSurfaceVariant,
            onSurfaceVariant = WizTextSecondary,
            outline = lerp(WizOutline, safeSeed, 0.22f),
            error = WizRed,
            onError = Color.White
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = WizTypography,
        content = content
    )
}

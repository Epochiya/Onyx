package app.onyx.camera.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import app.onyx.camera.data.Accent
import app.onyx.camera.data.ThemeMode

@Immutable
data class OnyxColors(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val line: Color,
    val text: Color,
    val textDim: Color,
    val textFaint: Color,
    val accent: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val glass: Color,
    val viewfinder: Color,
)

val LocalOnyx = staticCompositionLocalOf { dark(Accent.WHITE) }

private fun dark(a: Accent) = OnyxColors(
    isDark = true,
    bg = Color(0xFF000000), // true black
    // Neutral greys: no tint, so white light reads clean on black.
    surface = Color(0xFF121214),
    surface2 = Color(0xFF1C1C1F),
    line = Color(0xFF2C2C30),
    text = Color(0xFFF2F2F3),
    textDim = Color(0xFFBDBDC2),
    textFaint = Color(0xFF8E8E94),
    accent = Color(a.dark),
    onAccent = if (a == Accent.WHITE) Color(0xFF000000) else Color(0xFF06272C),
    accentSoft = Color(a.dark).copy(alpha = if (a == Accent.WHITE) 0.12f else 0.16f),
    glass = Color(0xD9101012),
    viewfinder = Color(0xFF0A0A0B),
)

private fun light(a: Accent) = OnyxColors(
    isDark = false,
    bg = Color(0xFFEEF1F5),
    surface = Color(0xFFFFFFFF),
    surface2 = Color(0xFFEEF1F5),
    line = Color(0xFFD3D9DD),
    text = Color(0xFF141A1D),
    textDim = Color(0xFF4A565B),
    textFaint = Color(0xFF5B686D),
    accent = Color(a.light),
    onAccent = Color(0xFFFFFFFF),
    accentSoft = Color(a.light).copy(alpha = 0.12f),
    glass = Color(0xF2FFFFFF),
    viewfinder = Color(0xFF0B0E10),
)

/** Shared motion language: quick, springy, never sluggish. */
object Motion {
    fun <T> snappy(): SpringSpec<T> = spring(dampingRatio = 0.78f, stiffness = 650f)
    fun <T> bouncy(): SpringSpec<T> = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 500f)
    fun <T> gentle(): SpringSpec<T> = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
    val sheet = spring<IntOffset>(dampingRatio = 0.82f, stiffness = 520f)
    fun <T> fade(ms: Int = 180) = tween<T>(ms)
}

@Composable
fun OnyxTheme(mode: ThemeMode, accent: Accent, content: @Composable () -> Unit) {
    val darkMode = when (mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val target = if (darkMode) dark(accent) else light(accent)
    // Theme and accent changes cross-fade instead of snapping.
    val bg by animateColorAsState(target.bg, tween(350), label = "bg")
    val surface by animateColorAsState(target.surface, tween(350), label = "surface")
    val surface2 by animateColorAsState(target.surface2, tween(350), label = "surface2")
    val text by animateColorAsState(target.text, tween(350), label = "text")
    val accentC by animateColorAsState(target.accent, tween(350), label = "accent")
    val colors = target.copy(bg = bg, surface = surface, surface2 = surface2, text = text, accent = accentC)

    val scheme = if (darkMode) darkColorScheme(
        primary = colors.accent, onPrimary = colors.onAccent, background = colors.bg,
        surface = colors.surface, onSurface = colors.text, onBackground = colors.text,
    ) else lightColorScheme(
        primary = colors.accent, onPrimary = colors.onAccent, background = colors.bg,
        surface = colors.surface, onSurface = colors.text, onBackground = colors.text,
    )
    CompositionLocalProvider(LocalOnyx provides colors) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

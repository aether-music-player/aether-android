package io.github.aethermusic.android.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import io.github.aethermusic.android.R
import io.github.aethermusic.android.core.ThemeMode

/** The web UI's `--app-*` tokens (webui/src/assets/scss/_variables.scss), under the same names. */
@Immutable
data class AetherColors(
    val dark: Boolean,
    val background: Color,
    val surface: Color,
    val surface2: Color,
    val subtle: Color,
    val border: Color,
    val text: Color,
    val textDim: Color,
    val accent: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val danger: Color,
    val listSubtitle: Color,
    val navBackground: Color,
    val brandAccent: Color,
    val playerBackground: Color,
    val playerText: Color,
    val playerDim: Color,
    val playerTrack: Color,
)

private val Light = AetherColors(
    dark = false,
    background = Color(0xFFE7EAEE),
    surface = Color(0xFFF4F6F8),
    surface2 = Color(0xFFFFFFFF),
    subtle = Color(0xFFE9ECF0),
    border = Color(0xFFDDE2E8),
    text = Color(0xFF1B2430),
    textDim = Color(0xFF67727F),
    accent = Color(0xFF0E9BB5),
    onAccent = Color.White,
    accentSoft = Color(0xFF0E9BB5).copy(alpha = 0.12f),
    danger = Color(0xFFB91C1C),
    listSubtitle = Color(0xFF14657A),
    navBackground = Color(0xFF1B2430),
    brandAccent = Color(0xFF0E9BB5),
    playerBackground = Color(0xFF141B24),
    playerText = Color(0xFFD3DAE2),
    playerDim = Color(0xFF8793A0),
    playerTrack = Color.White.copy(alpha = 0.18f),
)

private val Dark = AetherColors(
    dark = true,
    background = Color(0xFF0D1117),
    surface = Color(0xFF141B24),
    surface2 = Color(0xFF1A222E),
    subtle = Color(0xFF1C2632),
    border = Color(0xFF2C3747),
    text = Color(0xFFD7DEE6),
    textDim = Color(0xFF8B97A4),
    accent = Color(0xFF2FD3EF),
    onAccent = Color(0xFF1F2937),
    accentSoft = Color(0xFF2FD3EF).copy(alpha = 0.16f),
    danger = Color(0xFFF87171),
    listSubtitle = Color(0xFF51D5ED),
    navBackground = Color(0xFF0A0E13),
    brandAccent = Color(0xFF2FD3EF),
    playerBackground = Color(0xFF080B10),
    playerText = Color(0xFFD7DEE6),
    playerDim = Color(0xFF7F8B98),
    playerTrack = Color.White.copy(alpha = 0.14f),
)

private val Winamp = Dark.copy(
    background = Color(0xFF120F1B),
    surface = Color(0xFF201E31),
    surface2 = Color(0xFF2B3044),
    subtle = Color(0xFF363553),
    border = Color(0xFF3D3A54),
    text = Color(0xFFFFFFEC),
    textDim = Color(0xFF9A96B5),
    accent = Color(0xFF00FF00),
    onAccent = Color(0xFF001400),
    accentSoft = Color(0xFF00FF00).copy(alpha = 0.14f),
    listSubtitle = Color(0xFF33FF2F),
    navBackground = Color(0xFF201E31),
    brandAccent = Color(0xFFFDF234),
    playerBackground = Color.Black,
    playerText = Color(0xFF00FF00),
    playerDim = Color(0xFF009C00),
    playerTrack = Color(0xFF00FF00).copy(alpha = 0.22f),
)

private val Crt = Dark.copy(
    background = Color(0xFF040804),
    surface = Color(0xFF081008),
    surface2 = Color(0xFF0C180C),
    subtle = Color(0xFF0E1C0E),
    border = Color(0xFF1B3A1B),
    text = Color(0xFF33FF66),
    textDim = Color(0xFF1F9944),
    accent = Color(0xFF66FFAA),
    onAccent = Color(0xFF021208),
    accentSoft = Color(0xFF66FFAA).copy(alpha = 0.14f),
    listSubtitle = Color(0xFF5CFF9C),
    navBackground = Color(0xFF020502),
    brandAccent = Color(0xFF66FFAA),
    playerBackground = Color(0xFF010301),
    playerText = Color(0xFF33FF66),
    playerDim = Color(0xFF1F9944),
    playerTrack = Color(0xFF33FF66).copy(alpha = 0.2f),
)

private val LocalColors = staticCompositionLocalOf { Light }

object Aether {
    val colors: AetherColors
        @Composable get() = LocalColors.current
}

@OptIn(ExperimentalTextApi::class)
private val Inter = FontFamily(
    listOf(400, 500, 600, 700, 800).map { w ->
        Font(R.font.inter, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    },
)

private fun Typography.with(family: FontFamily): Typography {
    fun TextStyle.f() = copy(fontFamily = family, letterSpacing = 0.sp)
    return Typography(
        displayLarge.f(), displayMedium.f(), displaySmall.f(), headlineLarge.f(), headlineMedium.f(), headlineSmall.f(),
        titleLarge.f(), titleMedium.f(), titleSmall.f(), bodyLarge.f(), bodyMedium.f(), bodySmall.f(),
        labelLarge.f(), labelMedium.f(), labelSmall.f(),
    )
}

@Composable
fun AetherTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val colors = when (mode) {
        ThemeMode.Auto -> if (isSystemInDarkTheme()) Dark else Light
        ThemeMode.Light -> Light
        ThemeMode.Dark -> Dark
        ThemeMode.Winamp -> Winamp
        ThemeMode.Crt -> Crt
    }
    val view = LocalView.current
    LaunchedEffect(colors.dark) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !colors.dark
    }
    CompositionLocalProvider(LocalColors provides colors) { MaterialColors(colors, content) }
}

/** The dark palette, for surfaces that stay dark in every theme: the player and the login. */
@Composable
fun PlayerColors(content: @Composable () -> Unit) {
    val c = Aether.colors
    val colors = c.copy(
        dark = true,
        background = c.playerBackground,
        surface = c.playerBackground,
        surface2 = c.playerText.copy(alpha = 0.1f).compositeOver(c.playerBackground),
        subtle = c.playerText.copy(alpha = 0.12f).compositeOver(c.playerBackground),
        border = c.playerText.copy(alpha = 0.2f),
        text = c.playerText,
        textDim = c.playerDim,
        accentSoft = c.accent.copy(alpha = 0.2f),
    )
    CompositionLocalProvider(LocalColors provides colors) { MaterialColors(colors, content) }
}

/** Light status bar icons while this is on screen, for dark surfaces in a light theme. */
@Composable
fun LightStatusIcons() {
    val view = LocalView.current
    val dark = Aether.colors.dark
    DisposableEffect(dark) {
        val bars = (view.context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view) }
        val before = bars?.isAppearanceLightStatusBars
        bars?.isAppearanceLightStatusBars = false
        onDispose { if (before != null) bars.isAppearanceLightStatusBars = before }
    }
}

@Composable
fun LoginColors(content: @Composable () -> Unit) {
    LightStatusIcons()
    CompositionLocalProvider(LocalColors provides Dark) { MaterialColors(Dark, content) }
}

@Composable
private fun MaterialColors(c: AetherColors, content: @Composable () -> Unit) {
    val base = if (c.dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = c.accent,
            onPrimary = c.onAccent,
            primaryContainer = c.accentSoft.compositeOver(c.surface2),
            onPrimaryContainer = c.accent,
            secondaryContainer = c.accentSoft.compositeOver(c.surface2),
            onSecondaryContainer = c.accent,
            background = c.background,
            onBackground = c.text,
            surface = c.surface,
            onSurface = c.text,
            surfaceVariant = c.subtle,
            onSurfaceVariant = c.textDim,
            surfaceContainerLowest = c.surface,
            surfaceContainerLow = c.surface2,
            surfaceContainer = c.surface2,
            surfaceContainerHigh = c.surface2,
            surfaceContainerHighest = c.subtle,
            outline = c.textDim,
            outlineVariant = c.border,
            error = c.danger,
            surfaceTint = Color.Transparent,
        ),
        typography = MaterialTheme.typography.with(Inter),
        content = content,
    )
}

package com.arcinks.flaretune.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arcinks.flaretune.data.AppThemeMode

internal val LocalIsDarkTheme = staticCompositionLocalOf { false }

@Composable
internal fun isFlareDarkTheme(): Boolean = LocalIsDarkTheme.current

/**
 * Shared visual tokens for FlareTune Client.
 * Classic full-screen player tokens preserve a calm dark-ambient palette across themes.
 */
object FlareTokens {
    val SpaceXs = 4.dp
    val SpaceSm = 8.dp
    val SpaceMd = 12.dp
    val SpaceBase = 16.dp
    val SpaceLg = 20.dp
    val SpaceXl = 24.dp
    val Space2Xl = 32.dp
    val Space3Xl = 40.dp
    val Space4Xl = 48.dp
    val Space5Xl = 64.dp
    val Space6Xl = 80.dp

    val RadiusXs = 6.dp
    val RadiusSm = 8.dp
    val RadiusMd = 12.dp
    val RadiusLg = 16.dp
    val RadiusGlass = 20.dp
    val RadiusDock = 20.dp
    val DockHeight = 72.dp
    val WideDockHeight = 80.dp
    // Intentional compact height for single-hand phone density; keep labels >= 12.sp and icons >= 24.dp.
    val CompactNavHeight = 56.dp
    val CompactMiniPlayerHeight = 72.dp

    val TouchTargetMin = 48.dp
    val FloatingDockMaxWidth = 392.dp
    val WideNavWidth = 490.dp
    val WideMiniPlayerWidth = 354.dp
    val FloatingDockHorizontalPadding = 20.dp

    // Classic full-screen player palette (4-step pure-white vibrant alpha + fallback/scrim).
    val ClassicBase = Color(0xFF0C0D10)
    val ClassicSolidBase = Color(0xFF121318)
    val ClassicFallbackBase = Color(0xFF424242)
    val ClassicLegibilityScrim = Color(0xB3171717)
    val ClassicVibrantPrimary = Color(0xF0FFFFFF)
    val ClassicVibrantSecondary = Color(0x73FFFFFF)
    val ClassicVibrantTertiary = Color(0x2EFFFFFF)
    val ClassicVibrantQuaternary = Color(0x14FFFFFF)
    val ClassicTitle = ClassicVibrantPrimary
    val ClassicSubtitle = ClassicVibrantSecondary
    val ClassicTime = Color(0xA8FFFFFF)
    val ClassicIcon = Color(0xB8FFFFFF)
    val ClassicIconActive = Color.White
    val ClassicPlayGlyph = ClassicVibrantPrimary
    val ClassicTrackInactive = ClassicVibrantTertiary
    val ClassicTrackActive = Color.White

    // Unified hairline divider token matching YT Music's subtle 8% neutral contrast.
    @Composable
    fun dividerColor(dark: Boolean = isFlareDarkTheme()): Color =
        if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)

    // Restrained dark-background / white-foreground primary play & CTA tokens (avoid harsh white-bg/black-icon).
    @Composable
    fun primaryActionIconColors(dark: Boolean = isFlareDarkTheme()): IconButtonColors {
        val bg = if (dark) Color(0xFF28282B) else Color(0xFF18181B)
        val fg = Color(0xFFFAFAFA)
        return IconButtonDefaults.filledIconButtonColors(
            containerColor = bg,
            contentColor = fg,
            disabledContainerColor = bg.copy(alpha = 0.36f),
            disabledContentColor = fg.copy(alpha = 0.38f),
        )
    }

    @Composable
    fun primaryActionButtonColors(dark: Boolean = isFlareDarkTheme()): ButtonColors {
        val bg = if (dark) Color(0xFF28282B) else Color(0xFF18181B)
        val fg = Color(0xFFFAFAFA)
        return ButtonDefaults.buttonColors(
            containerColor = bg,
            contentColor = fg,
            disabledContainerColor = bg.copy(alpha = 0.36f),
            disabledContentColor = fg.copy(alpha = 0.38f),
        )
    }
}

/**
 * Clean floating dock surface with crisp legibility (no background text bleed-through),
 * restrained hairline rim, and soft elevation shadow.
 */
@Composable
fun Modifier.floatingDockSurface(
    shape: Shape = RoundedCornerShape(FlareTokens.RadiusDock),
    dark: Boolean = isFlareDarkTheme(),
    elevation: Dp = 8.dp,
): Modifier {
    val fill = if (dark) Color(0xFF181818) else Color(0xFFF3F4F6)
    val rim = if (dark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.06f)
    return this
        .shadow(
            elevation = elevation,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = if (dark) 0.36f else 0.12f),
            spotColor = Color.Black.copy(alpha = if (dark) 0.44f else 0.14f),
        )
        .clip(shape)
        .background(fill)
        .border(0.6.dp, rim, shape)
}

private val FlareTypography = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF18181B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF3F4F6),
    onPrimaryContainer = Color(0xFF18181B),
    secondary = Color(0xFF52525B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF3F4F6),
    onSecondaryContainer = Color(0xFF18181B),
    tertiary = Color(0xFF52525B),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF3F4F6),
    onTertiaryContainer = Color(0xFF18181B),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF18181B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF18181B),
    surfaceVariant = Color(0xFFEAECEF),
    onSurfaceVariant = Color(0xFF52525B),
    surfaceContainer = Color(0xFFF3F4F6),
    surfaceContainerHigh = Color(0xFFECEDF0),
    outline = Color(0xFFD4D4D8),
    outlineVariant = Color(0xFFE4E4E7),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFE4E4E7),
    onPrimary = Color(0xFF121212),
    primaryContainer = Color(0xFF181818),
    onPrimaryContainer = Color(0xFFFAFAFA),
    secondary = Color(0xFFA3A3A3),
    onSecondary = Color(0xFF030303),
    secondaryContainer = Color(0xFF181818),
    onSecondaryContainer = Color(0xFFFAFAFA),
    tertiary = Color(0xFFA3A3A3),
    onTertiary = Color(0xFF030303),
    tertiaryContainer = Color(0xFF181818),
    onTertiaryContainer = Color(0xFFFAFAFA),
    background = Color(0xFF030303),
    onBackground = Color(0xFFFAFAFA),
    surface = Color(0xFF030303),
    onSurface = Color(0xFFFAFAFA),
    surfaceVariant = Color(0xFF212121),
    onSurfaceVariant = Color(0xFFA3A3A3),
    surfaceContainer = Color(0xFF181818),
    surfaceContainerHigh = Color(0xFF1F1F1F),
    outline = Color(0xFF2E2E2E),
    outlineVariant = Color(0xFF242424),
)

/**
 * Root app theme. Content-derived cover colors are scoped strictly to NowPlaying and the wide
 * mini player; system wallpaper dynamic colors are intentionally not used as the default theme.
 */
@Composable
fun FlareTuneTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }
    CompositionLocalProvider(LocalIsDarkTheme provides dark) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = FlareTypography,
            content = content,
        )
    }
}

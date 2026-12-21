package app.burrow.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.burrow.android.R
import app.burrow.android.data.ThemeMode

/** Tokens from T3 Code mobile's default theme (zinc neutrals, blue accent). */
@Immutable
data class Tokens(
    val dark: Boolean,
    val screen: Color,
    /** Header and tab bar behind the rounded content sheet (T3 mobile). */
    val chrome: Color,
    val selected: Color,
    /** Raised thumb of a segmented control. */
    val thumb: Color,
    val card: Color,
    val groupedCard: Color,
    val foreground: Color,
    val foregroundSecondary: Color,
    val iconMuted: Color,
    val border: Color,
    val separator: Color,
    val primary: Color,
    val onPrimary: Color,
    val danger: Color,
    val dangerForeground: Color,
    val warning: Color,
    val warningForeground: Color,
    val update: Color,
    val updateForeground: Color,
    val search: Color,
    val switchTrackOff: Color,
    val switchThumbOff: Color,
    val success: Color,
    val successForeground: Color,
)

val LightTokens = Tokens(
    dark = false,
    screen = Color(0xFFFCFCFC),
    chrome = Color(0xFFF1F1F2),
    selected = Color(0xFFE2E2E5),
    thumb = Color(0xFFFFFFFF),
    card = Color(0xFFFFFFFF),
    groupedCard = Color(0xFFF4F4F5),
    foreground = Color(0xFF27272A),
    foregroundSecondary = Color(0xFF6F6F79),
    iconMuted = Color(0xFF71717B),
    border = Color(0xFFE4E4E7),
    separator = Color(0x8CE4E4E7),
    primary = Color(0xFF1B4ED8),
    onPrimary = Color.White,
    danger = Color(0xFFFCEBEC),
    dangerForeground = Color(0xFFC10007),
    warning = Color(0xFFFCF4E8),
    warningForeground = Color(0xFFBB4D00),
    update = Color(0xFFE0E6F7),
    updateForeground = Color(0xFF1B4ED8),
    search = Color(0xFFF4F4F5),
    switchTrackOff = Color(0xFFE4E4E7),
    switchThumbOff = Color(0xFF71717B),
    success = Color(0xFFE6F4EA),
    successForeground = Color(0xFF00803C),
)

val DarkTokens = Tokens(
    dark = true,
    screen = Color(0xFF0A0A0A),
    chrome = Color(0xFF181818),
    selected = Color(0xFF2C2C2C),
    thumb = Color(0xFF55565A),
    card = Color(0xFF111111),
    groupedCard = Color(0xFF1A1B1B),
    foreground = Color(0xFFF5F5F5),
    foregroundSecondary = Color(0xFF838383),
    iconMuted = Color(0xFF818181),
    border = Color(0xFF191919),
    separator = Color(0x8C2A2A2A),
    primary = Color(0xFF346BF1),
    onPrimary = Color.White,
    danger = Color(0xFF301214),
    dangerForeground = Color(0xFFFF6467),
    warning = Color(0xFF312108),
    warningForeground = Color(0xFFFFB900),
    update = Color(0xFF121B34),
    updateForeground = Color(0xFF51A2FF),
    search = Color(0xFF1A1B1B),
    switchTrackOff = Color(0xFF2A2A2A),
    switchThumbOff = Color(0xFF818181),
    success = Color(0xFF0D2618),
    successForeground = Color(0xFF4ADE80),
)

val DmSans = FontFamily(
    Font(R.font.dmsans_regular, FontWeight.Normal),
    Font(R.font.dmsans_medium, FontWeight.Medium),
    Font(R.font.dmsans_semibold, FontWeight.SemiBold),
    Font(R.font.dmsans_bold, FontWeight.Bold),
)

/** T3 mobile type scale (global.css). */
@Immutable
object Type {
    val title = TextStyle(fontFamily = DmSans, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp)
    val heading = TextStyle(fontFamily = DmSans, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 28.sp)
    val body = TextStyle(fontFamily = DmSans, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp)
    val bodyMedium = body.copy(fontWeight = FontWeight.Medium)
    val sm = TextStyle(fontFamily = DmSans, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 19.sp)
    val smMedium = sm.copy(fontWeight = FontWeight.Medium)
    val footnote = TextStyle(fontFamily = DmSans, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 17.sp)
    val caption = TextStyle(fontFamily = DmSans, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp)
}

object Shape {
    /** MOBILE_SHAPE.group.android */
    val group = 28.dp
    val row = 56.dp
}

val LocalTokens = staticCompositionLocalOf { LightTokens }

@Composable
fun B00mTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val t = if (dark) DarkTokens else LightTokens
    val scheme = if (dark) {
        darkColorScheme(
            primary = t.primary, onPrimary = t.onPrimary, background = t.screen, surface = t.screen,
            onBackground = t.foreground, onSurface = t.foreground, surfaceContainerHigh = t.groupedCard,
            surfaceContainer = t.groupedCard, outline = t.border, error = t.dangerForeground,
        )
    } else {
        lightColorScheme(
            primary = t.primary, onPrimary = t.onPrimary, background = t.screen, surface = t.screen,
            onBackground = t.foreground, onSurface = t.foreground, surfaceContainerHigh = t.groupedCard,
            surfaceContainer = t.groupedCard, outline = t.border, error = t.dangerForeground,
        )
    }
    CompositionLocalProvider(LocalTokens provides t) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

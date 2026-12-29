package ai.muse.switcher.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object MuseColors {
    val BgStart = Color(0xFFF6F7FF)
    val BgEnd = Color(0xFFECEFFF)
    val CardBg = Color(0xEFFFFFFF)
    val CardBorder = Color(0xFFFFFFFF)
    val SubtleBorder = Color(0xFFE5E7F5)
    val AccentBlue = Color(0xFF0082FA)
    val AccentBlueSoft = Color(0x180082FA)
    val TextPrimary = Color(0xFF1F2937)
    val TextMuted = Color(0xFF6B7280)
    val StatusGreen = Color(0xFF16A34A)
    val StatusGreenSoft = Color(0x1A16A34A)
    val StatusAmber = Color(0xFFD97706)
    val StatusAmberSoft = Color(0x1AD97706)
    val StatusRed = Color(0xFFD1382E)
    val StatusRedSoft = Color(0x1AD1382E)
    val DotIdle = Color(0xFFCBD5E1)
    val SelectedCardBg = Color(0xFFF0F7FF)
    val SiteMuse = Color(0xFF006BE0)
    val SiteMuseSoft = Color(0x1F006BE0)
    val SiteGoogle = Color(0xFF6E47D9)
    val SiteGoogleSoft = Color(0x1F6E47D9)
    val SiteAgy = Color(0xFF0D9488)
    val SiteAgySoft = Color(0x1F0D9488)
    val SiteMail = Color(0xFF64748B)
    val SiteMailSoft = Color(0x1F64748B)
}

private val LightColors = lightColorScheme(
    primary = MuseColors.AccentBlue,
    onPrimary = Color.White,
    secondary = MuseColors.StatusGreen,
    background = MuseColors.BgStart,
    surface = Color.White,
    onBackground = MuseColors.TextPrimary,
    onSurface = MuseColors.TextPrimary,
    error = MuseColors.StatusRed
)

@Composable
fun MuseSwitcherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColors,
        content = content
    )
}

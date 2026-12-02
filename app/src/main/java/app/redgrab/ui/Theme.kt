package app.redgrab.ui

import app.redgrab.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Typography
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em

val LocalAppTheme = staticCompositionLocalOf { AppThemes.default }

/** Theme-aware highlight colours used across the app. */
val RgRed: Color @Composable @ReadOnlyComposable get() = LocalAppTheme.current.accent
val RgGreen: Color @Composable @ReadOnlyComposable get() = LocalAppTheme.current.saved
val RgAmber: Color @Composable @ReadOnlyComposable get() = LocalAppTheme.current.warning
val RgPurple: Color @Composable @ReadOnlyComposable get() = LocalAppTheme.current.edited

/** The look a theme carries besides its colours. */
val look: Look @Composable @ReadOnlyComposable get() = LocalAppTheme.current.look

/** Material's type scale with a look's lettering: its label face on labels (buttons, chips, tabs), its title face on titles. */
private fun typography(l: Look): Typography {
    val base = Typography()
    if (l.label == null && l.title == null && l.tracking == 0f) return base
    fun TextStyle.label() = copy(fontFamily = l.label ?: fontFamily, fontWeight = FontWeight.Medium, fontSize = fontSize * l.labelScale,
        letterSpacing = if (l.tracking != 0f) l.tracking.em else if (l.label != null) 0.em else letterSpacing)
    fun TextStyle.title() = copy(fontFamily = l.title ?: fontFamily, fontWeight = if (l.title != null) FontWeight.SemiBold else fontWeight)
    return base.copy(
        labelLarge = base.labelLarge.label(), labelMedium = base.labelMedium.label(), labelSmall = base.labelSmall.label(),
        titleLarge = base.titleLarge.title(), titleMedium = base.titleMedium.title(), headlineSmall = base.headlineSmall.title(),
    )
}

@Composable
fun RedGrabTheme(themeId: String? = null, content: @Composable () -> Unit) {
    val theme = AppThemes.byId(themeId)
    CompositionLocalProvider(LocalAppTheme provides theme) {
        MaterialTheme(colorScheme = theme.colors, typography = remember(theme.look) { typography(theme.look) }, content = content)
    }
}

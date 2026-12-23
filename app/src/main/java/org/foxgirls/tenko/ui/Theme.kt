package org.foxgirls.tenko.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import org.foxgirls.tenko.R
import org.foxgirls.tenko.data.Look

/** The roles of shadcn, in the colours of a listening room at night, or by day. */
@Immutable
data class Colors(
  val dark: Boolean, val background: Color, val foreground: Color, val card: Color, val popover: Color, val primary: Color, val onPrimary: Color,
  val secondary: Color, val muted: Color, val soft: Color, val destructive: Color, val border: Color, val input: Color, val ring: Color,
  /** The accent where it is a line or a sign: progress, curves */
  val lamp: Color,
)
private val Night = Colors(
  true, Color(0xFF0E0D0C), Color(0xFFF6F3EE), Color(0xFF181614), Color(0xFF1D1B19), Color(0xFFF6F3EE), Color(0xFF12110F), Color(0xFF262320), Color(0xFF201E1B),
  Color(0xFFACA69C), Color(0xFFEF5A5F), Color(0xFF282522), Color(0xFF48433D), Color(0xFF8A837A), Color(0xFFF0B14A),
)
private val Day = Colors(
  false, Color(0xFFFAFAFA), Color(0xFF171614), Color.White, Color.White, Color(0xFF171614), Color(0xFFFAFAFA), Color(0xFFECECEB), Color(0xFFF1F1F0),
  Color(0xFF63605B), Color(0xFFC62F35), Color(0xFFE4E3E1), Color(0xFFB9B6B1), Color(0xFF8A867F), Color(0xFF9A6200),
)

private val LocalColors = staticCompositionLocalOf { Night }
/** The colours of the current theme. */
val c: Colors @Composable get() = LocalColors.current

private val Hanken = FontFamily(Font(R.font.hanken_regular), Font(R.font.hanken_medium, FontWeight.Medium), Font(R.font.hanken_semibold, FontWeight.SemiBold))
private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, spacing: TextUnit = 0.em) = TextStyle(
  fontFamily = Hanken, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing,
  lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)
/** The same signs are drawn differently in Chinese and in Japanese. */
val JAPANESE = androidx.compose.ui.text.intl.LocaleList("ja")

object T {
  val display = style(28, 34, FontWeight.SemiBold, (-0.02).em)
  val title = style(22, 28, FontWeight.SemiBold, (-0.015).em)
  val section = style(18, 24, FontWeight.SemiBold, (-0.01).em)
  val body = style(15, 21)
  val strong = style(15, 21, FontWeight.Medium)
  val small = style(13, 18)
  val tiny = style(12, 16)
  /** Figures that count along or stand below each other */
  val figures = small.copy(fontFeatureSettings = "tnum")
}

@Composable
fun isDark(look: Look) = when (look) { Look.SYSTEM -> isSystemInDarkTheme(); Look.LIGHT -> false; else -> true }

@Composable
fun Theme(look: Look, accent: Int, content: @Composable () -> Unit) {
  val base = if (!isDark(look)) Day else if (look == Look.BLACK) Night.copy(background = Color.Black, card = Color(0xFF121110)) else Night
  // A colour that would vanish on the ground is made lighter or darker, just enough.
  val k = androidx.compose.runtime.remember(base, accent) {
    val fill = Color(accent or 0xFF000000.toInt()).let { if (contrast(it, base.background) >= 3) it else readable(it, base.background, 3.0) }
    base.copy(primary = fill, onPrimary = inkOn(fill), lamp = if (contrast(fill, base.background) >= 4.5) fill else readable(fill, base.background))
  }
  val scheme = (if (k.dark) darkColorScheme() else lightColorScheme()).copy(
    primary = k.primary, onPrimary = k.onPrimary, background = k.background, onBackground = k.foreground, surface = k.background, onSurface = k.foreground,
    surfaceContainerLow = k.popover, surfaceContainer = k.popover, surfaceContainerHigh = k.popover, onSurfaceVariant = k.soft, outline = k.input, error = k.destructive,
  )
  MaterialTheme(scheme) {
    CompositionLocalProvider(LocalColors provides k, LocalContentColor provides k.foreground, androidx.compose.material3.LocalTextStyle provides T.body, content = content)
  }
}

fun contrast(a: Color, b: Color) = ColorUtils.calculateContrast(a.toArgb(), b.toArgb())
/** Moves the lightness until the colour stands out against [ground] by at least [least] to 1. */
fun readable(color: Color, ground: Color, least: Double = 4.5): Color {
  val hsl = FloatArray(3).also { ColorUtils.colorToHSL(color.toArgb(), it) }
  hsl[1] = minOf(hsl[1], 0.85f)
  val up = ColorUtils.calculateLuminance(ground.toArgb()) < 0.2
  repeat(41) {
    val x = ColorUtils.HSLToColor(hsl)
    if (ColorUtils.calculateContrast(x, ground.toArgb()) >= least) return Color(x)
    hsl[2] = (hsl[2] + if (up) 0.025f else -0.025f).coerceIn(0.03f, 0.97f)
  }
  return if (up) Color.White else Color.Black
}
fun inkOn(color: Color): Color {
  val dark = Color(0xFF141210)
  return if (ColorUtils.calculateContrast(dark.toArgb(), color.toArgb()) >= ColorUtils.calculateContrast(Color.White.toArgb(), color.toArgb())) dark else Color.White
}

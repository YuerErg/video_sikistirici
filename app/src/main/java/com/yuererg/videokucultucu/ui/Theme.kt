package com.yuererg.videokucultucu.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuererg.videokucultucu.R

private fun manrope(weight: FontWeight) = Font(
    R.font.manrope, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

private val Manrope = FontFamily(
    manrope(FontWeight.Medium), manrope(FontWeight.SemiBold), manrope(FontWeight.Bold), manrope(FontWeight.ExtraBold),
)

private fun style(size: Int, line: Int, weight: FontWeight, spacing: Double = 0.0) =
    TextStyle(fontFamily = Manrope, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing.sp)

private val type = Typography(
    displaySmall = style(44, 48, FontWeight.ExtraBold, -1.2),
    headlineMedium = style(26, 32, FontWeight.ExtraBold, -0.5),
    titleLarge = style(20, 26, FontWeight.ExtraBold, -0.2),
    titleMedium = style(16, 22, FontWeight.Bold),
    titleSmall = style(14, 20, FontWeight.Bold),
    bodyLarge = style(16, 24, FontWeight.Medium),
    bodyMedium = style(14, 20, FontWeight.Medium),
    bodySmall = style(12, 17, FontWeight.Medium),
    labelLarge = style(15, 20, FontWeight.Bold),
    labelMedium = style(12, 16, FontWeight.Bold),
    labelSmall = style(11, 14, FontWeight.Bold),
)

private val light = lightColorScheme(
    primary = Color(0xFF0B6E47),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCBEBD9),
    onPrimaryContainer = Color(0xFF05311F),
    secondaryContainer = Color(0xFFDCE9E0),
    onSecondaryContainer = Color(0xFF16281E),
    background = Color(0xFFF3F6F2),
    onBackground = Color(0xFF141B17),
    surface = Color(0xFFF3F6F2),
    onSurface = Color(0xFF141B17),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFE6ECE6),
    onSurfaceVariant = Color(0xFF56625B),
    outlineVariant = Color(0xFFD5DDD6),
    error = Color(0xFFB3261E),
)

private val dark = darkColorScheme(
    primary = Color(0xFF5CD69B),
    onPrimary = Color(0xFF00301C),
    primaryContainer = Color(0xFF14432E),
    onPrimaryContainer = Color(0xFFC6F3DA),
    secondaryContainer = Color(0xFF263A2F),
    onSecondaryContainer = Color(0xFFD3E8DB),
    background = Color(0xFF0E1310),
    onBackground = Color(0xFFE6ECE7),
    surface = Color(0xFF0E1310),
    onSurface = Color(0xFFE6ECE7),
    surfaceContainer = Color(0xFF181F1B),
    surfaceContainerHigh = Color(0xFF252E28),
    onSurfaceVariant = Color(0xFF9DAAA2),
    outlineVariant = Color(0xFF2E3832),
    error = Color(0xFFFFB4AB),
)

/** Dosya boyutunun rengi: küçük yeşil, orta kehribar, en büyükler mercan. */
@Composable
fun heat(fraction: Float): Color {
    val night = isSystemInDarkTheme()
    val low = if (night) Color(0xFF5CD69B) else Color(0xFF1C8F5F)
    val mid = if (night) Color(0xFFF0B94A) else Color(0xFFDB9410)
    val high = if (night) Color(0xFFFF8566) else Color(0xFFDD4B2A)
    val f = fraction.coerceIn(0f, 1f)
    return if (f < 0.5f) lerp(low, mid, f * 2) else lerp(mid, high, (f - 0.5f) * 2)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (isSystemInDarkTheme()) dark else light,
    typography = type,
    shapes = Shapes(
        small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp),
    ),
    content = content,
)

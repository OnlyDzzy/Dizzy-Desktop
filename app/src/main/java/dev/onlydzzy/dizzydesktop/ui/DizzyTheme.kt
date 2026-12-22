package dev.onlydzzy.dizzydesktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val colors = darkColorScheme(
    primary = Color(0xFF45F4D6),
    onPrimary = Color(0xFF092C30),
    secondary = Color(0xFFFFA3D5),
    background = Color(0xFF12091F),
    onBackground = Color(0xFFE4ECFF),
    surface = Color(0xFF211431),
    onSurface = Color(0xFFE4ECFF),
    surfaceVariant = Color(0xFF2D1A43),
    onSurfaceVariant = Color(0xFFC1C9E6),
    outline = Color(0xFFB35AD6),
)

private val typography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
)

@Composable
fun DizzyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}

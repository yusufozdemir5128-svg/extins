package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val NovaDarkColorScheme = darkColorScheme(
    primary = NovaCyan,
    onPrimary = Color(0xFF062538),
    primaryContainer = NovaCyanContainerDark,
    onPrimaryContainer = NovaOnCyanContainerDark,
    secondary = NovaIndigo,
    onSecondary = Color(0xFF15193B),
    secondaryContainer = NovaIndigoContainerDark,
    onSecondaryContainer = NovaOnIndigoContainerDark,
    tertiary = NovaEmerald,
    onTertiary = Color(0xFF052B1E),
    tertiaryContainer = NovaEmeraldContainerDark,
    onTertiaryContainer = Color(0xFFA7F3D0),
    error = NovaCoral,
    onError = Color(0xFF3F0C18),
    errorContainer = NovaCoralContainerDark,
    onErrorContainer = Color(0xFFFFD9DF),
    background = NovaBgDark,
    onBackground = NovaTextPrimaryDark,
    surface = NovaSurfaceDark,
    onSurface = NovaTextPrimaryDark,
    surfaceVariant = NovaSurfaceContainerHighDark,
    onSurfaceVariant = NovaTextSecondaryDark,
    surfaceContainerLowest = Color(0xFF090C11),
    surfaceContainerLow = NovaSurfaceDark,
    surfaceContainer = NovaSurfaceContainerDark,
    surfaceContainerHigh = NovaSurfaceContainerHighDark,
    surfaceContainerHighest = NovaSurfaceContainerHighestDark,
    outline = NovaOutlineDark,
    outlineVariant = NovaOutlineVariantDark
)

private val NovaLightColorScheme = lightColorScheme(
    primary = NovaCyanLight,
    onPrimary = Color.White,
    primaryContainer = NovaCyanContainerLight,
    onPrimaryContainer = NovaOnCyanContainerLight,
    secondary = NovaIndigoLight,
    onSecondary = Color.White,
    secondaryContainer = NovaIndigoContainerLight,
    onSecondaryContainer = NovaOnIndigoContainerLight,
    tertiary = Color(0xFF059669),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD1FAE5),
    onTertiaryContainer = Color(0xFF064E3B),
    error = Color(0xFFE11D48),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E6),
    onErrorContainer = Color(0xFF881337),
    background = NovaBgLight,
    onBackground = NovaTextPrimaryLight,
    surface = NovaSurfaceLight,
    onSurface = NovaTextPrimaryLight,
    surfaceVariant = NovaSurfaceContainerHighLight,
    onSurfaceVariant = NovaTextSecondaryLight,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = NovaSurfaceContainerLight,
    surfaceContainerHigh = NovaSurfaceContainerHighLight,
    surfaceContainerHighest = Color(0xFFD5DFEC),
    outline = NovaOutlineLight,
    outlineVariant = Color(0xFFE2E8F0)
)

val NovaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) NovaDarkColorScheme else NovaLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = NovaShapes,
        content = content
    )
}

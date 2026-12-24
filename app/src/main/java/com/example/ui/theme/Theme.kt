package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val AmberTwilightColorScheme = darkColorScheme(
    primary = AmberGold,
    onPrimary = TwilightVoid,
    primaryContainer = AmberCaramel,
    onPrimaryContainer = AmberChampagne,
    secondary = AmberWarm,
    onSecondary = TwilightVoid,
    tertiary = AmberChampagne,
    onTertiary = AmberBronze,
    background = TwilightVoid,
    onBackground = AmberChampagne,
    surface = TwilightDeep,
    onSurface = AmberChampagne,
    surfaceVariant = TwilightPlum,
    onSurfaceVariant = AmberGold,
)

@Composable
fun AmberTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = AmberTwilightColorScheme,
        typography = AmberTypography,
        content = content,
    )
}

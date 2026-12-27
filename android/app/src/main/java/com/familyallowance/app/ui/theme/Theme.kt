package com.familyallowance.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val PositiveGreen = Color(0xFF1B7F46)
val NegativeRed = Color(0xFFC62828)
val WarningAmber = Color(0xFFB26A00)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0B6E4F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFA7F3D0),
    onPrimaryContainer = Color(0xFF002116),
    secondary = Color(0xFF3F6374),
    onSecondary = Color.White,
    surface = Color(0xFFF9FBF9),
    background = Color(0xFFF4F7F5),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF6EE7B7),
    onPrimary = Color(0xFF003825),
    primaryContainer = Color(0xFF005138),
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = Color(0xFFA6CCE0),
    onSecondary = Color(0xFF0B3444),
)

@Composable
fun FamilyAllowanceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}

package ru.libra.music.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

/** В браузере системных цветов обоев нет — цвет берётся из обложки, своего зерна или Noctalia. */
@Composable
actual fun systemDynamicScheme(dark: Boolean): ColorScheme? = null

@Composable
actual fun platformDarkTheme(): Boolean? = null

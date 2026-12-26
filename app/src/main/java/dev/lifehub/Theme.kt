package dev.lifehub

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val day = lightColorScheme(
    primary = Color(0xff165947), onPrimary = Color.White,
    primaryContainer = Color(0xffcceedd), onPrimaryContainer = Color(0xff123c32),
    secondary = Color(0xff41675e), secondaryContainer = Color(0xffd7eee5),
    onSecondaryContainer = Color(0xff123e32), background = Color(0xfff3f6f6),
    onBackground = Color(0xff172b2d), surface = Color.White, onSurface = Color(0xff182c30),
    surfaceVariant = Color(0xffe6edec), onSurfaceVariant = Color(0xff4f6568),
    outline = Color(0xff718784), outlineVariant = Color(0xffd5dfdf),
    surfaceContainer = Color(0xffe6eeed), surfaceContainerHighest = Color(0xffe9efee),
    surfaceContainerLow = Color(0xfff1f6f5), surfaceContainerHigh = Color(0xffedf3f2)
)
private val night = darkColorScheme(
    primary = Color(0xff9ce4c6), onPrimary = Color(0xff0b392d),
    primaryContainer = Color(0xff224e43), onPrimaryContainer = Color(0xffc5f5e2),
    secondary = Color(0xffbbd5ce), secondaryContainer = Color(0xff244b42),
    onSecondaryContainer = Color(0xffc8f4e5), background = Color(0xff10191d),
    onBackground = Color(0xffe3edee), surface = Color(0xff19252a), onSurface = Color(0xffe3edee),
    surfaceVariant = Color(0xff213338), onSurfaceVariant = Color(0xffafc6c8),
    outline = Color(0xff8da8a8), outlineVariant = Color(0xff395052),
    surfaceContainer = Color(0xff1c2a30), surfaceContainerHighest = Color(0xff25373d),
    surfaceContainerLow = Color(0xff19252a), surfaceContainerHigh = Color(0xff203238)
)

internal val LocalAppearance = compositionLocalOf { mutableStateOf("system") }

@Composable
internal fun HubTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("appearance", Context.MODE_PRIVATE) }
    val mode = remember { mutableStateOf(prefs.getString("theme", null) ?: "system") }
    val dark = when (mode.value) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
    LaunchedEffect(mode.value) { prefs.edit().putString("theme", mode.value).apply() }
    CompositionLocalProvider(LocalAppearance provides mode) {
        MaterialTheme(colorScheme = if (dark) night else day, content = content)
    }
}

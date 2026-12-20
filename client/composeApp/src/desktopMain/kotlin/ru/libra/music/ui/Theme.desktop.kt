package ru.libra.music.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import ru.libra.music.Dirs
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY

/**
 * Цвета Noctalia: «Обои» на ПК — палитра оболочки целиком (все роли Material 3), «как в системе» — её режим.
 * Палитру пишет шаблон Noctalia (~/.config/noctalia/libra-music.toml → ~/.cache/libra-music/noctalia-colors),
 * режим — Noctalia в ~/.local/state/noctalia/settings.toml ([theme] shell_mode). За файлами следит inotify
 * (WatchService): приложение перекрашивается сразу при смене обоев или режима, без опроса.
 */
object NoctaliaTheme {
    private val colorsFile get() = File(Dirs.cache, "noctalia-colors")
    private val settingsFile = File(System.getProperty("user.home"), ".local/state/noctalia/settings.toml")
    var palette by mutableStateOf<Map<String, Color>>(emptyMap())
        private set
    var dark by mutableStateOf<Boolean?>(null)
        private set

    fun start() {
        reload()
        Thread(::watch, "libra-noctalia").apply { isDaemon = true }.start()
    }

    private fun reload() {
        palette = runCatching {
            colorsFile.readLines().mapNotNull { line ->
                val (k, v) = line.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                val hex = v.trim().removePrefix("#").toLongOrNull(16) ?: return@mapNotNull null
                k.trim() to Color(0xFF000000 or hex)
            }.toMap()
        }.getOrDefault(emptyMap())
        dark = runCatching {
            // [theme] … shell_mode = "dark" — действующий режим оболочки (mode может быть «auto»)
            var inTheme = false
            var mode: String? = null
            for (raw in settingsFile.readLines()) {
                val line = raw.trim()
                if (line.startsWith("[")) inTheme = line == "[theme]"
                else if (inTheme && line.startsWith("shell_mode")) mode = line.substringAfter('=').trim().trim('"')
                else if (inTheme && line.startsWith("mode") && mode == null) mode = line.substringAfter('=').trim().trim('"')
            }
            when (mode) { "dark" -> true; "light" -> false; else -> null }
        }.getOrNull()
    }

    private fun watch() {
        val ws = FileSystems.getDefault().newWatchService()
        val dirs: List<Path> = listOf(colorsFile.parentFile.toPath(), settingsFile.parentFile.toPath())
        dirs.forEach { runCatching { it.register(ws, ENTRY_CREATE, ENTRY_MODIFY) } }
        val names = setOf(colorsFile.name, settingsFile.name)
        while (true) {
            val key = ws.take()
            val hit = key.pollEvents().any { (it.context() as? Path)?.fileName?.toString() in names }
            key.reset()
            if (hit) reload()
        }
    }

    fun scheme(dark: Boolean): ColorScheme? {
        val p = palette
        val m = if (dark) "dark" else "light"
        fun c(role: String) = p["$m.$role"]
        val primary = c("primary") ?: return null
        val base = if (dark) darkColorScheme() else lightColorScheme()
        return base.copy(
            primary = primary,
            onPrimary = c("on_primary") ?: base.onPrimary,
            primaryContainer = c("primary_container") ?: base.primaryContainer,
            onPrimaryContainer = c("on_primary_container") ?: base.onPrimaryContainer,
            inversePrimary = c("inverse_primary") ?: base.inversePrimary,
            secondary = c("secondary") ?: base.secondary,
            onSecondary = c("on_secondary") ?: base.onSecondary,
            secondaryContainer = c("secondary_container") ?: base.secondaryContainer,
            onSecondaryContainer = c("on_secondary_container") ?: base.onSecondaryContainer,
            tertiary = c("tertiary") ?: base.tertiary,
            onTertiary = c("on_tertiary") ?: base.onTertiary,
            tertiaryContainer = c("tertiary_container") ?: base.tertiaryContainer,
            onTertiaryContainer = c("on_tertiary_container") ?: base.onTertiaryContainer,
            background = c("background") ?: base.background,
            onBackground = c("on_background") ?: base.onBackground,
            surface = c("surface") ?: base.surface,
            onSurface = c("on_surface") ?: base.onSurface,
            surfaceVariant = c("surface_variant") ?: base.surfaceVariant,
            onSurfaceVariant = c("on_surface_variant") ?: base.onSurfaceVariant,
            surfaceTint = primary,
            inverseSurface = c("inverse_surface") ?: base.inverseSurface,
            inverseOnSurface = c("inverse_on_surface") ?: base.inverseOnSurface,
            error = c("error") ?: base.error,
            onError = c("on_error") ?: base.onError,
            errorContainer = c("error_container") ?: base.errorContainer,
            onErrorContainer = c("on_error_container") ?: base.onErrorContainer,
            outline = c("outline") ?: base.outline,
            outlineVariant = c("outline_variant") ?: base.outlineVariant,
            scrim = c("scrim") ?: base.scrim,
            surfaceBright = c("surface_bright") ?: base.surfaceBright,
            surfaceDim = c("surface_dim") ?: base.surfaceDim,
            surfaceContainer = c("surface_container") ?: base.surfaceContainer,
            surfaceContainerHigh = c("surface_container_high") ?: base.surfaceContainerHigh,
            surfaceContainerHighest = c("surface_container_highest") ?: base.surfaceContainerHighest,
            surfaceContainerLow = c("surface_container_low") ?: base.surfaceContainerLow,
            surfaceContainerLowest = c("surface_container_lowest") ?: base.surfaceContainerLowest,
        )
    }
}

/** «Обои» на ПК — палитра Noctalia. */
@Composable
actual fun systemDynamicScheme(dark: Boolean): ColorScheme? = NoctaliaTheme.scheme(dark)

@Composable
actual fun platformDarkTheme(): Boolean? = NoctaliaTheme.dark

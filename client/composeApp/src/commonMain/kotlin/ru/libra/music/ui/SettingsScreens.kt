package ru.libra.music.ui

import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Storage
import ru.libra.music.Platform
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import ru.libra.music.Prefs
import ru.libra.music.Language
import ru.libra.music.t
import ru.libra.music.data.Servers
import ru.libra.music.player.PlayerController

@Composable
private fun MenuRow(icon: ImageVector, title: String, sub: String = "", onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Учётная запись и пункты настроек: экран «Ещё» на ПК, выдвижное меню на телефоне. */
@Composable
fun MoreMenu(onPick: (Screen) -> Unit) {
    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
        AvatarLetter(AppState.session?.username ?: "?")
        Spacer(Modifier.width(14.dp))
        Column {
            Text(AppState.session?.username ?: "", style = MaterialTheme.typography.titleMedium)
            Text(AppState.session?.server ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (AppState.narrow) MenuRow(Icons.Rounded.BarChart, t("statistics"), t("what_you_listen_to")) { onPick(Screen.Stats) }
    MenuRow(Icons.Rounded.History, t("history"), t("previously_played")) { onPick(Screen.History) }
    MenuRow(Icons.Rounded.UploadFile, t("upload_music"), t("links_device_files_and_artist_subscriptions")) { onPick(Screen.Downloads) }
    MenuRow(Icons.Rounded.Storage, t("library"), t("size_and_growth")) { onPick(Screen.LibraryStats) }
    MenuRow(Icons.Rounded.Extension, t("plugins"), t("quickly_enable_or_disable_extensions")) { onPick(Screen.Plugins) }
    MenuRow(Icons.Rounded.Settings, t("settings"), t("theme_quality_and_offline_favorites")) { onPick(Screen.Settings) }
}

@Composable
fun MoreScreen() {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
        item {
            TopBar(t("more"))
            MoreMenu { AppState.open(it) }
        }
    }
}

private fun permissionLabel(code: String): String = when (code) {
    "library.read" -> t("read_library")
    "library.write" -> t("modify_library")
    "artwork.write" -> t("custom_artwork")
    "network" -> t("network_access")
    "ui.menu" -> t("menu_items")
    "ui.background" -> t("page_backgrounds")
    "events" -> t("player_events")
    else -> code
}

@Composable
fun PluginsScreen() {
    androidx.compose.runtime.LaunchedEffect(Unit) { AppState.refreshPlugins() }
    val list = AppState.serverPlugins
    val loaded = AppState.pluginsLoaded
    var showInstall by remember { mutableStateOf(false) }
    var githubUrl by remember { mutableStateOf("") }
    var installing by remember { mutableStateOf(false) }
    var installError by remember { mutableStateOf("") }
    var expandedId by remember { mutableStateOf<String?>(null) }

    if (showInstall) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!installing) showInstall = false },
            title = { Text(t("install_plugin")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        t("plugin_code_runs_on_the_server_only_install_plug"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        githubUrl,
                        { githubUrl = it; installError = "" },
                        Modifier.fillMaxWidth(),
                        label = { Text(t("github_repository_url")) },
                        placeholder = { Text("https://github.com/автор/репозиторий") },
                        singleLine = true,
                        enabled = !installing,
                    )
                    androidx.compose.material3.OutlinedButton(
                        enabled = !installing,
                        onClick = {
                            installing = true
                            installError = ""
                            AppState.launch { api ->
                                try {
                                    val files = pickFiles()
                                    val zip = files.firstOrNull { it.name.endsWith(".zip", ignoreCase = true) }
                                    if (zip == null) {
                                        if (files.isNotEmpty()) installError = t("please_select_a_zip_file")
                                    } else {
                                        sendFile(zip, "${api.session.server.trimEnd('/')}/api/plugins/install/zip", api.session.token) {}
                                        AppState.refreshPlugins()
                                        AppState.say(t("plugin_installed"))
                                        showInstall = false
                                    }
                                } catch (e: Exception) {
                                    installError = e.message ?: t("failed_to_install_plugin")
                                } finally {
                                    installing = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().handCursor(),
                    ) {
                        Icon(Icons.Rounded.UploadFile, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(t("upload_zip_file"))
                    }
                    if (installError.isNotEmpty()) {
                        Text(installError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.Button(
                    enabled = !installing && githubUrl.isNotBlank(),
                    onClick = {
                        installing = true
                        installError = ""
                        AppState.launch { api ->
                            try {
                                api.installPluginGithub(githubUrl)
                                githubUrl = ""
                                AppState.refreshPlugins()
                                AppState.say(t("plugin_installed"))
                                showInstall = false
                            } catch (e: Exception) {
                                installError = e.message ?: t("failed_to_install_from_github")
                            } finally {
                                installing = false
                            }
                        }
                    },
                ) { Text(if (installing) t("installing") else t("from_github")) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(enabled = !installing, onClick = { showInstall = false }) {
                    Text(t("cancel"))
                }
            },
        )
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
        item {
            TopBar(t("plugins"), back = true) {
                androidx.compose.material3.TextButton(onClick = { installError = ""; showInstall = true }, Modifier.handCursor()) {
                    Text(t("install"))
                }
            }
            Text(
                t("only_the_owner_can_install_or_remove_plugins_dis"),
                Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!loaded) item { EmptyState(t("loading")) }
        else if (list.isEmpty()) item {
            EmptyState(t("no_plugins_are_enabled_on_the_server"))
        } else {
            items(list.size) { i ->
                val p = list[i]
                val active = p.id !in AppState.disabledPlugins
                val lang = Language.current
                val title = p.localizedName(lang).ifBlank {
                    when (p.id) {
                        "apple" -> t("extended_artwork")
                        "downloads" -> t("link_downloader")
                        else -> p.id
                    }
                }
                val sub = p.localizedDescription(lang).ifBlank {
                    when (p.id) {
                        "apple" -> t("album_banners_and_backdrops_artist_logos_animate")
                        "downloads" -> t("download_music_to_the_library_by_link")
                        else -> t("type_x", p.type)
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        var iconFailed by remember(p.id) { mutableStateOf(false) }
                        val iconUrl = AppState.api?.pluginIconUrl(p.id)
                        Box(Modifier.padding(end = 14.dp).size(32.dp), contentAlignment = Alignment.Center) {
                            if (p.hasIcon && iconUrl != null && !iconFailed) {
                                coil3.compose.AsyncImage(
                                    model = iconUrl,
                                    contentDescription = title,
                                    modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)),
                                    alpha = if (active) 1f else 0.45f,
                                    onError = { iconFailed = true },
                                )
                            } else {
                                Icon(Icons.Rounded.Extension, null, tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(title, style = MaterialTheme.typography.titleMedium)
                                if (p.version.isNotBlank()) {
                                    Text("v${p.version}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(active, { AppState.togglePlugin(p.id, it) })
                    }
                    if (p.permissions.isNotEmpty()) {
                        Row(
                            Modifier.padding(start = 46.dp, top = 6.dp).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            p.permissions.forEach { perm ->
                                androidx.compose.material3.Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ) {
                                    Text(
                                        permissionLabel(perm),
                                        Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    if (p.settings.isNotEmpty() || p.removable) {
                        Row(Modifier.padding(start = 40.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (p.settings.isNotEmpty()) {
                                androidx.compose.material3.TextButton(
                                    onClick = { expandedId = if (expandedId == p.id) null else p.id },
                                    Modifier.handCursor(),
                                ) {
                                    Text(if (expandedId == p.id) t("hide_settings") else t("settings"))
                                }
                            }
                            if (p.removable) {
                                androidx.compose.material3.TextButton(
                                    onClick = {
                                        AppState.launch { api ->
                                            api.uninstallPlugin(p.id)
                                            AppState.refreshPlugins()
                                            AppState.say(t("plugin_removed"))
                                        }
                                    },
                                    Modifier.handCursor(),
                                ) {
                                    Text(t("remove_2"), color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    if (expandedId == p.id && p.settings.isNotEmpty()) {
                        PluginSettingsPanel(p)
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginSettingsPanel(plugin: ru.libra.music.data.PluginInfo) {
    val values = remember(plugin.id) { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    var loaded by remember(plugin.id) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(plugin.id) {
        AppState.api?.let { api ->
            val saved = runCatching { api.getPluginSettings(plugin.id) }.getOrNull()
            plugin.settings.forEach { field ->
                val raw = saved?.get(field.key) ?: field.default
                values[field.key] = when (raw) {
                    is kotlinx.serialization.json.JsonPrimitive -> raw.content
                    else -> ""
                }
            }
        }
        loaded = true
    }
    if (!loaded) return
    Column(
        Modifier.fillMaxWidth().padding(start = 46.dp, top = 6.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        plugin.settings.forEach { field ->
            val label = plugin.localizedSettingLabel(field, Language.current)
            when (field.type) {
                "bool" -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(values[field.key] == "true", { values[field.key] = it.toString() })
                }
                "select" -> Column {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        field.options.forEach { opt ->
                            Pill(opt, values[field.key] == opt) { values[field.key] = opt }
                        }
                    }
                }
                else -> OutlinedTextField(
                    values[field.key].orEmpty(),
                    { values[field.key] = it },
                    Modifier.fillMaxWidth(),
                    label = { Text(label) },
                    singleLine = true,
                )
            }
        }
        androidx.compose.material3.Button(
            onClick = {
                AppState.launch { api ->
                    val obj = kotlinx.serialization.json.buildJsonObject {
                        plugin.settings.forEach { field ->
                            val v = values[field.key].orEmpty()
                            if (field.type == "bool") put(field.key, kotlinx.serialization.json.JsonPrimitive(v == "true"))
                            else put(field.key, kotlinx.serialization.json.JsonPrimitive(v))
                        }
                    }
                    api.savePluginSettings(plugin.id, obj)
                    AppState.say(t("plugin_settings_saved"))
                }
            },
            Modifier.handCursor(),
        ) { Text(t("save")) }
    }
}

@Composable
fun SettingsScreen() {
    var offline by remember { mutableStateOf(OfflineFavorites.enabled) }
    var bitrate by remember { mutableStateOf(PlayerController.maxBitRate) }
    var rgMode by remember { mutableStateOf(PlayerController.replayGainMode) }
    var cacheMb by remember { mutableStateOf(Prefs.get("media_cache_mb")?.toIntOrNull() ?: 512) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
        item {
            TopBar(t("settings"), back = true)
            SectionTitle(t("language"))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Русский", Language.current == "ru") { Language.select("ru") }
                Pill("English", Language.current == "en") { Language.select("en") }
            }
            SectionTitle(t("colors"))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ThemeSource.WALLPAPER to t("wallpaper"), ThemeSource.COVER to t("cover"), ThemeSource.CUSTOM to t("custom_color")).forEach { (s, t) ->
                    Pill(t, ThemeState.source == s) { ThemeState.source = s; ThemeState.save() }
                }
            }
            Text(when (ThemeState.source) {
                ThemeSource.WALLPAPER -> t("on_android_12_use_wallpaper_colors_on_pc_use_the")
                ThemeSource.COVER -> t("colors_from_the_current_track_cover")
                ThemeSource.CUSTOM -> t("your_color_is_saved_on_the_server_and_shared_acr")
            }, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (ThemeState.source == ThemeSource.CUSTOM) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(0xFF6750A4, 0xFFB3261E, 0xFFE8710A, 0xFFF9AB00, 0xFF1E8E3E, 0xFF12B5CB, 0xFF1A73E8, 0xFFE52592, 0xFF795548).forEach { c ->
                        val color = Color(c)
                        Box(Modifier.size(44.dp).clip(CircleShape).background(color)
                            .then(if (ThemeState.customSeed == color) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                            .clickable { ThemeState.customSeed = color; ThemeState.save(); AppState.saveThemeToServer() })
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(DarkMode.SYSTEM to t("system"), DarkMode.LIGHT to t("light"), DarkMode.DARK to t("dark"), DarkMode.AMOLED to "AMOLED").forEach { (d, t) ->
                    Pill(t, ThemeState.dark == d) { ThemeState.dark = d; ThemeState.save() }
                }
            }
            SectionTitle(t("player"))
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t("visualizer"), style = MaterialTheme.typography.titleMedium)
                    Text(t("spectrum_bars_animation_in_mini_and_full_player"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(AppState.visualizerEnabled, { AppState.updateVisualizerEnabled(it) })
            }
            SectionTitle(t("quality"))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to t("original"), 192 to "Opus 192", 128 to "Opus 128", 96 to "Opus 96").forEach { (b, t) ->
                    Pill(t, bitrate == b) { bitrate = b; PlayerController.maxBitRate = b; Prefs.set("max_bitrate", b.toString()) }
                }
            }
            SectionTitle(t("volume_leveling"))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ru.libra.music.player.ReplayGainMode.OFF to t("off"),
                    ru.libra.music.player.ReplayGainMode.TRACK to t("track"),
                    ru.libra.music.player.ReplayGainMode.ALBUM to t("album_2"),
                ).forEach { (m, t) ->
                    Pill(t, rgMode == m) { rgMode = m; PlayerController.setReplayGainMode(m) }
                }
            }
            if (Platform.name != "web") {
                SectionTitle(t("music_cache"))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(256 to t("s_256_mb"), 512 to t("s_512_mb"), 1024 to t("s_1_gb"), 2048 to t("s_2_gb")).forEach { (mb, t) ->
                        Pill(t, cacheMb == mb) { cacheMb = mb; Prefs.set("media_cache_mb", mb.toString()) }
                    }
                }
                Text(t("played_tracks_are_cached_the_new_size_applies_af"),
                    Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(t("original_plays_the_file_without_conversion_other"),
                Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (OfflineFavorites.supported) {
                SectionTitle(if (Platform.name == "desktop") t("favorites_on_this_pc") else t("favorites_on_this_phone"))
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t("download_all_favorites"), style = MaterialTheme.typography.titleMedium)
                        Text(if (offline) OfflineFavorites.summary() else t("off_tracks_play_from_the_server"),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(offline, { offline = it; OfflineFavorites.enabled = it })
                }
            }
            SectionTitle(t("library"))
            MenuRow(Icons.Rounded.Extension, t("plugins"), t("quickly_enable_or_disable_extensions")) { AppState.open(Screen.Plugins) }
            MenuRow(Icons.Rounded.Delete, t("trash"), t("kept_for_a_week_can_be_restored")) { AppState.open(Screen.Trash) }
            SectionTitle(t("account"))
            Row(Modifier.fillMaxWidth().clickable { AppState.logout() }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.Logout, null, tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(16.dp))
                Text(t("sign_out"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}


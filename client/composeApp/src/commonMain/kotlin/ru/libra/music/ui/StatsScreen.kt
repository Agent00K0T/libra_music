package ru.libra.music.ui

import ru.libra.music.t
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.FilledIconButton
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.runtime.saveable.rememberSaveable
import ru.libra.music.data.Song
import ru.libra.music.player.PlayerController

private val PERIODS get() = listOf("today" to t("today"), "week" to t("week"), "month" to t("month"), "all" to t("all_time"))
private val PERIOD_IN get() = mapOf("today" to t("today_2"), "week" to t("this_week"), "month" to t("this_month"), "all" to t("all_time_2"))
private val PERIOD_PREV get() = mapOf("today" to t("yesterday"), "week" to t("last_week"), "month" to t("last_month"))
private val WEEKDAYS get() = if (ru.libra.music.Language.current == "en") listOf("M", "T", "W", "T", "F", "S", "S") else listOf("П", "В", "С", "Ч", "П", "С", "В")

/** Статистика крупный заголовок, переключатель периода, карточки, «когда вы слушаете», топы. */
@Composable
fun StatsScreen() {
    var period by rememberSaveable { mutableStateOf("month") }
    LaunchedEffect(period) { AppState.launch { AppState.statsByPeriod[period] = it.stats(period) } }
    val s = AppState.statsByPeriod[period]
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(Modifier.fillMaxHeight().widthIn(max = 920.dp), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Top) {
                if (AppState.narrow) DrawerButton()
                Text(t("listening_statistics"), Modifier.weight(1f), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                IconButton(onClick = { AppState.open(Screen.LibraryStats) }) { Icon(Icons.Rounded.Storage, t("library_size_2")) }
                IconButton(onClick = { AppState.open(Screen.History) }) { Icon(Icons.Rounded.History, t("history")) }
            }
            if (s != null) Text("${PERIOD_IN[period]?.replaceFirstChar { it.uppercase() }} · ${tracksCount(s.uniqueTracks)} · ${plural(s.uniqueArtists, "исполнитель", "исполнителя", "исполнителей")} · ${plural(s.uniqueAlbums, "альбом", "альбома", "альбомов")}",
                Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            Segmented(PERIODS, period) { period = it }
        }
        if (s == null) { item { EmptyState(t("loading")) }; return@LazyColumn }
        item {
            // главная карточка: всего прослушано
            Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.primaryContainer).padding(20.dp)) {
                Text(t("total_listening_x", PERIOD_IN[period]?.uppercase()), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f), letterSpacing = 1.sp)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(groupDigits(s.minutes.toInt()), style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(t("min"), Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(hoursMinutes(s.minutes), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    s.changePercent?.let { ch ->
                        Spacer(Modifier.width(10.dp))
                        Row(Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (ch >= 0) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward, null, Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(" ${kotlin.math.abs(ch)}% ${PERIOD_PREV[period] ?: ""}", style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }
            }
        }
        item {
            // обе карточки одной высоты; у «дней подряд» число прижато к низу
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Card(Modifier.weight(1f).fillMaxHeight()) {
                    Icon(Icons.Rounded.LocalFireDepartment, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.weight(1f).heightIn(min = 16.dp))
                    Text(t("best_x_x", s.bestStreakDays, dayWord(s.bestStreakDays)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${s.streakDays}", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                        Text(" ${dayWord(s.streakDays)}", Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(t("days_in_a_row"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
                }
                val top = s.topArtist
                Card(Modifier.weight(1f).fillMaxHeight(), MaterialTheme.colorScheme.secondaryContainer, onClick = top?.id?.takeIf { it.isNotEmpty() }?.let { id -> { AppState.open(Screen.ArtistPage(id)) } }) {
                    ArtistCover(top?.id, Modifier.size(56.dp), size = 160, shape = MaterialTheme.shapes.medium)
                    Spacer(Modifier.height(10.dp))
                    Text(t("top_artist"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f), letterSpacing = 1.sp)
                    Text(top?.name ?: "—", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(top?.let { "${it.plays} ${playsWord(it.plays)} · ${fmtMinutes(it.minutes)}" } ?: "", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f))
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Text(t("sessions"), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SessionCell("${s.sessions.count}", t("total"), Modifier.weight(1f))
                    Box(Modifier.width(1.dp).height(40.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    SessionCell(shortDuration(s.sessions.avgMinutes), t("avg_duration"), Modifier.weight(1f))
                    Box(Modifier.width(1.dp).height(40.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    SessionCell(shortDuration(s.sessions.longestMinutes), t("longest"), Modifier.weight(1f))
                }
            }
        }
        if (period != "today" && s.heatmap.isNotEmpty()) item {
            Card(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t("when_you_listen"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Text(PERIOD_IN[period]?.uppercase() ?: "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
                Heatmap(s.heatmap, s.heatmapSlots)
            }
        }
        if (s.topTracks.isNotEmpty()) item {
            Card(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t("top_tracks"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Text(t("plays"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                s.topTracks.take(5).forEachIndexed { i, t ->
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { if (t.albumId.isNotEmpty()) AppState.open(Screen.AlbumPage(t.albumId)) }
                        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}", Modifier.width(28.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Cover("mf-${t.id}", Modifier.size(48.dp), size = 150, shape = MaterialTheme.shapes.small)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(t.artists.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        Text("${t.plays}", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
        if (s.topArtists.isNotEmpty()) item {
            Card(Modifier.fillMaxWidth()) {
                Text(t("top_artists"), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(10.dp))
                HRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(s.topArtistsByTime.take(15)) { a ->
                        Column(Modifier.width(104.dp).clip(MaterialTheme.shapes.small).clickable(enabled = a.id.isNotEmpty()) { AppState.open(Screen.ArtistPage(a.id)) }
                            .padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            ArtistCover(a.id, Modifier.size(88.dp), size = 200)
                            Text(a.name, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(fmtMinutes(a.minutes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (s.topAlbums.isNotEmpty()) item {
            Card(Modifier.fillMaxWidth()) {
                Text(t("top_albums"), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(10.dp))
                HRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(s.topAlbums.take(15)) { a ->
                        val albumObj = remember(a.id, a.title, a.artist) {
                            AppState.albums.firstOrNull { it.id == a.id }
                                ?: ru.libra.music.data.Album(a.id, a.title, a.artist, coverArt = if (a.id.isNotEmpty()) "al-${a.id}" else "")
                        }
                        var menu by remember { mutableStateOf(false) }
                        var menuUsed by remember { mutableStateOf(false) }
                        var menuPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                        val offlineBlocked = !AppState.online && !AppState.isAlbumCached(albumObj)
                        Box(Modifier.width(158.dp).clip(MaterialTheme.shapes.small)
                            .then(if (a.id.isNotEmpty()) Modifier.desktopContextMenuAt { menuPos = it; menuUsed = true; menu = true } else Modifier)
                            .clickable(enabled = a.id.isNotEmpty()) { AppState.open(Screen.AlbumPage(a.id)) }
                            .padding(4.dp)) {
                            Column {
                                Box(Modifier.size(150.dp)) {
                                    Cover(if (a.id.isNotEmpty()) "al-${a.id}" else "", Modifier.fillMaxSize(), size = 300, shape = MaterialTheme.shapes.large,
                                        animatedKey = AppState.albumKey(albumObj.artist, albumObj.name))
                                    if (offlineBlocked) OfflineCoverScrim(MaterialTheme.shapes.large)
                                    CoverAction(Icons.Rounded.PlayArrow, t("play_2"), Modifier.align(Alignment.BottomStart).padding(12.dp), 42.dp) {
                                        if (offlineBlocked) AppState.say(t("no_downloaded_tracks_in_this_album_offline"))
                                        else AppState.launch { api -> val al = api.album(a.id); ru.libra.music.player.PlayerController.playList(al.song, 0, "album:${a.id}", al.name) }
                                    }
                                }
                                Text(a.title, Modifier.padding(top = 6.dp).graphicsLayer { alpha = if (offlineBlocked) 0.5f else 1f }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${a.plays} ${playsWord(a.plays)}", Modifier.graphicsLayer { alpha = if (offlineBlocked) 0.5f else 1f }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (menuUsed && a.id.isNotEmpty()) Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(menuPos.x.toInt(), menuPos.y.toInt()) }) {
                                AlbumMenu(albumObj, menu) { menu = false }
                            }
                        }
                    }
                }
            }
        }
        item {
            Text(t("tracks_played_at_least_halfway_are_counted_time"),
                Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    }
}

@Composable
private fun Segmented(items: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(4.dp)) {
        items.forEach { (k, title) ->
            val bg by animateColorAsState(if (k == selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            Box(Modifier.weight(1f).clip(RoundedCornerShape(50)).background(bg).clickable { onSelect(k) }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center) {
                Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    color = if (k == selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Card(modifier: Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainer, onClick: (() -> Unit)? = null,
                 content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(modifier.clip(MaterialTheme.shapes.extraLarge).background(color).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(18.dp), content = content)
}

@Composable
private fun SessionCell(value: String, label: String, modifier: Modifier) {
    Column(modifier.padding(horizontal = 8.dp)) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/** Сетка «день недели × часть суток»: чем больше слушали, тем ярче клетка. */
internal fun localizedHeatmapSlot(label: String): String = when (label) {
    "Ночь" -> t("slot_night")
    "Рассвет" -> t("slot_dawn")
    "Утро" -> t("slot_morning")
    "День" -> t("slot_day")
    "Вечер" -> t("slot_evening")
    "Поздно" -> t("slot_late")
    else -> label
}

@Composable
internal fun Heatmap(data: List<List<Double>>, slots: List<String>) {
    val max = data.flatten().maxOrNull()?.takeIf { it > 0 } ?: 1.0
    val hi = MaterialTheme.colorScheme.primary
    val lo = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.width(22.dp))
            slots.forEach { Text(localizedHeatmapSlot(it), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center, maxLines = 1) }
        }
        data.forEachIndexed { d, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(WEEKDAYS.getOrElse(d) { "" }, Modifier.width(16.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                row.forEach { v ->
                    val f = (v / max).toFloat().coerceIn(0f, 1f)
                    Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp)).background(lerp(lo, hi, if (v > 0) 0.15f + 0.85f * f else 0f)))
                }
            }
        }
    }
}

private fun groupDigits(n: Int): String = n.toString().reversed().chunked(3).joinToString(" ").reversed()

private fun hoursMinutes(min: Double): String { val m = min.toInt(); return t("xh_xm", m / 60, m % 60) }

private fun shortDuration(min: Double): String { val m = min.toInt(); return if (m >= 60) t("xh_xm", m / 60, m % 60) else t("xm", m) }

private fun dayWord(n: Int): String = when {
    ru.libra.music.Language.current == "en" -> if (n == 1) "day" else "days"
    n % 10 == 1 && n % 100 != 11 -> "день"
    n % 10 in 2..4 && n % 100 !in 12..14 -> "дня"
    else -> "дней"
}

private fun playsWord(n: Int): String = when {
    ru.libra.music.Language.current == "en" -> if (n == 1) "play" else "plays"
    n % 10 == 1 && n % 100 != 11 -> "прослушивание"
    n % 10 in 2..4 && n % 100 !in 12..14 -> "прослушивания"
    else -> "прослушиваний"
}

/** История — обычный список треков: что включали последним, то сверху. Подряд идущие повторы показываются один раз. */
@Composable
fun HistoryScreen() {
    val items = AppState.history
    LaunchedEffect(Unit) { AppState.launch { AppState.history = it.history(300) } }
    val songs = remember(items, AppState.songs) {
        val byId = AppState.songById
        val list = items.orEmpty()
        list.filterIndexed { i, h -> i == 0 || list[i - 1].trackId != h.trackId }.map { h ->
            byId[h.trackId] ?: Song(h.trackId, h.title, h.album, h.albumId, h.artists.joinToString(", "),
                coverArt = "mf-${h.trackId}", duration = (h.durationMs / 1000).toInt())
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
        item { TopBar(t("history"), back = true) }
        if (items == null) { item { EmptyState(t("loading")) }; return@LazyColumn }
        itemsIndexed(songs) { i, s -> SongRow(s, onClick = { PlayerController.playList(songs, i, "history", t("history")) }) }
        if (songs.isEmpty()) item { EmptyState(t("your_listening_history_will_appear_here")) }
    }
}

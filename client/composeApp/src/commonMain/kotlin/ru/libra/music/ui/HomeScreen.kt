package ru.libra.music.ui

import ru.libra.music.t
import androidx.compose.foundation.background
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.libra.music.data.Album
import ru.libra.music.data.Song
import ru.libra.music.player.PlayerController

private const val ROW_SIZE = 24
private const val RECENT_TRACKS = 200
private const val ALBUM_LIST_SIZE = 200

/** Главный экран: быстрые действия и горизонтальные ряды с тем, что уже есть на сервере. */
@Composable
fun HomeScreen() {
    Column(Modifier.fillMaxSize()) {
        RootSearchBar()
        if (AppState.searchQuery.isNotBlank()) SearchResults(AppState.searchQuery) else HomeContent()
    }
}

/** Недавно добавленные считаются один раз на список: при возврате на главную ряд сразу на месте, и прокрутка не сбивается. */
private var recentFor: List<Song>? = null
private var recentCache: List<Song> = emptyList()

private suspend fun recentSongs(songs: List<Song>, count: Int): List<Song> {
    if (recentFor !== songs) {
        recentCache = withContext(Dispatchers.Default) { songs.sortedByDescending { it.created }.take(RECENT_TRACKS) }
        recentFor = songs
    }
    return recentCache.take(count)
}

@Composable
private fun HomeContent() {
    val favorites = AppState.favorites
    val songs = AppState.songs
    val recentSongs by produceState(if (recentFor === songs) recentCache.take(ROW_SIZE * 2) else emptyList(), songs) {
        // сортировка всего списка не должна мешать экрану
        value = recentSongs(songs, ROW_SIZE * 2)
    }
    val allAlbums = AppState.albums
    val newest = remember(allAlbums) { allAlbums.sortedByDescending { it.created }.take(ROW_SIZE) }
    val frequent = AppState.homeFrequent
    // при каждом заходе на главную: «Часто слушаете» меняется по мере прослушивания
    LaunchedEffect(allAlbums) { if (allAlbums.isNotEmpty()) AppState.refreshFrequent() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
        item {
            // на ПК кнопки слева, как остальное содержимое; на телефоне — по всей ширине
            Row(Modifier.fillMaxWidth().padding(horizontal = if (AppState.narrow) 8.dp else 12.dp, vertical = 12.dp),
                horizontalArrangement = if (AppState.narrow) Arrangement.SpaceEvenly else Arrangement.spacedBy(8.dp)) {
                val c = MaterialTheme.colorScheme
                Quick(Icons.Rounded.History, t("history"), c.primaryContainer, c.onPrimaryContainer) { AppState.open(Screen.History) }
                Quick(Icons.Rounded.Favorite, t("favorites"), c.tertiaryContainer, c.onTertiaryContainer) { AppState.open(Screen.Favorites) }
                Quick(Icons.Rounded.BarChart, t("statistics"), c.secondaryContainer, c.onSecondaryContainer) { AppState.open(Screen.Stats) }
                Quick(Icons.Rounded.Shuffle, t("shuffle"), c.surfaceContainerHighest, c.onSurface) { AppState.shuffleAll() }
            }
        }
        if (favorites.isNotEmpty()) {
            item { HomeTitle(t("favorites")) { AppState.open(Screen.Favorites) } }
            item {
                HRow(state = rowStateFor(favorites.firstOrNull()?.id), contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(favorites.take(ROW_SIZE), key = { _, s -> s.id }) { i, s ->
                        SongCard(s) { PlayerController.playList(favorites, i, "starred", t("favorites")) }
                    }
                }
            }
        }
        else if (AppState.homeFavoritesLoading) {
            placeholderRow(t("favorites"), pills = false)
        }
        if (recentSongs.isNotEmpty()) {
            item {
                HomeTitle(t("recently_added_tracks")) { AppState.open(Screen.RecentTracks) }
            }
            item {
                val gridState = rememberLazyGridState()
                // новые треки встают в начало: ряд показывает их, а не остаётся на прежнем первом треке
                ScrollToStartOnNew(recentSongs.firstOrNull()?.id) { gridState.scrollToItem(0) }
                LazyHorizontalGrid(GridCells.Fixed(2), Modifier.height(148.dp).dragScrollRow(gridState), state = gridState, contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(recentSongs, key = { it.id }) { s ->
                        SongPill(s) { PlayerController.playList(recentSongs, recentSongs.indexOf(s), "recent", t("recently_added")) }
                    }
                }
            }
        }
        else if (AppState.homeLibraryLoading || songs.isNotEmpty()) {
            placeholderRow(t("recently_added_tracks"), pills = true)
        }
        if (newest.isEmpty() && AppState.homeAlbumsLoading) placeholderRow(t("new_albums"), pills = false)
        else albumRow(t("new_albums"), "newest", newest)
        if (frequent.isEmpty() && (AppState.homeAlbumsLoading || AppState.homeFrequentLoading))
            placeholderRow(t("frequently_played"), pills = false)
        else albumRow(t("frequently_played"), "frequent", frequent)
    }
}

/** Пока раздел загружается, место карточек и подписей занимает движущийся блик. */
private fun androidx.compose.foundation.lazy.LazyListScope.placeholderRow(title: String, pills: Boolean) {
    item {
        Text(title, Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
    }
    item {
        val phase by rememberInfiniteTransition(label = "home-loading").animateFloat(
            initialValue = -500f, targetValue = 1000f,
            animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "highlight"
        )
        val base = MaterialTheme.colorScheme.surfaceContainerHighest
        val brush = Brush.linearGradient(listOf(base, base.copy(alpha = .45f), base),
            start = Offset(phase - 250f, 0f), end = Offset(phase, 250f))
        if (pills) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        repeat(2) {
                            Row(Modifier.width(250.dp).height(70.dp).clip(MaterialTheme.shapes.large)
                                .background(MaterialTheme.colorScheme.surfaceContainer).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(52.dp).clip(MaterialTheme.shapes.medium).background(brush))
                                Spacer(Modifier.width(12.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(Modifier.width(130.dp).height(12.dp).clip(MaterialTheme.shapes.small).background(brush))
                                    Box(Modifier.width(85.dp).height(10.dp).clip(MaterialTheme.shapes.small).background(brush))
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(3) {
                    Column(Modifier.width(150.dp).padding(CARD_PAD), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.large).background(brush))
                        Box(Modifier.fillMaxWidth(.8f).height(12.dp).clip(MaterialTheme.shapes.small).background(brush))
                        Box(Modifier.fillMaxWidth(.55f).height(10.dp).clip(MaterialTheme.shapes.small).background(brush))
                    }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.albumRow(title: String, type: String, albums: List<Album>) {
    if (albums.isEmpty()) return
    item {
        HomeTitle(title) { AppState.open(Screen.AlbumList(type, title)) }
    }
    item {
        HRow(state = rowStateFor(albums.firstOrNull()?.id), contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(albums, key = { it.id }) { a ->
                AlbumCard(a, Modifier.width(150.dp)) { AppState.open(Screen.AlbumPage(a.id)) }
            }
        }
    }
}

/**
 * Ленивый ряд держится за свой первый видимый элемент: если новое добавилось в начало,
 * оно оказывается слева за краем. Поэтому при смене первого элемента ряд возвращается к началу.
 */
@Composable
private fun rowStateFor(firstId: String?): LazyListState {
    val state = rememberLazyListState()
    ScrollToStartOnNew(firstId) { state.scrollToItem(0) }
    return state
}

/** Только когда первый элемент сменился: при возврате на главную прокрутка ряда остаётся как была. */
@Composable
private fun ScrollToStartOnNew(firstId: String?, scroll: suspend () -> Unit) {
    var seen by rememberSaveable { mutableStateOf(firstId) }
    LaunchedEffect(firstId) {
        if (firstId == null || firstId == seen) return@LaunchedEffect
        if (seen != null) scroll()
        seen = firstId
    }
}

@Composable
private fun Quick(icon: ImageVector, label: String, color: Color, tint: Color, onClick: () -> Unit) {
    Column(Modifier.width(84.dp).pressScale().clip(MaterialTheme.shapes.medium).handCursor().clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(60.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(28.dp), tint = tint)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun HomeTitle(text: String, onMore: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TipIconButton(t("show_all"), onMore) {
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, t("show_all"), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun SongCard(song: Song, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var menuUsed by remember { mutableStateOf(false) }
    var menuPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val offlineBlocked = !AppState.online && !AppState.isSongCached(song.id)
    val cardClick = {
        if (offlineBlocked) AppState.say(t("track_is_not_downloaded_offline"))
        else onClick()
    }
    // отступ внутри обрезки, как у карточки альбома: иначе скруглённый угол срезал низ и начало подписи
    Box(Modifier.width(150.dp).pressScale().clip(MaterialTheme.shapes.medium)
        .desktopContextMenuAt { menuPos = it; menuUsed = true; menu = true }
        .handCursor().clickable(onClick = cardClick).padding(CARD_PAD)) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                Cover(song.coverArt, Modifier.fillMaxSize(), size = 320, shape = MaterialTheme.shapes.large, vinylSeed = "mf-${song.id}",
                    animatedKey = AppState.albumKey(song.albumArtistName, song.album))
                if (offlineBlocked) OfflineCoverScrim(MaterialTheme.shapes.large)
            }
            Spacer(Modifier.height(8.dp))
            Text(song.title, Modifier.graphicsLayer { alpha = if (offlineBlocked) 0.5f else 1f }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Text(song.artistLine, Modifier.graphicsLayer { alpha = if (offlineBlocked) 0.5f else 1f }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (menuUsed) Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(menuPos.x.toInt(), menuPos.y.toInt()) }) {
            SongMenu(song, menu) { menu = false }
        }
    }
}

@Composable
private fun SongPill(song: Song, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var menuUsed by remember { mutableStateOf(false) }
    var menuPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val offlineBlocked = !AppState.online && !AppState.isSongCached(song.id)
    val pillClick = {
        if (offlineBlocked) AppState.say(t("track_is_not_downloaded_offline"))
        else onClick()
    }
    Box(Modifier.width(250.dp).desktopContextMenuAt { menuPos = it; menuUsed = true; menu = true }) {
        Surface(onClick = pillClick, Modifier.fillMaxWidth().pressScale().handCursor(),
            shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp)) {
                    Cover(song.coverArt, Modifier.fillMaxSize(), size = 150, shape = MaterialTheme.shapes.medium, vinylSeed = "mf-${song.id}",
                        animatedKey = AppState.albumKey(song.albumArtistName, song.album))
                    if (offlineBlocked) OfflineCoverScrim(MaterialTheme.shapes.medium)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).graphicsLayer { alpha = if (offlineBlocked) 0.5f else 1f }) {
                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    Text(song.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (menuUsed) Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(menuPos.x.toInt(), menuPos.y.toInt()) }) {
            SongMenu(song, menu) { menu = false }
        }
    }
}

private val CARD_PAD = 6.dp  // поле внутри карточки трека (как padding у AlbumCard)

/** Отдельный экран: настройки сортировки в разделе «Треки» он не меняет. */
@Composable
fun RecentTracksScreen() {
    val songs = AppState.songs
    val recent by produceState(if (recentFor === songs) recentCache else emptyList(), songs) { value = recentSongs(songs, RECENT_TRACKS) }
    Column(Modifier.fillMaxSize()) {
        TopBar(t("recently_added"), back = true)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
            itemsIndexed(recent, key = { _, s -> s.id }) { i, s ->
                SongRow(s, onClick = { PlayerController.playList(recent, i, "recent", t("recently_added")) })
            }
        }
    }
}

/** Всё для «Открыть всё»: альбомы уже есть на устройстве, спрашивать сервер незачем. */
@Composable
fun AlbumListScreen(type: String, title: String) {
    val all = AppState.albums
    var frequent by remember { mutableStateOf(AppState.homeFrequent) }
    LaunchedEffect(type) {
        if (type == "frequent") AppState.launch { a ->
            val byId = all.associateBy { it.id }
            frequent = a.frequentAlbums(ALBUM_LIST_SIZE).mapNotNull { byId[it.albumId] }
        }
    }
    val albums = if (type == "frequent") AppState.visibleAlbums(frequent) else remember(all) { all.sortedByDescending { it.created }.take(ALBUM_LIST_SIZE) }
    Column(Modifier.fillMaxSize()) {
        TopBar(title, back = true)
        AlbumsGrid(albums)
    }
}

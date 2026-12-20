package ru.libra.music.ui

import ru.libra.music.t
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.foundation.lazy.rememberLazyListState
import ru.libra.music.Prefs
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.material.icons.rounded.Album
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsNone
import ru.libra.music.data.Subscription
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import ru.libra.music.data.Album
import ru.libra.music.data.Artist
import ru.libra.music.data.MediaInfo
import ru.libra.music.data.Playlist
import ru.libra.music.data.SearchResult
import ru.libra.music.data.Song
import ru.libra.music.player.PlayerController

private val gridCells = GridCells.Adaptive(150.dp)

/** Кнопка выдвижного меню (телефон). */
@Composable
fun DrawerButton() {
    TipIconButton(t("menu"), { AppState.openDrawer?.invoke() }) { Icon(Icons.Rounded.Menu, t("menu")) }
}

@Composable
fun TopBar(title: String, back: Boolean = false, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back) IconButton(onClick = { onBack?.invoke() ?: AppState.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("back")) }
        else if (AppState.narrow) DrawerButton()
        else Spacer(Modifier.width(12.dp))
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

@Composable
fun LibraryScreen(tab: Int = AppState.libraryTab) {
    Column(Modifier.fillMaxSize()) {
        RootSearchBar()
        if (AppState.searchQuery.isNotBlank()) SearchResults(AppState.searchQuery)
        else when (tab) {
            1 -> AlbumsTab()
            2 -> PlaylistsTab()
            else -> SongsTab()
        }
    }
}

/** Порядок списка треков; ключи сравнения считаются один раз на сортировку. */
private enum class TrackSort(private val key: String, val newestFirst: Boolean = false) {
    TITLE("sort_title"), ADDED("sort_added", newestFirst = true), ARTIST("sort_artist"), ALBUM("sort_album"),
    YEAR("sort_year", newestFirst = true), DURATION("sort_duration");

    val label get() = t(key)

    fun comparator(): Comparator<Song> {
        val byTitle = titleOrder<Song> { it.title }
        return when (this) {
            TITLE -> byTitle
            ADDED -> compareBy<Song> { it.created }.then(byTitle)
            ARTIST -> titleOrder<Song> { it.artistLine }.then(byTitle)
            ALBUM -> titleOrder<Song> { it.album }.thenBy { it.discNumber }.thenBy { it.track }
            YEAR -> compareBy<Song> { it.year }.then(byTitle)
            DURATION -> compareBy<Song> { it.duration }.then(byTitle)
        }
    }
}

@Composable
private fun SongsTab() {
    val songs = AppState.songs
    // выбор сортировки запоминается на этом устройстве
    var sort by remember { mutableStateOf(TrackSort.entries.firstOrNull { it.name == Prefs.get("track_sort") } ?: TrackSort.TITLE) }
    var ascending by remember { mutableStateOf(Prefs.get("track_sort_desc") != "1") }
    val sorted = remember(songs, sort, ascending) {
        if (sort == TrackSort.TITLE && ascending) songs  // в этом порядке список уже приходит
        else songs.sortedWith(if (ascending) sort.comparator() else sort.comparator().reversed())
    }
    fun choose(s: TrackSort) {
        // повторный выбор того же поля меняет направление
        ascending = if (s == sort) !ascending else !s.newestFirst
        sort = s
        Prefs.set("track_sort", s.name)
        Prefs.set("track_sort_desc", if (ascending) null else "1")
    }
    Column(Modifier.fillMaxSize()) {
        // слева сортировка, справа круглая кнопка случайной игры
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SortChip(sort.label, ascending, TrackSort.entries.map { it.label to (it == sort) }) { choose(TrackSort.entries[it]) }
            Spacer(Modifier.weight(1f))
            TipIconButton(t("shuffle_play"), { AppState.shuffleAll() }, Modifier.size(44.dp),
                colors = IconButtonDefaults.iconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) { Icon(Icons.Rounded.Shuffle, t("shuffle_play")) }
        }
        // список держит прокрутку по ключу прежнего верхнего трека: после смены порядка начало оказалось бы выше экрана
        val listState = rememberLazyListState()
        // только при смене порядка: при возврате на экран прокрутка остаётся
        var sortedBy by rememberSaveable { mutableStateOf("$sort$ascending") }
        LaunchedEffect(sort, ascending) {
            if (sortedBy != "$sort$ascending") { sortedBy = "$sort$ascending"; listState.scrollToItem(0) }
        }
        val alphaLabels = remember(sorted, sort) {
            when (sort) {
                TrackSort.TITLE -> sorted.map { it.title }
                TrackSort.ARTIST -> sorted.map { it.artistLine }
                TrackSort.ALBUM -> sorted.map { it.album }
                else -> emptyList()
            }
        }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), listState, contentPadding = PaddingValues(bottom = 120.dp)) {
                itemsIndexed(sorted, key = { _, s -> s.id }) { i, s ->
                    SongRow(s, onClick = { PlayerController.playList(sorted, i, "library", t("all_tracks")) })
                }
                if (songs.isEmpty()) item {
                    val progress = AppState.songsProgress
                    EmptyState(when {
                        progress != null && progress.second > 0 -> t("loading_tracks_x_of_x", progress.first, progress.second)
                        progress != null || AppState.loading -> t("loading")
                        AppState.libraryError != null -> t("could_not_load_x", AppState.libraryError)
                        else -> t("no_music_yet")
                    })
                    if (AppState.libraryError != null && !AppState.loading) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Button(onClick = { AppState.refreshAll() }) { Text(t("retry")) }
                    }
                }
            }
            if (alphaLabels.size > 40) {
                FastAlphabetScroller(
                    listState = listState,
                    labels = alphaLabels,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = 6.dp, bottom = 120.dp),
                )
            }
        }
    }
}

private enum class AlbumSort(private val key: String) {
    NAME("sort_title"), ARTIST("sort_artist"), YEAR("sort_year");
    val label get() = t(key)
}

/** Раздел альбомов: сортировка, случайная игра, сетка или список (выбор запоминается на устройстве). */
@Composable
private fun AlbumsTab() {
    var sort by remember { mutableStateOf(AlbumSort.entries.firstOrNull { it.name == Prefs.get("album_sort") } ?: AlbumSort.NAME) }
    var ascending by remember { mutableStateOf(Prefs.get("album_sort_desc") != "1") }
    var list by remember { mutableStateOf(Prefs.get("albums_view") == "list") }
    val albums = AppState.albums
    val sorted = remember(albums, sort, ascending) {
        val by: Comparator<Album> = when (sort) {
            AlbumSort.NAME -> titleOrder { it.name }
            AlbumSort.ARTIST -> compareBy<Album> { it.artist.lowercase() }.then(titleOrder { it.name })
            AlbumSort.YEAR -> compareBy<Album> { it.year }.then(titleOrder { it.name })
        }
        albums.sortedWith(if (ascending) by else by.reversed())
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SortChip(sort.label, ascending, AlbumSort.entries.map { it.label to (it == sort) }) { i ->
                val s = AlbumSort.entries[i]
                ascending = if (s == sort) !ascending else true
                sort = s
                Prefs.set("album_sort", s.name)
                Prefs.set("album_sort_desc", if (ascending) null else "1")
            }
            Spacer(Modifier.weight(1f))
            TipIconButton(t("shuffle_play"), { AppState.shuffleAll() }, Modifier.size(44.dp),
                colors = IconButtonDefaults.iconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) { Icon(Icons.Rounded.Shuffle, t("shuffle_play")) }
            Spacer(Modifier.width(8.dp))
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainer) {
                Row {
                    listOf(true to Icons.AutoMirrored.Rounded.ViewList, false to Icons.Rounded.GridView).forEach { (isList, icon) ->
                        val on = list == isList
                        TipIconButton(if (isList) t("list") else t("grid"), { list = isList; Prefs.set("albums_view", if (isList) "list" else null) },
                            Modifier.size(44.dp), colors = IconButtonDefaults.iconButtonColors(
                                containerColor = if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)) { Icon(icon, null) }
                    }
                }
            }
        }
        val albumLabels = remember(sorted, sort) {
            when (sort) {
                AlbumSort.NAME -> sorted.map { it.name }
                AlbumSort.ARTIST -> sorted.map { it.artist }
                AlbumSort.YEAR -> emptyList()
            }
        }
        if (list) {
            val listState = rememberLazyListState()
            Box(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize(), listState, contentPadding = PaddingValues(bottom = 120.dp)) {
                    items(sorted, key = { it.id }) { a -> AlbumRow(a) { AppState.open(Screen.AlbumPage(a.id)) } }
                }
                if (albumLabels.size > 40) {
                    FastAlphabetScroller(
                        listState = listState,
                        labels = albumLabels,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = 6.dp, bottom = 120.dp),
                    )
                }
            }
        } else {
            val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            Box(Modifier.fillMaxSize()) {
                AlbumsGrid(sorted, gridState = gridState)
                if (albumLabels.size > 40) {
                    FastAlphabetScroller(
                        gridState = gridState,
                        labels = albumLabels,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = 6.dp, bottom = 120.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun AlbumsGrid(
    albums: List<Album>,
    header: (@Composable () -> Unit)? = null,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState(),
) {
    LazyVerticalGrid(gridCells, Modifier.fillMaxSize(), state = gridState, contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 120.dp)) {
        header?.let { h -> item(span = { GridItemSpan(maxLineSpan) }) { h() } }
        items(albums, key = { it.id }) { a -> AlbumCard(a) { AppState.open(Screen.AlbumPage(a.id)) } }
    }
}

@Composable
private fun PlaylistsTab() {
    var creating by remember { mutableStateOf(false) }
    if (creating) PlaylistNameDialog(t("new_playlist"), "", t("create"), { creating = false }) { name ->
        AppState.collections.create(name, emptyList())
    }
    LazyVerticalGrid(gridCells, Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 120.dp)) {
        item {
            PlaylistCard(t("new_playlist"), t("create"), { creating = true }) {
                Box(Modifier.fillMaxSize().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary) }
            }
        }
        item {
            PlaylistCard(t("favorites"), tracksCount(AppState.favorites.size), { AppState.open(Screen.Favorites) }) {
                Box(Modifier.fillMaxSize().clip(MaterialTheme.shapes.large)
                    .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary))),
                    contentAlignment = Alignment.Center) {
                    CoverWall(wallCovers(AppState.favorites), Modifier.fillMaxSize(), tile = 56.dp, animate = false)
                    Box(Modifier.size(64.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Favorite, null, Modifier.size(34.dp), tint = Color.White)
                    }
                }
            }
        }
        items(AppState.playlists, key = { it.id }) { p ->
            var menu by remember { mutableStateOf(false) }
            var menuUsed by remember { mutableStateOf(false) }
            var menuPos by remember { mutableStateOf(Offset.Zero) }
            PlaylistCard(
                p.name, tracksCount(p.songCount),
                { if (!p.id.startsWith("local-")) AppState.open(Screen.PlaylistPage(p.id)) },
                menu = if (!desktopContextMenus) ({ PlaylistMenuButton(p, onCover = true) }) else null,
                contextMenu = if (menuUsed) ({ PlaylistMenu(p, menu) { menu = false } }) else null,
                menuPosition = menuPos,
                onSecondaryClick = { menuPos = it; menuUsed = true; menu = true },
            ) {
                // список запоминается: при возврате на экран карточка сразу показывает стену, а не значок
                val covers = AppState.playlistCovers[p.id]
                LaunchedEffect(p.id, p.songCount, AppState.collections.playlists.busy(p.id)) {
                    if (AppState.collections.playlists.busy(p.id)) return@LaunchedEffect
                    if (p.songCount > 0) AppState.api?.let { a ->
                        runCatching { wallCovers(a.playlist(p.id).entry) }.onSuccess { AppState.playlistCovers[p.id] = it }
                    } else AppState.playlistCovers.remove(p.id)
                }
                Box(Modifier.fillMaxSize().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                    if (!covers.isNullOrEmpty()) CoverWall(covers, Modifier.fillMaxSize(), tile = 56.dp, animate = false)
                    else if (p.songCount == 0 || covers != null) Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Карточка плейлиста: как у альбома, чтобы сетки выглядели одинаково. */
@Composable
private fun PlaylistCard(
    name: String,
    sub: String,
    onClick: () -> Unit,
    menu: (@Composable () -> Unit)? = null,
    contextMenu: (@Composable () -> Unit)? = null,
    menuPosition: Offset = Offset.Zero,
    onSecondaryClick: ((Offset) -> Unit)? = null,
    cover: @Composable () -> Unit,
) {
    Box(Modifier.clip(MaterialTheme.shapes.medium).then(if (onSecondaryClick != null) Modifier.desktopContextMenuAt { onSecondaryClick(it) } else Modifier).handCursor().clickable(onClick = onClick).padding(6.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                cover()
                if (menu != null) Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) { menu() }
            }
            Spacer(Modifier.height(8.dp))
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(sub, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (contextMenu != null) Box(Modifier.offset { IntOffset(menuPosition.x.toInt(), menuPosition.y.toInt()) }) {
            contextMenu()
        }
    }
}

@Composable
internal fun PlaylistNameDialog(title: String, initial: String, action: String, onClose: () -> Unit, onConfirm: (String) -> Unit) {
    // курсор сразу в поле (выделено всё название), Enter подтверждает
    var name by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val confirm = { if (name.text.isNotBlank()) { onConfirm(name.text.trim()); onClose() } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(t("title")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { confirm() }))
        },
        confirmButton = { TextButton(enabled = name.text.isNotBlank(), onClick = confirm) { Text(action) } },
        dismissButton = { TextButton(onClick = onClose) { Text(t("cancel")) } },
    )
}

@Composable
private fun PlayShuffleRow(songs: List<Song>, source: String, title: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { PlayerController.playList(songs, 0, source, title) }, Modifier.weight(1f).height(52.dp).handCursor(),
            shape = MaterialTheme.shapes.large, enabled = songs.isNotEmpty()) {
            Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text(t("play"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        FilledTonalButton(onClick = { PlayerController.playList(songs, 0, source, title, shuffle = true) },
            Modifier.weight(1f).height(52.dp).handCursor(), shape = MaterialTheme.shapes.large, enabled = songs.isNotEmpty()) {
            Icon(Icons.Rounded.Shuffle, null); Spacer(Modifier.width(6.dp)); Text(t("shuffle"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Название крупно, в одну строку; длинное бежит. */
@Composable
private fun BigTitle(text: String, textAlign: TextAlign) {
    Text(text, Modifier.basicMarquee(), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black, maxLines = 1, textAlign = textAlign)
}

@Composable
private fun ArtistChip(name: String, artistId: String) {
    Surface(onClick = { AppState.open(Screen.ArtistPage(artistId)) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).handCursor(),
        // в цвет обложки, как «Перемешать» рядом (на странице альбома secondary* — из обложки)
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        val dim = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f)
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            ArtistCover(artistId, Modifier.size(48.dp), size = 96)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(t("artist_2"), style = MaterialTheme.typography.labelSmall, color = dim)
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = dim)
        }
    }
}

/** Год — цветом, остальное обычным. */
@Composable
private fun MetaLine(year: Int, rest: String) {
    Row {
        if (year > 0) Text("$year · ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        Text(rest, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private suspend fun preloadAlbumDecoration(context: coil3.PlatformContext, api: ru.libra.music.data.Api, coverArt: String, info: MediaInfo) {
    val urls = if (AppState.extendedDecorActive) listOfNotNull(
        info.media["background"]?.let { api.mediaUrl("album", "background", info.key) + "&v=${it.updatedAt}" },
        info.media["banner"]?.let { api.mediaUrl("album", "banner", info.key) + "&v=${it.updatedAt}" },
    ) else emptyList()
    val loader = coil3.SingletonImageLoader.get(context)
    withTimeoutOrNull(3000L) {
        coroutineScope {
            val seedTask = async { preloadCoverSeed(api, coverArt) }
            val imageTasks = urls.map { url ->
                async {
                    runCatching {
                        loader.execute(
                            coil3.request.ImageRequest.Builder(context)
                                .data(url)
                                .size(coil3.size.Size.ORIGINAL)
                                .build()
                        )
                    }
                }
            }
            seedTask.await()
            imageTasks.forEach { it.await() }
        }
    }
}

@Composable
fun AlbumScreen(id: String) {
    val cachedAlbum = remember(id) { AppState.albumPages[id] }
    var album by remember(id) { mutableStateOf(cachedAlbum) }
    var media by remember(id) { mutableStateOf(AppState.albumMediaPages[id] ?: MediaInfo()) }
    val platformContext = coil3.compose.LocalPlatformContext.current
    val st by PlayerController.state.collectAsState()
    LaunchedEffect(id, TagEditorState.version) {
        val version = TagEditorState.version
        val needAlbum = album == null || AppState.albumPageVersions[id] != version
        val needMedia = id !in AppState.albumMediaPages || AppState.albumMediaVersions[id] != version
        if (!needAlbum && !needMedia) return@LaunchedEffect
        AppState.launch { a ->
            val current = album
            val known = current ?: AppState.albums.firstOrNull { it.id == id }
            val wasLoading = current == null
            if (needAlbum && needMedia && known != null) {
                coroutineScope {
                    val albumTask = async { a.album(id) }
                    val mediaTask = async { runCatching { a.albumMedia(known.artist, known.name) }.getOrNull() }
                    val seedTask = if (wasLoading && known.coverArt.isNotEmpty()) async { preloadCoverSeed(a, known.coverArt) } else null
                    val freshAlbum = albumTask.await()
                    val freshMedia = mediaTask.await() ?: runCatching { a.albumMedia(freshAlbum.artist, freshAlbum.name) }.getOrDefault(MediaInfo())
                    // На первой загрузке ждём фон, баннер и акцентный цвет, чтобы вся страница появилась сразу вместе с оформлением
                    if (wasLoading) {
                        seedTask?.await()
                        preloadAlbumDecoration(platformContext, a, freshAlbum.coverArt, freshMedia)
                    }
                    AppState.putPage(AppState.albumPages, id, freshAlbum)
                    AppState.albumPageVersions[id] = version
                    AppState.putPage(AppState.albumMediaPages, id, freshMedia)
                    AppState.albumMediaVersions[id] = version
                    media = freshMedia
                    album = freshAlbum
                }
            } else {
                val freshAlbum = if (needAlbum) a.album(id) else current
                val freshMedia = if (needMedia && freshAlbum != null) {
                    runCatching { a.albumMedia(freshAlbum.artist, freshAlbum.name) }.getOrDefault(MediaInfo())
                } else null
                if (wasLoading && freshAlbum != null && freshMedia != null) {
                    preloadAlbumDecoration(platformContext, a, freshAlbum.coverArt, freshMedia)
                } else if (wasLoading && freshAlbum != null) {
                    withTimeoutOrNull(3000L) { preloadCoverSeed(a, freshAlbum.coverArt) }
                }
                if (needAlbum && freshAlbum != null) {
                    AppState.putPage(AppState.albumPages, id, freshAlbum)
                    AppState.albumPageVersions[id] = version
                }
                if (freshMedia != null) {
                    AppState.putPage(AppState.albumMediaPages, id, freshMedia)
                    AppState.albumMediaVersions[id] = version
                    media = freshMedia
                }
                if (needAlbum && freshAlbum != null) album = freshAlbum
            }
        }
    }
    if (!AppState.albumVisible(id)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) { TopBar("", back = true); EmptyState(t("moving_to_trash")) }
        return
    }
    val a = album?.let { it.copy(song = AppState.visibleSongs(it.song)) }
    if (a == null) { Column(Modifier.fillMaxSize().statusBarsPadding()) { TopBar("", back = true); EmptyState(t("loading")) }; return }
    val playingThis = st.current?.albumId == a.id
    val albumKey = AppState.albumKey(a.artist, a.name)
    val animatedKey = media.key.ifEmpty { albumKey }
    val extended = AppState.extendedDecorActive
    val hasAnimated = extended && ("animated" in media.media || albumKey in AppState.animatedAlbums)
    val cover: @Composable (Modifier) -> Unit = { m ->
        Box(m.aspectRatio(1f)) {
            Cover(a.coverArt, Modifier.fillMaxSize(), size = 1200, shape = MaterialTheme.shapes.extraLarge, animatedKey = if (extended) albumKey else null)
            if (hasAnimated) AppState.api?.let { api ->
                // под большим плеером видео этой страницы не видно: незачем его декодировать
                AnimatedCoverView(api.mediaUrl("album", "animated", animatedKey), !AppState.nowPlayingOpen && (playingThis && st.playing || !playingThis),
                    Modifier.fillMaxSize().clip(MaterialTheme.shapes.extraLarge))
            }
        }
    }
    val meta = "${tracksCount(a.songCount)} · ${fmtMinutes(a.duration / 60.0)}"
    // несколько дисков — разделители «Диск N»
    val discs = a.song.map { it.discNumber.coerceAtLeast(1) }.distinct()
    val tracks: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        a.song.forEachIndexed { i, s ->
            val disc = s.discNumber.coerceAtLeast(1)
            if (discs.size > 1 && (i == 0 || a.song[i - 1].discNumber.coerceAtLeast(1) != disc)) {
                item(key = "disc$disc") { DiscHeader(disc) }
            }
            item(key = s.id) {
                SongRow(s, onClick = { PlayerController.playList(a.song, i, "album:${a.id}", a.name) }, showCover = false,
                    index = s.track.takeIf { it > 0 } ?: (i + 1))
            }
        }
    }
    val bgUrl = if (extended && "background" in media.media) AppState.api?.let { it.mediaUrl("album", "background", media.key) + "&v=${media.media["background"]?.updatedAt}" } else null
    val bannerUrl = if (extended && "banner" in media.media) AppState.api?.let { it.mediaUrl("album", "banner", media.key) + "&v=${media.media["banner"]?.updatedAt}" } else null
    val bgTint = MaterialTheme.colorScheme.background
    val albumBackdrop: @Composable (Modifier) -> Unit = { m ->
        Box(m.clipToBounds()) {
            if (bgUrl != null) {
                AsyncImage(
                    coil3.request.ImageRequest.Builder(platformContext).data(bgUrl).size(coil3.size.Size.ORIGINAL).build(),
                    null,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                )
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to bgTint.copy(alpha = 0.2f), 0.65f to bgTint.copy(alpha = 0.72f), 1f to bgTint)))
            } else {
                CoverCurtain(a.coverArt, Modifier.fillMaxSize())
            }
            // Лёгкое затемнение сверху, чтобы белые значки строки состояния читались и на светлых обложках
            Box(Modifier.fillMaxWidth().height(96.dp).background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.30f), 1f to Color.Transparent)))
        }
    }
    val albumHeading: @Composable (TextAlign) -> Unit = { align ->
        if (bannerUrl != null) {
            AsyncImage(
                coil3.request.ImageRequest.Builder(platformContext).data(bannerUrl).size(coil3.size.Size.ORIGINAL).build(),
                a.name,
                Modifier.fillMaxWidth().heightIn(min = 48.dp, max = 180.dp),
                contentScale = ContentScale.FillWidth,
            )
        } else {
            BigTitle(a.name, align)
        }
    }
    // кнопки и подсветка на странице — цвета этой обложки
    MaterialTheme(colorScheme = coverAccentScheme(a.coverArt)) {
    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth > 840.dp) {
                // ПК: слева обложка, справа название, кнопки и треки; шторы неподвижны за всем
                albumBackdrop(Modifier.fillMaxWidth().height(if (bgUrl != null) maxHeight else maxHeight * 0.6f))
                Row(Modifier.fillMaxSize().statusBarsPadding().padding(start = 24.dp, end = 24.dp, top = 64.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    cover(Modifier.weight(0.42f).widthIn(max = 520.dp))
                    LazyColumn(Modifier.weight(0.58f).fillMaxHeight(), contentPadding = PaddingValues(bottom = 120.dp)) {
                        item {
                            Column(Modifier.padding(bottom = 14.dp)) {
                                if (bannerUrl != null) {
                                    albumHeading(TextAlign.Start)
                                } else {
                                    Box(Modifier.padding(horizontal = 16.dp)) { albumHeading(TextAlign.Start) }
                                }
                                Spacer(Modifier.height(4.dp))
                                Box(Modifier.padding(horizontal = 16.dp)) { MetaLine(a.year, meta) }
                            }
                            if (a.artistId.isNotEmpty()) ArtistChip(a.artist, a.artistId)
                            PlayShuffleRow(a.song, "album:${a.id}", a.name)
                        }
                        tracks()
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
                    item {
                        Box(Modifier.fillMaxWidth()) {
                            albumBackdrop(Modifier.matchParentSize())
                            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 64.dp, bottom = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                cover(Modifier.padding(horizontal = 16.dp).fillMaxWidth(0.62f))
                                Spacer(Modifier.height(18.dp))
                                if (bannerUrl != null) {
                                    albumHeading(TextAlign.Center)
                                } else {
                                    Box(Modifier.padding(horizontal = 16.dp)) { albumHeading(TextAlign.Center) }
                                }
                                Spacer(Modifier.height(4.dp))
                                Box(Modifier.padding(horizontal = 16.dp)) { MetaLine(a.year, meta) }
                            }
                        }
                        if (a.artistId.isNotEmpty()) ArtistChip(a.artist, a.artistId)
                        PlayShuffleRow(a.song, "album:${a.id}", a.name)
                    }
                    tracks()
                }
            }
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OnPhotoButton(t("back"), Icons.AutoMirrored.Rounded.ArrowBack) { AppState.back() }
            Spacer(Modifier.weight(1f))
            OnPhotoButton(t("edit_album"), Icons.Rounded.Edit) { TagEditorState.openAlbum(a) }
            AlbumMenuButton(a, onPhoto = true)
        }
    }
    }
}

@Composable
private fun DiscHeader(disc: Int) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Album, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        Text(t("disc_x", disc), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
    }
}

private suspend fun preloadArtistDecoration(
    context: coil3.PlatformContext,
    api: ru.libra.music.data.Api,
    artistId: String,
    info: MediaInfo,
) {
    val photoUrl = info.media["photo"]?.let { api.mediaUrl("artist", "photo", info.key) + "&v=${it.updatedAt}" }
    val logoUrl = if (AppState.extendedDecorActive) info.media["logo"]?.let { api.mediaUrl("artist", "logo", info.key) } else null
    val loader = coil3.SingletonImageLoader.get(context)
    withTimeoutOrNull(3000L) {
        coroutineScope {
            val tasks = buildList {
                if (photoUrl != null) add(async {
                    val result = runCatching {
                        loader.execute(
                            coil3.request.ImageRequest.Builder(context)
                                .data(photoUrl)
                                .size(coil3.size.Size.ORIGINAL)
                                .build()
                        )
                    }.getOrNull()
                    val img = result?.image
                    if (img != null && img.width > 0 && img.height > 0) {
                        AppState.putPage(AppState.artistPhotoRatios, artistId, img.width.toFloat() / img.height.toFloat())
                    }
                })
                if (logoUrl != null) add(async {
                    runCatching {
                        loader.execute(
                            coil3.request.ImageRequest.Builder(context)
                                .data(logoUrl)
                                .size(coil3.size.Size.ORIGINAL)
                                .build()
                        )
                    }
                })
            }
            tasks.forEach { it.await() }
        }
    }
}

@Composable
fun ArtistScreen(id: String) {
    val page = remember(id) { AppState.artistPages[id] }
    var artist by remember(id) { mutableStateOf(page?.first) }
    var loadedSongs by remember(id) { mutableStateOf(page?.second.orEmpty()) }
    val songs = AppState.visibleSongs(loadedSongs)
    var media by remember(id) { mutableStateOf(AppState.artistMediaPages[id] ?: MediaInfo()) }
    val platformContext = coil3.compose.LocalPlatformContext.current
    LaunchedEffect(id, TagEditorState.version) {
        val version = TagEditorState.version
        val needArtist = artist == null || AppState.artistPageVersions[id] != version
        val needMedia = id !in AppState.artistMediaPages || AppState.artistMediaVersions[id] != version
        if (!needArtist && !needMedia) return@LaunchedEffect
        AppState.launch { a ->
            val current = artist
            val wasLoading = current == null
            if (needArtist && needMedia && current != null) {
                coroutineScope {
                    val artistTask = async { a.artist(id) }
                    val mediaTask = async { runCatching { a.artistMedia(current.name) }.getOrNull() }
                    val ar = artistTask.await()
                    val freshMedia = mediaTask.await() ?: runCatching { a.artistMedia(ar.name) }.getOrDefault(MediaInfo())
                    val library = AppState.songs
                    val freshSongs = (if (library.isEmpty()) a.artistSongs(ar) else withContext(Dispatchers.Default) {
                        library.filter { s -> s.artistList.any { it.id == ar.id } }
                    }).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
                    AppState.putPage(AppState.artistMediaPages, id, freshMedia)
                    AppState.artistMediaVersions[id] = version
                    AppState.putPage(AppState.artistPages, id, ar to freshSongs)
                    AppState.artistPageVersions[id] = version
                    media = freshMedia
                    loadedSongs = freshSongs
                    artist = ar
                }
            } else {
                val ar = if (needArtist) a.artist(id) else current
                val freshMedia = if (needMedia && ar != null) {
                    runCatching { a.artistMedia(ar.name) }.getOrDefault(MediaInfo())
                } else null
                val freshSongs = if (needArtist && ar != null) {
                    val library = AppState.songs
                    (if (library.isEmpty()) a.artistSongs(ar) else withContext(Dispatchers.Default) {
                        library.filter { s -> s.artistList.any { item -> item.id == ar.id } }
                    }).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { song -> song.title })
                } else null
                // На первой загрузке ждём фото, логотип и пропорции шапки, чтобы страница появилась сразу целиком
                if (wasLoading && ar != null && freshMedia != null) {
                    preloadArtistDecoration(platformContext, a, id, freshMedia)
                }
                if (freshMedia != null) {
                    AppState.putPage(AppState.artistMediaPages, id, freshMedia)
                    AppState.artistMediaVersions[id] = version
                    media = freshMedia
                }
                if (needArtist && ar != null && freshSongs != null) {
                    AppState.putPage(AppState.artistPages, id, ar to freshSongs)
                    AppState.artistPageVersions[id] = version
                    loadedSongs = freshSongs
                    artist = ar
                }
            }
        }
    }
    var subscribing by remember(id) { mutableStateOf(false) }
    val ar = artist
    val actions = AppState.collections
    val subscription = actions.subscriptions.visible.firstOrNull { it.artistId == id || (it.artistId.isEmpty() && it.title.equals(ar?.name, true)) }
    LaunchedEffect(id, AppState.downloadsPluginActive) {
        if (actions.subscriptionsLoaded) return@LaunchedEffect
        AppState.launch { api ->
            val stamp = actions.subscriptions.revision
            val downloads = api.downloads()
            actions.linkDownloadsAvailable = downloads.linkDownloads
            actions.receiveSubscriptions(stamp, downloads.subscriptions)
        }
    }
    val api = AppState.api
    if (ar == null || api == null) { Column { TopBar("", back = true); EmptyState(t("loading")) }; return }
    if (subscribing) {
        val current = subscription
        SubscriptionDialog(if (current == null) t("artist_subscription") else t("subscription_x", ar.name), current?.url.orEmpty(), { subscribing = false },
            onDelete = current?.let { c -> {
                subscribing = false
                actions.unsubscribe(c)
            } },
        ) { url, backfill ->
            subscribing = false
            actions.saveSubscription(current, url, backfill, ar.id, ar.name)
        }
    }
    val albums = AppState.visibleAlbums(ar.album)
    val (singles, full) = albums.partition { isSingle(it.name) }
    val ownIds = albums.map { it.id }.toSet()
    // чужие альбомы с его треками
    val appearsOn = remember(songs, ownIds) {
        val byId = AppState.albums.associateBy { it.id }
        songs.filter { it.albumId.isNotEmpty() && it.albumId !in ownIds }.distinctBy { it.albumId }
            .map { s -> byId[s.albumId] ?: Album(s.albumId, s.album, s.albumArtistName, coverArt = s.coverArt, year = s.year) }
    }
    val counts = listOfNotNull(full.size.takeIf { it > 0 }?.let { plural(it, "альбом", "альбома", "альбомов") },
        singles.size.takeIf { it > 0 }?.let { "${plural(it, "сингл", "сингла", "синглов")} и EP" },
        tracksCount(songs.size)).joinToString(" · ")
    var photoRatio by remember(id, media.media["photo"]?.updatedAt) { mutableStateOf(AppState.artistPhotoRatios[id] ?: 1f) }
    var tracksExpanded by remember(id) { mutableStateOf(false) }
    val pageScroll = rememberLazyListState()
    val trackScroll = rememberLazyListState()
    val playerId by PlayerController.currentId.collectAsState()
    var pageBounds by remember { mutableStateOf(Rect.Zero) }
    var trackBounds by remember { mutableStateOf(Rect.Zero) }
    var trackOverlayBounds by remember { mutableStateOf(Rect.Zero) }
    var touchStartedOnTracks by remember { mutableStateOf(false) }
    var itemCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var trackOffset by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    LaunchedEffect(pageScroll) {
        snapshotFlow { pageScroll.isScrollInProgress }.collect { if (it && !touchStartedOnTracks) tracksExpanded = false }
    }
    LaunchedEffect(trackScroll) {
        snapshotFlow { trackScroll.isScrollInProgress }.collect { if (it) tracksExpanded = true }
    }
    val controls: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { PlayerController.playList(songs, 0, "artist:${ar.id}", ar.name) },
                modifier = Modifier.weight(1f, fill = false),
                enabled = songs.isNotEmpty(),
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface),
            ) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
                Text(t("play"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(
                onClick = { PlayerController.playList(songs, 0, "artist:${ar.id}", ar.name, shuffle = true) },
                modifier = Modifier.weight(1f, fill = false),
                enabled = songs.isNotEmpty(),
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Icon(Icons.Rounded.Shuffle, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
                Text(t("shuffle"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { downloadUrl(api.zipUrl(artist = ar.id), "${ar.name}.zip") }, Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Download, t("download_archive"))
            }
            if (AppState.downloadsPluginActive) IconButton(
                enabled = actions.subscriptionsLoaded && (subscription == null || !actions.subscriptions.busy(subscription.id)),
                onClick = { subscribing = true },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(if (subscription != null) Icons.Rounded.Notifications else Icons.Rounded.NotificationsNone,
                    if (subscription != null) t("artist_subscription") else t("subscribe_to_artist"))
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { pageBounds = it.boundsInWindow() }) {
        val wide = maxWidth > 840.dp
        val portrait = maxHeight > maxWidth
        LaunchedEffect(portrait) { if (portrait) tracksExpanded = false }
        val side = if (wide) 40.dp else 16.dp
        val photoLimit = (maxHeight * if (portrait) 0.70f else 0.55f).coerceAtMost(700.dp)
        val photoWidth = if (portrait) maxWidth else (maxWidth * 0.48f).coerceAtMost(photoLimit * photoRatio)
        val photoHeight = (photoWidth / photoRatio).coerceAtMost(photoLimit)
        val headerHeight = photoHeight.coerceAtLeast(240.dp).coerceAtMost(maxHeight)
        val minimumItemHeight = (maxHeight - 130.dp).coerceAtLeast(0.dp)
        val photo: @Composable () -> Unit = {
            Box(Modifier.width(photoWidth).height(photoHeight).testTag("artist-photo").clip(RoundedCornerShape(0.dp))) {
                when {
                    "photo" in media.media -> {
                        val image = media.media.getValue("photo")
                        AsyncImage(
                            coil3.request.ImageRequest.Builder(coil3.compose.LocalPlatformContext.current)
                                .data(api.mediaUrl("artist", "photo", media.key) + "&v=${image.updatedAt}")
                                .size(coil3.size.Size.ORIGINAL).build(),
                            ar.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopStart,
                            onSuccess = { state ->
                                val w = state.result.image.width
                                val h = state.result.image.height
                                if (w > 0 && h > 0) {
                                    val ratio = w.toFloat() / h.toFloat()
                                    photoRatio = ratio
                                    AppState.putPage(AppState.artistPhotoRatios, id, ratio)
                                }
                            }, filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium)
                    }
                    AppState.extendedDecorActive && "header" in media.media -> AnimatedCoverView(api.mediaUrl("artist", "header", media.key), true, Modifier.fillMaxSize())
                    else -> ArtistCover(ar.id, Modifier.fillMaxSize(), size = 600, shape = RoundedCornerShape(0.dp))
                }
                val bg = MaterialTheme.colorScheme.background
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0f to Color.Transparent, 0.58f to Color.Transparent, 0.83f to Color.Black.copy(alpha = 0.62f), 1f to bg)))
                if (AppState.extendedDecorActive && "logo" in media.media) AsyncImage(
                    coil3.request.ImageRequest.Builder(platformContext)
                        .data(api.mediaUrl("artist", "logo", media.key))
                        .size(coil3.size.Size.ORIGINAL)
                        .build(),
                    ar.name,
                    Modifier.align(Alignment.BottomStart).padding(start = side, end = side, bottom = 18.dp)
                        .widthIn(max = if (wide) 360.dp else 260.dp).height(if (wide) 140.dp else 110.dp),
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.BottomStart,
                )
                else Text(ar.name, Modifier.align(Alignment.BottomStart).padding(start = side, end = side, bottom = 16.dp),
                    style = if (wide) MaterialTheme.typography.displayMedium else MaterialTheme.typography.displaySmall,
                    color = Color.White, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        LazyColumn(Modifier.fillMaxSize().testTag("artist-page").pointerInput(id) {
            awaitPointerEventScope {
                var startY: Float? = null
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val touch = event.changes.firstOrNull { it.type == PointerType.Touch }
                    if (touch == null || !touch.pressed) {
                        startY = null
                        touchStartedOnTracks = false
                    } else if (startY == null) {
                        startY = touch.position.y
                        touchStartedOnTracks = trackOverlayBounds.contains(touch.position + pageBounds.topLeft)
                    } else if (!touchStartedOnTracks && kotlin.math.abs(touch.position.y - startY) > viewConfiguration.touchSlop) {
                        tracksExpanded = false
                    }
                }
            }
        }, state = pageScroll, contentPadding = PaddingValues(bottom = 130.dp)) {
            item {
              Box(Modifier.fillMaxWidth().then(if (!portrait) Modifier.heightIn(min = minimumItemHeight) else Modifier).onGloballyPositioned { itemCoordinates = it }) {
              Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth()) {
                    if (portrait) {
                        Column {
                            photo()
                            Column(Modifier.fillMaxWidth().padding(horizontal = side)) {
                                Spacer(Modifier.height(8.dp))
                                Text(counts, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                controls()
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().height(headerHeight)) {
                            photo()
                            Column(Modifier.weight(1f).fillMaxHeight().padding(start = side, end = side, top = 48.dp)) {
                                controls()
                                Spacer(Modifier.height(10.dp))
                                Text(counts, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (songs.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { coordinates ->
                                        trackBounds = Rect(coordinates.positionInWindow(), Size(coordinates.size.width.toFloat(), coordinates.size.height.toFloat()))
                                        itemCoordinates?.takeIf { it.isAttached }?.let { trackOffset = it.localPositionOf(coordinates, Offset.Zero) }
                                    })
                                }
                            }
                        }
                    }
                    Row(Modifier.align(Alignment.TopStart).fillMaxWidth().statusBarsPadding().padding(top = 8.dp, start = 4.dp, end = 4.dp)) {
                        OnPhotoButton(t("back"), Icons.AutoMirrored.Rounded.ArrowBack) { AppState.back() }
                        Spacer(Modifier.weight(1f))
                        OnPhotoButton(t("edit_artist"), Icons.Rounded.Edit) { TagEditorState.openArtist(ar) }
                    }
                }
                listOf(t("albums") to full, t("singles_and_eps") to singles, t("appears_on") to appearsOn).forEach { (title, list) ->
                    if (list.isNotEmpty()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(title, Modifier.padding(start = side, top = 14.dp, bottom = 6.dp), style = MaterialTheme.typography.headlineSmall)
                            HRow(contentPadding = PaddingValues(horizontal = side - 6.dp)) {
                                items(list.sortedByDescending { it.year }, key = { it.id }) { al ->
                                    AlbumCard(al, Modifier.width(if (wide) 180.dp else 150.dp)) { AppState.open(Screen.AlbumPage(al.id)) }
                                }
                            }
                        }
                    }
                }
                if (portrait && songs.isNotEmpty()) Text(t("tracks"), Modifier.padding(start = side, top = 20.dp, bottom = 6.dp), style = MaterialTheme.typography.headlineSmall)
              }
        if (!portrait && songs.isNotEmpty() && trackBounds.width > 0f && trackBounds.height > 0f && trackBounds.bottom > pageBounds.top) {
            val top = trackOffset.y
            val left = trackOffset.x
            val viewportTop = trackBounds.top - pageBounds.top
            val normalHeight = with(density) { trackBounds.height.toDp() }
            val availableHeight = with(density) { (pageBounds.height - viewportTop).coerceAtLeast(0f).toDp() } -
                if (playerId != null) 84.dp else 0.dp
            val expandedHeight = availableHeight.coerceAtLeast(normalHeight)
            val listHeight by animateDpAsState(if (tracksExpanded) expandedHeight else normalHeight, tween(280))
            val transitionWidth = 48.dp
            val transitionHeight = (listHeight - normalHeight).coerceAtLeast(0.dp)
            Box(Modifier.offset { IntOffset((left - transitionWidth.toPx()).toInt(), (top + normalHeight.toPx()).toInt()) }
                .width(transitionWidth).height(transitionHeight).background(Brush.horizontalGradient(
                    listOf(Color.Transparent, MaterialTheme.colorScheme.background))))
            Box(Modifier.offset { IntOffset(left.toInt(), top.toInt()) }
                .width(with(density) { trackBounds.width.toDp() }).height(listHeight).testTag("artist-tracks")
                .onGloballyPositioned { trackOverlayBounds = it.boundsInWindow() }
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(id) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Scroll) tracksExpanded = true
                            if (event.type == PointerEventType.Exit && event.changes.any { it.type == PointerType.Mouse }) tracksExpanded = false
                        }
                    }
                }) {
                LazyColumn(Modifier.fillMaxSize(), state = trackScroll, contentPadding = PaddingValues(bottom = 24.dp)) {
                    itemsIndexed(songs, key = { _, song -> song.id }) { i, song ->
                        SongRow(song, onClick = { PlayerController.playList(songs, i, "artist:${ar.id}", ar.name) })
                    }
                }
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(32.dp).background(
                    Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.background))))
            }
        }
              }
            }
            if (portrait) itemsIndexed(songs, key = { _, s -> s.id }) { i, s ->
                Box(Modifier.padding(horizontal = side - 12.dp)) {
                    if (wide) TrackTableRow(s) { PlayerController.playList(songs, i, "artist:${ar.id}", ar.name) }
                    else SongRow(s, onClick = { PlayerController.playList(songs, i, "artist:${ar.id}", ar.name) })
                }
            }
        }
    }
}

/** Строка-таблица для ПК (как в YouTube Music): обложка, название, исполнители, альбом, длительность. */
@Composable
private fun TrackTableRow(s: Song, onClick: () -> Unit) {
    val st by PlayerController.state.collectAsState()
    val current = st.current?.id == s.id
    var menu by remember { mutableStateOf(false) }
    var menuPosition by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Box(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).desktopContextMenuAt { menuPosition = it; menu = true }.handCursor().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Cover(s.coverArt, Modifier.size(44.dp), size = 120, shape = MaterialTheme.shapes.extraSmall)
        Spacer(Modifier.width(16.dp))
        Text(s.title, Modifier.weight(2f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        val firstArtist = s.artistList.firstOrNull { it.id.isNotEmpty() }
        Text(s.artistLine, Modifier.weight(1.4f).padding(horizontal = 8.dp).clickable(enabled = firstArtist != null) { firstArtist?.let { AppState.open(Screen.ArtistPage(it.id)) } },
            style = MaterialTheme.typography.bodyMedium, maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(s.album, Modifier.weight(1.4f).padding(horizontal = 8.dp).clickable(enabled = s.albumId.isNotEmpty()) { AppState.open(Screen.AlbumPage(s.albumId)) },
            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // место под сердечко есть всегда, иначе у лайкнутых треков колонки уезжают
        Box(Modifier.size(16.dp)) {
            if (AppState.isStarred(s)) Icon(Icons.Rounded.Favorite, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Text(fmtTime(s.duration * 1000L), Modifier.width(56.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            if (!desktopContextMenus) TipIconButton(t("track_actions"), { menu = true }) { Icon(Icons.Rounded.MoreVert, t("track_actions")) }
            if (!desktopContextMenus) SongMenu(s, menu) { menu = false }
        }
    }
    if (desktopContextMenus) Box(Modifier.offset { IntOffset(menuPosition.x.toInt(), menuPosition.y.toInt()) }) {
        SongMenu(s, menu) { menu = false }
    }
    }
}

@Composable
fun FavoritesScreen() {
    val songs = AppState.favorites
    Column(Modifier.fillMaxSize()) {
        TopBar(t("favorites")) {
            TipIconButton(t("download_archive"), { AppState.api?.let { downloadUrl(it.zipUrl(starred = true), "Любимое.zip") } }) {
                Icon(Icons.Rounded.Download, t("download_archive"))
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
            item {
                CollectionPanel(wallCovers(songs)) {
                    Icon(Icons.Rounded.Favorite, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    Text("${tracksCount(songs.size)} · ${fmtMinutes(songs.sumOf { it.duration } / 60.0)}",
                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                PlayShuffleRow(songs, "starred", t("favorites"))
            }
            itemsIndexed(songs, key = { _, s -> s.id }) { i, s ->
                SongRow(s, onClick = { PlayerController.playList(songs, i, "starred", t("favorites")) })
            }
            if (songs.isEmpty()) item { EmptyState(t("mark_tracks_with_a_heart_to_see_them_here"), Icons.Rounded.Favorite) }
        }
    }
}

/** Строка плейлиста со своим ключом: один трек может стоять в плейлисте несколько раз. */
private class PlaylistRow(val key: Long, val song: Song)

@Composable
fun PlaylistScreen(id: String) {
    val actions = AppState.collections
    val pl = actions.pages[id]
    val busy = actions.playlists.busy(id)
    var version by remember(id) { mutableStateOf(0) }
    // строки на экране: удалённая убирается сразу, сервер догоняет в фоне
    val rows = remember(id) { mutableStateListOf<PlaylistRow>() }
    var nextKey by remember(id) { mutableStateOf(0L) }
    // удаление на сервере — по номеру строки, поэтому запросы строго по очереди
    val removing = remember(id) { Mutex() }
    var editing by remember(id) { mutableStateOf(false) }
    var draftOrigin by remember(id) { mutableStateOf<List<PlaylistRow>>(emptyList()) }
    var dirty by remember(id) { mutableStateOf(false) }
    var showUnsavedDialog by remember(id) { mutableStateOf(false) }
    var exitAfterDiscard by remember(id) { mutableStateOf(false) }
    var dragKey by remember(id) { mutableStateOf<Long?>(null) }
    var dragY by remember(id) { mutableFloatStateOf(0f) }
    var swipeKey by remember(id) { mutableStateOf<Long?>(null) }
    var swipeX by remember(id) { mutableFloatStateOf(0f) }
    val listState = rememberLazyListState()
    LaunchedEffect(id, version, busy, editing) {
        if (!busy && !editing) actions.loadPage(id)
    }
    LaunchedEffect(pl) {
        if (editing) return@LaunchedEffect
        val fresh = pl ?: return@LaunchedEffect
        // тот же трек на том же месте сохраняет ключ: иначе через секунду после открытия (пришёл ответ сервера
        // вместо кэша) пересоздаются все строки, и открытое меню трека закрывается
        val old = rows.toList()
        var key = nextKey
        val updated = fresh.entry.mapIndexed { i, s ->
            old.getOrNull(i)?.takeIf { it.song.id == s.id }?.let { PlaylistRow(it.key, s) } ?: PlaylistRow(key++, s)
        }
        nextKey = key
        if (updated.size == old.size && updated.indices.all { updated[it].key == old[it].key && updated[it].song == old[it].song }) return@LaunchedEffect
        rows.clear()
        rows.addAll(updated)
    }
    if (busy && actions.playlists.visible.none { it.id == id }) {
        Column(Modifier.fillMaxSize()) { TopBar("", back = true); EmptyState(t("deleting_playlist")) }
        return
    }
    val p = pl
    if (p == null) { Column(Modifier.fillMaxSize()) { TopBar("", back = true); EmptyState(t("loading")) }; return }
    val visibleRows = rows.filter { AppState.songVisible(it.song) }
    val songs = visibleRows.map { it.song }
    // стена обложек — по загруженному списку: при удалении трека она не перестраивается
    val covers = remember(p) { wallCovers(p.entry) }
    fun remove(row: PlaylistRow) {
        val index = rows.indexOf(row)
        if (index < 0) return
        rows.removeAt(index)
        AppState.launch { a ->
            removing.withLock {
                try {
                    a.removeFromPlaylist(p.id, index)
                } catch (e: Exception) {
                    version++  // не вышло — показать то, что на сервере
                    throw e
                }
                actions.pages[p.id] = p.copy(entry = rows.map { it.song }, songCount = rows.size)
            }
            AppState.refreshPlaylists()
        }
    }
    fun saveDraft(exitPageAfter: Boolean = false) {
        val snapshot = rows.map { it.song }
        val ids = snapshot.map { it.id }
        editing = false
        dirty = false
        draftOrigin = emptyList()
        AppState.launch { a ->
            removing.withLock {
                try {
                    a.replacePlaylistSongs(p.id, p.name, ids)
                    actions.pages[p.id] = p.copy(entry = snapshot, songCount = snapshot.size)
                    AppState.playlistCovers[p.id] = wallCovers(snapshot)
                    AppState.say(t("changes_saved"))
                } catch (e: Exception) {
                    version++
                    throw e
                }
            }
            AppState.refreshPlaylists()
        }
        if (exitPageAfter) AppState.back()
    }
    fun discardDraft(exitPageAfter: Boolean = false) {
        rows.clear()
        rows.addAll(draftOrigin)
        editing = false
        dirty = false
        draftOrigin = emptyList()
        if (exitPageAfter) AppState.back()
    }
    fun requestBack() {
        if (!editing) { AppState.back(); return }
        if (!dirty) { editing = false; draftOrigin = emptyList(); return }
        exitAfterDiscard = true
        showUnsavedDialog = true
    }
    PlatformBackHandler(editing) { requestBack() }
    if (showUnsavedDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedDialog = false },
            title = { Text(t("unsaved_changes")) },
            text = { Text(t("save_the_new_order_and_removals_in_this_playlist")) },
            confirmButton = {
                TextButton(onClick = { showUnsavedDialog = false; saveDraft(exitPageAfter = exitAfterDiscard) }) {
                    Text(t("save"))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { showUnsavedDialog = false; discardDraft(exitPageAfter = exitAfterDiscard) }) {
                        Text(t("discard"))
                    }
                    TextButton(onClick = { showUnsavedDialog = false }) {
                        Text(t("cancel"))
                    }
                }
            },
        )
    }
    Column(Modifier.fillMaxSize()) {
        TopBar(if (editing) t("reorder") else "", back = true, onBack = { requestBack() }) {
            TipIconButton(
                if (editing) t("save_order") else t("reorder_tracks"),
                {
                    if (!editing) {
                        draftOrigin = rows.toList()
                        dirty = false
                        editing = true
                    } else if (dirty) {
                        saveDraft(exitPageAfter = false)
                    } else {
                        editing = false
                        draftOrigin = emptyList()
                    }
                },
            ) {
                Icon(if (editing) Icons.Rounded.Check else Icons.Rounded.SwapVert,
                    if (editing) t("save_order") else t("reorder_tracks"))
            }
            TipIconButton(t("download_archive"), { AppState.api?.let { downloadUrl(it.zipUrl(playlist = p.id), "${p.name}.zip") } }) { Icon(Icons.Rounded.Download, t("download_archive")) }
            PlaylistMenuButton(p)
        }
        val headerTarget = if (editing) 0f else 1f
        val headerP by animateFloatAsState(headerTarget, tween(260, easing = FastOutSlowInEasing))
        val headerAnimating = headerP != headerTarget
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 120.dp)) {
            item(key = "head") {
                // Одна переменная headerP двигает и высоту якоря, и смещение шапки строго 1:1 —
                // шапка уезжает вверх за верхнюю панель точно с той же скоростью, что поднимаются треки,
                // и обрезается по краю (clipToBounds), не наезжая на список.
                if (headerP > 0.001f) {
                    Box(Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val h = (placeable.height * headerP).toInt().coerceAtLeast(1)
                        layout(placeable.width, h) {
                            placeable.place(0, h - placeable.height)
                        }
                    }) {
                        Column {
                            CollectionPanel(covers) {
                                BigTitle(p.name, TextAlign.Start)
                                Spacer(Modifier.height(4.dp))
                                Text("${tracksCount(songs.size)} · ${fmtMinutes(songs.sumOf { it.duration } / 60.0)}",
                                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                            PlayShuffleRow(songs, "playlist:${p.id}", p.name)
                        }
                    }
                } else {
                    // Минимальный якорь 1 dp, чтобы LazyColumn держал прокрутку за шапку
                    Spacer(Modifier.fillMaxWidth().height(1.dp))
                }
            }
            items(visibleRows, key = { it.key }) { row ->
                val key = row.key
                val dragging = editing && dragKey == key
                var rowH by remember { mutableFloatStateOf(1f) }
                var rowW by remember { mutableFloatStateOf(1f) }
                val offX = if (editing && swipeKey == key) swipeX else 0f
                // как в очереди «Далее»: вверх/вниз — менять порядок, в стороны — удалить
                val gesture = if (!editing) Modifier else Modifier.pointerInput(key, editing) {
                    var axis = 0 // 0 — не ясно, 1 — вертикально (перестановка), 2 — горизонтально (удаление)
                    detectDragGestures(
                        onDragStart = { axis = 0 },
                        onDragEnd = {
                            if (axis == 2 && kotlin.math.abs(swipeX) > rowW * 0.35f) {
                                val idx = rows.indexOfFirst { it.key == key }
                                if (idx >= 0) {
                                    rows.removeAt(idx)
                                    dirty = true
                                }
                            }
                            dragKey = null; dragY = 0f; swipeKey = null; swipeX = 0f
                        },
                        onDragCancel = { dragKey = null; dragY = 0f; swipeKey = null; swipeX = 0f },
                    ) { change, delta ->
                        change.consume()
                        if (axis == 0) axis = if (kotlin.math.abs(delta.y) >= kotlin.math.abs(delta.x)) 1 else 2
                        val cur = rows.indexOfFirst { it.key == key }
                        if (cur < 0) return@detectDragGestures
                        if (axis == 1) {
                            dragKey = key
                            dragY += delta.y
                            val target = when {
                                dragY > rowH / 2 && cur < rows.lastIndex -> cur + 1
                                dragY < -rowH / 2 && cur > 0 -> cur - 1
                                else -> -1
                            }
                            if (target >= 0) {
                                // Атомарная перестановка внутри snapshot: список перестраивается
                                // за один кадр без промежуточного состояния и без срыва жеста
                                androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                                    val item = rows.removeAt(cur)
                                    rows.add(target, item)
                                    dirty = true
                                }
                                dragY += if (target > cur) -rowH else rowH
                            }
                        } else {
                            swipeKey = key
                            swipeX += delta.x
                        }
                    }
                }
                Box(
                    Modifier
                        .then(
                            if (dragging || headerAnimating) Modifier.zIndex(if (dragging) 1f else 0f)
                            else Modifier.animateItem(
                                fadeInSpec = null,
                                fadeOutSpec = tween(220),
                                placementSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
                            )
                        )
                        .onSizeChanged { rowH = it.height.toFloat().coerceAtLeast(1f); rowW = it.width.toFloat().coerceAtLeast(1f) }
                        .graphicsLayer {
                            translationY = if (dragging) dragY else 0f
                            translationX = offX
                            alpha = 1f - (kotlin.math.abs(offX) / rowW).coerceIn(0f, 0.8f)
                            shadowElevation = if (dragging) 8f else 0f
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                            clip = dragging
                        }
                        .background(if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent, RoundedCornerShape(12.dp))
                ) {
                    SongRow(
                        row.song,
                        onClick = {
                            if (!editing) {
                                val list = songs
                                PlayerController.playList(list, visibleRows.indexOf(row).coerceAtLeast(0), "playlist:${p.id}", p.name)
                            }
                        },
                        clickable = !editing,
                        coverModifier = gesture,
                        onRemoveFromPlaylist = if (busy || editing) null else ({ remove(row) }),
                        trailing = {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = editing,
                                enter = expandHorizontally(tween(240)) + fadeIn(tween(200)),
                                exit = shrinkHorizontally(tween(220)) + fadeOut(tween(160)),
                            ) {
                                Box(gesture.size(40.dp), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.DragHandle, t("drag"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        },
                    )
                }
            }
            if (visibleRows.isEmpty()) item(key = "empty") { EmptyState(t("the_playlist_is_empty_open_a_track_menu_and_choo"), Icons.AutoMirrored.Rounded.QueueMusic) }
        }
    }
}

/** Результаты поиска прямо на текущем экране. */
@Composable
fun SearchResults(q: String) {
    var result by remember { mutableStateOf(SearchResult()) }
    var loaded by remember { mutableStateOf(false) }
    val res = result.copy(album = AppState.visibleAlbums(result.album), song = AppState.visibleSongs(result.song))
    LaunchedEffect(q) {
        loaded = false
        delay(250)
        AppState.launch { result = it.search(q); loaded = true }
    }
    if (loaded && res.artist.isEmpty() && res.album.isEmpty() && res.song.isEmpty()) {
        EmptyState(t("nothing_found"), Icons.Rounded.SearchOff)
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
        if (res.artist.isNotEmpty()) {
            item { SectionTitle(t("artists")) }
            item {
                HRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                    items(res.artist) { a -> ArtistCard(a, Modifier.width(120.dp)) { AppState.open(Screen.ArtistPage(a.id)) } }
                }
            }
        }
        if (res.album.isNotEmpty()) {
            item { SectionTitle(t("albums")) }
            item {
                HRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                    items(res.album) { a -> AlbumCard(a, Modifier.width(150.dp)) { AppState.open(Screen.AlbumPage(a.id)) } }
                }
            }
        }
        if (res.song.isNotEmpty()) item { SectionTitle(t("tracks")) }
        itemsIndexed(res.song) { i, s -> SongRow(s, onClick = { PlayerController.playList(res.song, i, "search", q) }) }
    }
}

@Composable
fun AvatarLetter(name: String) {
    Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.titleMedium)
    }
}


private val SINGLE_SUFFIX = Regex("""\s*[-–—]\s*(single|ep)\s*$|\s*[(\[](single|ep)[)\]]\s*$""", RegexOption.IGNORE_CASE)

/** Сингл/EP — по приписке в конце названия альбома. */
fun isSingle(albumName: String): Boolean = SINGLE_SUFFIX.containsMatchIn(albumName)

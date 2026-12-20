package ru.libra.music.ui

import ru.libra.music.t
import ru.libra.music.Prefs
import ru.libra.music.data.json
import ru.libra.music.LibraryCache
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.setValue
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.Disposable
import coil3.size.Size as CoilSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.libra.music.data.Album
import ru.libra.music.data.Api
import ru.libra.music.data.Playlist
import ru.libra.music.data.Session
import ru.libra.music.data.Song
import ru.libra.music.player.PlayerController
import androidx.compose.ui.graphics.Color

private val ROOT_SCREENS = listOf(Screen.Home, Screen.Library, Screen.Favorites, Screen.Stats, Screen.More)
private const val MAX_ROOT_HISTORY = 20

private const val SONG_PAGE = 1000
private const val CACHE_META = "meta"
private const val CACHE_ALBUMS = "albums"
private const val CACHE_FAVORITES = "favorites"
private const val CACHE_PLAYLISTS = "playlists"
private const val LOAD_RETRIES = 3
private const val SNAP_AFTER_RETURN_MS = 600L
private const val RETRY_MS = 3000L
private val REFRESH_ON_RETURN = 2.minutes
private const val RECHECK_MS = 20_000L
private const val RECHECK_TRIES = 6
private const val HOME_ROW = 24
private const val PAGE_CACHE_LIMIT = 40
/** Всё, что отмечено до этой минуты, — импорт старого «Любимого»: он идёт снизу и в обратном порядке (см. orderFavorites). */
private const val FAVORITES_IMPORT_END = "2026-11-03T01:47"

@Serializable
private data class SongCacheMeta(val stamp: String, val chunks: Int)

/** Новые отметки сверху, под ними прежнее «Любимое» в перевёрнутом порядке. */
private fun orderFavorites(list: List<Song>): List<Song> {
    val (old, fresh) = list.partition { it.starred.orEmpty() < FAVORITES_IMPORT_END }
    return fresh.sortedByDescending { it.starred } + old.sortedBy { it.starred }
}

/** Экраны (свой простой стек навигации). */
sealed interface Screen {
    data object Home : Screen
    data object Library : Screen
    data object Favorites : Screen
    data object Stats : Screen
    data object More : Screen
    data object History : Screen
    data object Settings : Screen
    data object Plugins : Screen
    data object Trash : Screen
    data object Downloads : Screen
    data object LibraryStats : Screen
    data object RecentTracks : Screen
    data class AlbumList(val type: String, val title: String) : Screen
    data class AlbumPage(val id: String) : Screen
    data class ArtistPage(val id: String) : Screen
    data class PlaylistPage(val id: String) : Screen
}

object AppState {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var session by mutableStateOf(Session.load())
    var api by mutableStateOf(session?.let { Api(it) })

    val stack = mutableStateListOf<Screen>(Screen.Home)
    val screen: Screen get() = stack.last()

    var nowPlayingOpen by mutableStateOf(false)
    /** Доля открытия большого плеера 0..1 (морф из мини-плеера); пишет каркас приложения. */
    var playerMorphProgress by mutableStateOf(0f)
    /** Скорость хода плеера (доля в секунду) в момент отпускания пальца при закрытии:
     *  анимация продолжает движение с неё, а не стартует с нуля рывком. */
    var playerReleaseVelocity by mutableStateOf(0f)
    /** Настоящие границы карточки мини-плеера и её обложки (в корне окна): переход
     *  плеера целится ровно в них, иначе последний кадр не совпадает с мини-плеером. */
    var miniCardBounds by mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
    var miniCoverBounds by mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
    /** Узкий экран (телефон) — редакторы открываются на весь экран. */
    var narrow by mutableStateOf(false)
    /** Открыть выдвижное меню (есть только на узком экране). */
    var openDrawer: (() -> Unit)? = null
    var libraryTab by mutableStateOf(0)
    var toast by mutableStateOf<String?>(null)
    /** Над окном приложения на ПК перетаскивают файлы для загрузки. */
    var dragFilesHover by mutableStateOf(false)
    /** Показывать ли визуализатор спектра в мини-плеере и большом плеере. */
    var visualizerEnabled by mutableStateOf(Prefs.get("visualizer_enabled") != "false")
        private set

    fun updateVisualizerEnabled(enabled: Boolean) {
        visualizerEnabled = enabled
        Prefs.set("visualizer_enabled", enabled.toString())
    }

    /** Установленные на сервере плагины и локально выключенные пользователем (быстрое вкл/выкл в меню). */
    var serverPlugins by mutableStateOf<List<ru.libra.music.data.PluginInfo>>(emptyList())
        private set
    var pluginsLoaded by mutableStateOf(false)
        private set
    var disabledPlugins by mutableStateOf(
        Prefs.get("disabled_plugins").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    )
        private set

    fun isPluginActive(id: String): Boolean =
        serverPlugins.any { it.id == id } && id !in disabledPlugins

    val applePluginActive: Boolean get() = isPluginActive("apple")
    /** Плагин «Расширенное оформление»: фоны, баннеры, логотипы, анимации и автопоиск Apple Music. */
    val extendedDecorActive: Boolean get() = isPluginActive("apple")
    val downloadsPluginActive: Boolean get() = isPluginActive("downloads") && collections.linkDownloadsAvailable

    fun togglePlugin(id: String, enabled: Boolean) {
        val next = if (enabled) disabledPlugins - id else disabledPlugins + id
        disabledPlugins = next
        Prefs.set("disabled_plugins", next.sorted().joinToString(","))
    }

    fun refreshPlugins() {
        val a = api ?: return
        scope.launch {
            runCatching { a.plugins().plugins }
                .onSuccess { list ->
                    if (api === a) {
                        serverPlugins = list
                        pluginsLoaded = true
                    }
                }
                .onFailure {
                    if (api === a) pluginsLoaded = true
                }
        }
    }

    // кэш библиотеки
    private var storedAlbums by mutableStateOf<List<Album>>(emptyList())
    val albums by derivedStateOf { visibleAlbums(storedAlbums) }
    private var storedSongs by mutableStateOf<List<Song>>(emptyList())
    val songs by derivedStateOf { visibleSongs(storedSongs) }
    private var songIndexFor: List<Song>? = null
    private var songIndex: Map<String, Song> = emptyMap()
    /** Треки по id: строится один раз на список (24 тыс. треков), а не при каждом заходе на экран. */
    val songById: Map<String, Song>
        get() {
            val list = songs
            if (songIndexFor !== list) { songIndex = list.associateBy { it.id }; songIndexFor = list }
            return songIndex
        }
    /** Сколько треков уже скачано и сколько всего, пока показывать ещё нечего. */
    var songsProgress by mutableStateOf<Pair<Int, Int>?>(null)
    internal var collections by mutableStateOf(CollectionActions())
        private set
    val playlists get() = collections.playlists.visible
    private var storedFavorites by mutableStateOf<List<Song>>(emptyList())
    val favorites by derivedStateOf { visibleSongs(if (wantedStars.isEmpty()) storedFavorites else
        orderFavorites(storedFavorites.filter { it.id !in wantedStars } + wantedStars.values.filter { it.isStarred })) }
    var animatedAlbums by mutableStateOf<Set<String>>(emptySet())
    var animatedTracks by mutableStateOf<Set<String>>(emptySet())
    /** Обложки для стены на карточках плейлистов: плейлист → обложки. */
    val playlistCovers = mutableStateMapOf<String, List<String>>()
    var loading by mutableStateOf(false)
    var homeFavoritesLoading by mutableStateOf(false)
        private set
    var homeLibraryLoading by mutableStateOf(false)
        private set
    var homeAlbumsLoading by mutableStateOf(false)
        private set
    var homeFrequentLoading by mutableStateOf(false)
        private set
    /** Не удалось загрузить библиотеку даже после повторов: экран покажет кнопку. */
    var libraryError by mutableStateOf<String?>(null)
    /** Запрос в поле поиска: результаты показываются прямо на главной и в разделах библиотеки. */
    var searchQuery by mutableStateOf("")
    private var storedHomeFrequent by mutableStateOf<List<Album>>(emptyList())
    val homeFrequent by derivedStateOf { visibleAlbums(storedHomeFrequent) }
    var history by mutableStateOf<List<ru.libra.music.data.HistoryItem>?>(null)
    val statsByPeriod = mutableStateMapOf<String, ru.libra.music.data.Stats>()
    /** Последние данные открытых страниц: при возврате страница сразу на месте, вместе с прокруткой. */
    val albumPages = LinkedHashMap<String, Album>()
    val artistPages = LinkedHashMap<String, Pair<ru.libra.music.data.Artist, List<Song>>>()
    val albumMediaPages = LinkedHashMap<String, ru.libra.music.data.MediaInfo>()
    val artistMediaPages = LinkedHashMap<String, ru.libra.music.data.MediaInfo>()
    val artistPhotoRatios = LinkedHashMap<String, Float>()
    val albumMediaVersions = HashMap<String, Int>()
    val artistMediaVersions = HashMap<String, Int>()
    val albumPageVersions = HashMap<String, Int>()
    val artistPageVersions = HashMap<String, Int>()
    private var cachedVersion: String? = null
    private var lastRefresh: TimeSource.Monotonic.ValueTimeMark? = null
    /** Принудительная имитация отсутствия сети (для проверки интерфейса на ПК). */
    var forceOffline = false
    /** Есть ли сеть. Без неё приложение работает на сохранённых данных и не показывает ошибки. */
    var online by mutableStateOf(true)
    /** Скрыт ли значок «нет сети» до следующего запуска приложения. */
    var offlineBadgeHidden by mutableStateOf(false)
    /** Сколько секунд осталось до следующей попытки подключения, пока сети нет. */
    var offlineRetrySeconds by mutableStateOf(0)
    /** Идёт ли сейчас попытка подключения к серверу (показываем крутящийся индикатор в значке). */
    var offlineChecking by mutableStateOf(false)
    private var offlineRecheckJob: Job? = null
    private var cachedAlbumsFor: List<Song>? = null
    private var cachedAlbumsCount = -1
    private var cachedAlbumIds: Set<String> = emptySet()

    /** Доступен ли трек локально (скачан в офлайн-кэш). */
    fun isSongCached(songId: String): Boolean = PlayerController.localFiles(songId) != null

    /** Есть ли в альбоме хотя бы один локально сохранённый трек. */
    fun isAlbumCached(album: Album): Boolean {
        if (album.song.isNotEmpty()) return album.song.any { isSongCached(it.id) }
        albumPages[album.id]?.song?.takeIf { it.isNotEmpty() }?.let { return it.any { s -> isSongCached(s.id) } }
        val list = songs
        val count = OfflineFavorites.savedCount()
        if (cachedAlbumsFor !== list || cachedAlbumsCount != count) {
            cachedAlbumIds = list.asSequence()
                .filter { it.albumId.isNotEmpty() && isSongCached(it.id) }
                .map { it.albumId }
                .toSet()
            cachedAlbumsFor = list
            cachedAlbumsCount = count
        }
        return album.id in cachedAlbumIds
    }
    /**
     * Вкладка только что снова показана: всё, что поменялось в фоне, встаёт на место сразу, без анимации.
     * В скрытой вкладке браузер не рисует кадры, поэтому анимации перехода иначе дожидались бы возврата.
     */
    var snapTransitions by mutableStateOf(false)
    /**
     * Ступени размера обложек плеера: те же адреса попадут в кэш заранее. По одному на место (мини-плеер, большой плеер):
     * раньше размеры копились, и любой промежуточный (во время анимации) дальше заранее раскодировался для каждого
     * трека — лишние 10 МБ на смену трека.
     */
    val playerCoverSizes = HashMap<String, Int>()
    private var coverWatchStarted = false

    init {
        PlayerController.api = api
        ru.libra.music.data.coverAlias = { coverAliasOf(it) }
    }

    private var aliasSongs: List<Song>? = null
    private var aliasAlbums: List<Album>? = null
    private var aliasMap: Map<String, String> = emptyMap()

    /** id трека/альбома → отпечаток обложки из списка библиотеки (там обложки уже новые). */
    private fun coverAliasOf(id: String): String? {
        val s = songs
        val a = albums
        if (aliasSongs !== s || aliasAlbums !== a) {
            val m = HashMap<String, String>(s.size + a.size)
            s.forEach { if (ru.libra.music.data.isArtId(it.coverArt)) m["mf-${it.id}"] = it.coverArt }
            a.forEach { if (ru.libra.music.data.isArtId(it.coverArt)) m["al-${it.id}"] = it.coverArt }
            aliasMap = m
            aliasSongs = s
            aliasAlbums = a
        }
        val key = if (id.length > 3 && id[2] == '-') id.substringBefore('_') else return null
        return aliasMap[key]
    }

    /** Веб: запись в историю браузера (кнопка «Назад» браузера и боковая кнопка мыши). */
    var historyPush: (() -> Unit)? = null
    var historyBack: (() -> Unit)? = null

    /** Посещённые разделы: «Назад» проходит их в обратном порядке и лишь потом выходит из приложения. */
    private val rootHistory = mutableListOf<Pair<Screen, Int>>()

    /** Где был интерфейс до шага «Назад» — для «Вперёд» (боковая кнопка мыши на ПК). */
    private class NavSnapshot(val stack: List<Screen>, val libraryTab: Int, val nowPlayingOpen: Boolean, val searchQuery: String)
    private val forwardHistory = mutableListOf<NavSnapshot>()
    private fun snapshot() = NavSnapshot(stack.toList(), libraryTab, nowPlayingOpen, searchQuery)

    fun open(s: Screen) {
        if (s in ROOT_SCREENS) { openRoot(s, null); return }
        forwardHistory.clear()
        nowPlayingOpen = false
        stack.add(s)
        historyPush?.invoke()
    }

    /** Раздел из меню; [tab] — вкладка библиотеки. */
    fun openRoot(s: Screen, tab: Int?) {
        forwardHistory.clear()
        nowPlayingOpen = false
        searchQuery = ""
        val previous = stack.first() to libraryTab
        tab?.let { libraryTab = it }
        if (previous != (s to libraryTab)) {
            rootHistory.remove(previous)
            rootHistory.add(previous)
            if (rootHistory.size > MAX_ROOT_HISTORY) rootHistory.removeAt(0)
        }
        stack.clear(); stack.add(s)
        historyPush?.invoke()
    }

    fun openPlayer() {
        if (nowPlayingOpen) return
        forwardHistory.clear()
        nowPlayingOpen = true
        historyPush?.invoke()
    }

    fun canGoBack(): Boolean = nowPlayingOpen || searchQuery.isNotEmpty() || stack.size > 1 || rootHistory.isNotEmpty() || stack.first() != Screen.Home

    /** «Назад» из интерфейса: в вебе — через историю браузера, чтобы она не расходилась с экраном. */
    fun back(): Boolean {
        if (!canGoBack()) return false
        historyBack?.let { it(); return true }
        return doBack()
    }

    /** Сам шаг назад (веб вызывает его по событию истории браузера). */
    fun doBack(): Boolean {
        val before = snapshot()
        val moved = stepBack()
        if (moved) forwardHistory.add(before)
        return moved
    }

    /** «Вперёд»: вернуть экран, с которого ушли последним шагом «Назад». */
    fun doForward(): Boolean {
        val next = forwardHistory.removeLastOrNull() ?: return false
        // уходим из раздела в другой — текущий запоминается, чтобы «Назад» снова вёл сюда
        val current = stack.first() to libraryTab
        if (current != (next.stack.first() to next.libraryTab)) {
            rootHistory.remove(current)
            rootHistory.add(current)
            if (rootHistory.size > MAX_ROOT_HISTORY) rootHistory.removeAt(0)
        }
        libraryTab = next.libraryTab
        searchQuery = next.searchQuery
        stack.clear(); stack.addAll(next.stack)
        nowPlayingOpen = next.nowPlayingOpen
        return true
    }

    private fun stepBack(): Boolean {
        if (nowPlayingOpen) { nowPlayingOpen = false; return true }
        if (stack.size == 1 && searchQuery.isNotEmpty()) { searchQuery = ""; return true }
        if (stack.size > 1) { stack.removeAt(stack.lastIndex); return true }
        rootHistory.removeLastOrNull()?.let { (root, tab) ->
            libraryTab = tab
            stack.clear(); stack.add(root)
            return true
        }
        if (stack.first() != Screen.Home) {
            stack.clear(); stack.add(Screen.Home)
            return true
        }
        return false
    }

    fun say(msg: String) { toast = msg }

    /** Ссылка внутрь приложения: stats, favorites, more, history, settings, search,
     *  tab/<0..3>, album/<id>, artist/<id>, playlist/<id>, play/<albumId>[/<номер трека>]. */
    fun openLink(link: String) {
        val parts = link.trim('/').split('/')
        when (parts.firstOrNull()) {
            "home" -> open(Screen.Home)
            "stats" -> open(Screen.Stats)
            "favorites" -> open(Screen.Favorites)
            "more" -> open(Screen.More)
            "history" -> open(Screen.History)
            "settings" -> open(Screen.Settings)
            "plugins" -> open(Screen.Plugins)
            "search" -> open(Screen.Home)
            "trash" -> open(Screen.Trash)
            "downloads" -> open(Screen.Downloads)
            "library" -> open(Screen.LibraryStats)
            "tab" -> { open(Screen.Library); libraryTab = parts.getOrNull(1)?.toIntOrNull() ?: 0 }
            "album" -> parts.getOrNull(1)?.let { open(Screen.AlbumPage(it)) }
            "artist" -> parts.getOrNull(1)?.let { open(Screen.ArtistPage(it)) }
            "playlist" -> parts.getOrNull(1)?.let { open(Screen.PlaylistPage(it)) }
            "play" -> parts.getOrNull(1)?.let { id ->
                launch { a ->
                    val al = a.album(id)
                    PlayerController.playList(al.song, parts.getOrNull(2)?.toIntOrNull() ?: 0, "album:$id", al.name)
                    openPlayer()
                }
            }
        }
    }

    fun onLogin(s: Session) {
        session = s
        api = Api(s)
        PlayerController.api = api
        refreshAll()
    }

    fun logout() {
        absentTracks = emptySet(); absentAlbums = emptySet()
        wantedStars.clear(); hiddenTracks.clear(); hiddenAlbums.clear()
        session = null; api = null; PlayerController.api = null
        ru.libra.music.Prefs.set("session", null)
        scope.launch { runCatching { LibraryCache.clear() } }
        Prefs.set("queue_position", null)
        storedAlbums = emptyList(); storedSongs = emptyList(); songsProgress = null; collections = CollectionActions(); storedFavorites = emptyList()
    }

    fun launch(block: suspend (Api) -> Unit) {
        val a = api ?: return
        scope.launch {
            runCatching { block(a) }.onFailure { e ->
                // без сети ошибка запроса ожидаема: об этом уже говорит полоска сверху
                if (online) say(e.message ?: t("error"))
            }
        }
    }

    /** Сеть пропала или вернулась. С возвратом всё обновляется само, перезапуск не нужен. */
    fun onNetworkChanged(available: Boolean) {
        if (online == available) return
        online = available
        if (available) {
            offlineRecheckJob?.cancel()
            offlineRecheckJob = null
            offlineRetrySeconds = 0
            if (api != null) {
                libraryError = null
                scope.launch {
                    chooseServer()  // другая сеть — может отвечать другой адрес (дом / мобильный)
                    refreshAll()
                    PlayerController.onNetworkBack()
                }
            }
        } else {
            startOfflineRecheck()
        }
    }

    private fun startOfflineRecheck() {
        offlineRecheckJob?.cancel()
        val totalSec = (RECHECK_MS / 1000L).toInt().coerceAtLeast(1)
        offlineRetrySeconds = totalSec
        offlineRecheckJob = scope.launch {
            while (!online) {
                for (sec in totalSec downTo 1) {
                    if (online) return@launch
                    offlineRetrySeconds = sec
                    delay(1000L)
                }
                if (online) return@launch
                if (checkServerNow()) return@launch
            }
        }
    }

    private suspend fun checkServerNow(): Boolean {
        offlineChecking = true
        try {
            if (forceOffline) {
                delay(900L)
                return false
            }
            val a = api ?: return false
            val ok = runCatching {
                chooseServer()
                val cur = api ?: a
                cur.ping()
            }.getOrDefault(false)
            if (ok) {
                onNetworkChanged(true)
                return true
            }
            return false
        } finally {
            offlineChecking = false
        }
    }

    /** Кнопка «Обновить сейчас» в окне статуса «нет сети». */
    fun retryOnlineNow() {
        scope.launch {
            if (!checkServerNow() && !online) {
                startOfflineRecheck()
            }
        }
    }

    /**
     * Приложение выбирает первый доступный из адресов, указанных пользователем для этого сервера.
     */
    suspend fun chooseServer() {
        val s = session ?: return
        if (ru.libra.music.Platform.name == "web") return
        val best = ru.libra.music.data.Servers.pick(s.server) ?: return
        val cur = session ?: return
        if (cur.server != s.server || cur.token != s.token) return
        if (best == cur.server.trimEnd('/')) return
        val ns = cur.copy(server = best).also { it.save() }
        session = ns
        api = Api(ns)
        PlayerController.api = api
    }

    fun onPageVisibility(visible: Boolean) {
        if (!visible) { snapTransitions = true; return }
        // вернулись в приложение: за это время могло добавиться новое (раз в пару минут, не чаще)
        val last = lastRefresh
        if (api != null && online && !loading && (last == null || last.elapsedNow() > REFRESH_ON_RETURN)) refreshAll()
        scope.launch {
            delay(SNAP_AFTER_RETURN_MS)
            snapTransitions = false
        }
    }

    /**
     * Обложка и цвета текущего и следующего трека готовятся сразу при смене трека, и в скрытой вкладке тоже:
     * загрузка не зависит от кадров, поэтому при возврате всё уже есть.
     */
    fun watchPlayerCovers(ctx: PlatformContext) {
        coverContext = ctx
        if (coverWatchStarted) return
        coverWatchStarted = true
        scope.launch {
            // окно ±3 трека: при быстром листании следующие обложки должны быть уже в кэше,
            // иначе загрузка не успевает за фликами и Coil продолжает показывать предыдущую картинку
            PlayerController.state.map { st ->
                Triple(st.current?.coverArt, st.index, (-3..3).mapNotNull { st.queue.getOrNull(st.index + it)?.song?.coverArt })
            }
                .distinctUntilChanged()
                .collect { (current, _, window) ->
                    val a = api ?: return@collect
                    current?.takeIf { it.isNotEmpty() }?.let {
                        updateCoverSeed(it)
                        loadCoverSeed(it)
                    }
                    // цвета соседних треков — заранее: при переключении мини-плеер сразу в цветах новой обложки
                    window.forEach { id ->
                        if (id.isNotEmpty()) {
                            loadCoverSeed(id)
                            preloadCoverSeed(id)
                        }
                    }
                    // предзагрузки вне актуального окна отменяем: на медленной сети они иначе
                    // съедают загрузчик и полосу раньше обложки играющего трека
                    pruneCoverSeedJobs(window.toSet())
                    val keepUrls = HashSet<String>()
                    window.filter { it.isNotEmpty() }.forEach { id ->
                        playerCoverSizes.values.toSet().forEach { size ->
                            keepUrls.add(a.coverUrl(id, size))
                            preloadCoverImage(ctx, id, size)
                        }
                    }
                    pruneCoverPreloads(keepUrls)
                }
        }
    }

    /** Сбой сети при запуске проходит сам: несколько попыток, и только потом кнопка «Повторить». */
    fun refreshAll() {
        val a = api ?: return
        lastRefresh = TimeSource.Monotonic.markNow()
        scope.launch {
            loading = true
            homeFavoritesLoading = true
            homeLibraryLoading = true
            homeAlbumsLoading = true
            PlayerController.api = a
            libraryError = null
            for (attempt in 1..LOAD_RETRIES) {
                val result = runCatching { loadLibrary(a) }
                if (result.isSuccess) break
                // сеть пропала: сохранённое уже на экране, а с её возвратом загрузка начнётся снова
                if (!online) break
                if (attempt == LOAD_RETRIES) libraryError = result.exceptionOrNull()?.message ?: t("cannot_connect_to_server")
                else delay(RETRY_MS * attempt)
            }
            loading = false
            homeFavoritesLoading = false
            homeLibraryLoading = false
            homeAlbumsLoading = false
        }
        refreshPlugins()
    }

    /** Файлы на сервере поменялись: сразу обновляем список и коротко допроверяем, если сканирование ещё догоняло. */
    fun refreshSoon() {
        scope.launch {
            refreshAll()
            delay(3_000)
            refreshAll()
            delay(10_000)
            refreshAll()
        }
    }

    fun refreshFrequent() = launch { a ->
        homeFrequentLoading = true
        try {
            val byId = albums.associateBy { it.id }
            val result = a.frequentAlbums(HOME_ROW).mapNotNull { byId[it.albumId] }
            if (api === a) storedHomeFrequent = result
        } finally { homeFrequentLoading = false }
    }

    /** Случайная игра по всей библиотеке: список уже на устройстве, ждать сервер не нужно. */
    fun shuffleAll() {
        if (songs.isEmpty()) say(t("the_track_list_is_still_loading"))
        else PlayerController.shuffleLibrary(songs, t("all_music"))
    }

    private val hiddenTracks = mutableStateMapOf<String, String>()
    private val hiddenAlbums = mutableStateMapOf<String, String>()

    private var absentTracks = emptySet<String>()
    private var absentAlbums = emptySet<String>()

    fun songVisible(song: Song) = song.id !in hiddenTracks && song.albumId !in hiddenAlbums
    fun albumVisible(id: String) = id !in hiddenAlbums

    fun visibleSongs(list: List<Song>) = if (hiddenTracks.isEmpty() && hiddenAlbums.isEmpty()) list
        else list.filter(::songVisible)
    fun visibleAlbums(list: List<Album>) = if (hiddenAlbums.isEmpty()) list else list.filter { it.id !in hiddenAlbums }

    fun restored(group: String) {
        absentTracks -= hiddenTracks.filterValues { it == group }.keys
        absentAlbums -= hiddenAlbums.filterValues { it == group }.keys
        hiddenTracks.entries.removeAll { it.value == group }
        hiddenAlbums.entries.removeAll { it.value == group }
    }

    private fun forgetSongs(ids: Set<String>) {
        storedSongs = storedSongs.filter { it.id !in ids }
        storedFavorites = storedFavorites.filter { it.id !in ids }
        PlayerController.removeSongs(ids)
        TagEditorState.version++
    }

    fun deleteSong(song: Song) = launch { a ->
        if (song.id in hiddenTracks || song.albumId in hiddenAlbums) return@launch
        hiddenTracks[song.id] = ""
        try {
            val group = a.deleteTrack(song.id)
            if (api !== a) return@launch
            hiddenTracks[song.id] = group
        } catch (e: Exception) {
            if (api === a) hiddenTracks.remove(song.id)
            throw e
        }
        forgetSongs(setOf(song.id))
        say(t("x_moved_to_trash", song.title))
    }

    fun deleteAlbum(album: Album) = launch { a ->
        if (album.id in hiddenAlbums) return@launch
        hiddenAlbums[album.id] = ""
        try {
            val group = a.deleteAlbum(album.id)
            if (api !== a) return@launch
            hiddenAlbums[album.id] = group
        } catch (e: Exception) {
            if (api === a) hiddenAlbums.remove(album.id)
            throw e
        }
        val ids = (storedSongs + PlayerController.state.value.queue.map { it.song } + storedFavorites)
            .filter { it.albumId == album.id }.map { it.id }.toSet()
        storedAlbums = storedAlbums.filter { it.id != album.id }
        storedHomeFrequent = storedHomeFrequent.filter { it.id != album.id }
        forgetSongs(ids)
        if (screen == Screen.AlbumPage(album.id)) back()
        say(t("x_moved_to_trash", album.name))
    }

    fun playAlbumNext(album: Album) = launch { a ->
        PlayerController.playNext(a.album(album.id).song)
        say(t("x_will_play_next", album.name))
    }

    /** Добавляет запись в кеш страниц и при переполнении удаляет самую старую (LRU). */
    fun <V> putPage(pages: MutableMap<String, V>, key: String, value: V) {
        pages.remove(key)
        pages[key] = value
        rememberPage(pages)
    }

    /** Ограничивает размер кеша страниц, вытесняя только самые старые записи вместо полной очистки. */
    fun rememberPage(pages: MutableMap<String, *>) {
        while (pages.size > PAGE_CACHE_LIMIT) {
            val it = pages.entries.iterator()
            if (!it.hasNext()) break
            it.next()
            it.remove()
        }
    }

    /** Только плейлисты: полная загрузка качает все треки (30 МБ на 24 тыс.), для правки плейлиста это лишнее. */
    /** Альбом целиком: на карточке есть только сведения об альбоме, треки просим у сервера. */
    fun playAlbum(album: Album, shuffle: Boolean = false) = launch { a ->
        PlayerController.playList(a.album(album.id).song, 0, "album:${album.id}", album.name, shuffle = shuffle)
    }

    fun queueAlbum(album: Album) = launch { a ->
        PlayerController.enqueue(a.album(album.id).song)
        say(t("x_added_to_the_queue", album.name))
    }

    fun refreshPlaylists() = launch { a -> collections.loadPlaylists(a) }

    private suspend fun loadLibrary(a: Api) {
        // Кэш показывается сразу; независимые запросы не задерживают друг друга.
        if (songs.isEmpty()) readCachedLibrary()
        loadHomeParts(
            favorites = {
                try {
                    val revision = starRevision
                    val fresh = orderFavorites(a.starred().song)
                    if (api === a && revision == starRevision && wantedStars.isEmpty()) storedFavorites = fresh
                    if (api === a) applyStars()
                } finally { homeFavoritesLoading = false }
            },
            library = {
                try { syncLibrary(a) } finally { homeLibraryLoading = false; homeAlbumsLoading = false }
            },
            lists = {
                collections.loadPlaylists(a)
                runCatching { animatedAlbums = a.animatedAlbumKeys() }
                runCatching { animatedTracks = a.animatedTrackKeys() }
                loadSettings(a)
            },
        )
        if (api !== a) return
        applyStars()
        runCatching { writeLists() }
        refreshFrequent()
        PlayerController.restoreQueue(songs)
        OfflineFavorites.sync()
    }

    /** Отметки «Любимого» не входят в общий список: они могли поменяться на другом устройстве. */
    private suspend fun applyStars() {
        val stars = storedFavorites.associateBy { it.id }
        val current = storedSongs
        val updated = withContext(Dispatchers.Default) { current.map { s -> s.copy(starred = stars[s.id]?.starred) } }
        if (current === storedSongs) storedSongs = updated
    }

    /** Список на сервере другой (сравниваются версии) — скачать его. Иначе ни одного лишнего запроса. */
    private suspend fun syncLibrary(a: Api) {
        val meta = a.libraryVersion()
        // сервер ещё собирает новый список (файлы только что поменялись): спросить ещё раз позже
        if (meta.building) recheckLibrary(a)
        if (meta.version == cachedVersion && songs.isNotEmpty()) return
        supervisorScope {
        val albumsJob = async {
            try {
                val result = a.libraryAlbums(meta.version)
                val sortedAlbums = withContext(Dispatchers.Default) { result.sortedWith(titleOrder { it.name }) }
                if (api === a) storedAlbums = sortedAlbums
                result
            } finally { homeAlbumsLoading = false }
        }
        val all = ArrayList<Song>(meta.songs)
        for (i in 0 until meta.chunks) {
            all += a.librarySongs(meta.version, i)
            if (songs.isEmpty()) songsProgress = all.size to meta.songs
            yield()
        }
        val stars = storedFavorites.associateBy { it.id }
        val sorted = withContext(Dispatchers.Default) { all.map { it.copy(starred = stars[it.id]?.starred) }.sortedWith(titleOrder { it.title }) }
        // После восстановления с другого устройства объект снова появится в снимке библиотеки.
        if (hiddenTracks.isNotEmpty()) {
            val ids = sorted.mapTo(HashSet()) { it.id }
            (absentTracks intersect ids).forEach(hiddenTracks::remove)
            absentTracks = hiddenTracks.filterValues { it.isNotEmpty() }.keys - ids
        }
        if (api !== a) return@supervisorScope
        storedSongs = sorted
        homeLibraryLoading = false
        songsProgress = null
        val newAlbums = albumsJob.await()
        if (api !== a) return@supervisorScope
        if (hiddenAlbums.isNotEmpty()) {
            val ids = newAlbums.mapTo(HashSet()) { it.id }
            (absentAlbums intersect ids).forEach(hiddenAlbums::remove)
            absentAlbums = hiddenAlbums.filterValues { it.isNotEmpty() }.keys - ids
        }
        cachedVersion = meta.version
        runCatching { writeLibraryCache(sorted, storedAlbums, meta.version) }
        }
    }

    private var recheckJob: Job? = null

    /** Несколько проверок с паузой, пока сервер не отдаст готовый список. Не бесконечно: максимум пара минут. */
    private fun recheckLibrary(a: Api) {
        if (recheckJob?.isActive == true) return
        recheckJob = scope.launch {
            repeat(RECHECK_TRIES) {
                delay(RECHECK_MS)
                val ok = runCatching {
                    val meta = a.libraryVersion()
                    if (meta.version != cachedVersion) syncLibrary(a)
                    !meta.building
                }.getOrDefault(false)
                if (ok) return@launch
            }
        }
    }

    /** «Любимое» и плейлисты тоже на устройстве: без сети они видны как обычно. */
    private suspend fun writeLists() {
        LibraryCache.write(CACHE_FAVORITES, json.encodeToString(ListSerializer(Song.serializer()), storedFavorites))
        writePlaylists()
    }

    internal suspend fun writePlaylists() {
        LibraryCache.write(CACHE_PLAYLISTS, json.encodeToString(ListSerializer(Playlist.serializer()), collections.playlists.confirmed))
    }

    private suspend fun readCachedLibrary() {
        runCatching {
            LibraryCache.read(CACHE_FAVORITES)?.let { t -> storedFavorites = json.decodeFromString(ListSerializer(Song.serializer()), t) }
            LibraryCache.read(CACHE_PLAYLISTS)?.let { t -> collections.playlists.receive(0, json.decodeFromString(ListSerializer(Playlist.serializer()), t)) }
        }
        runCatching {
            val meta = json.decodeFromString<SongCacheMeta>(LibraryCache.read(CACHE_META) ?: return)
            val serializer = ListSerializer(Song.serializer())
            val albumText = LibraryCache.read(CACHE_ALBUMS) ?: return
            storedAlbums = withContext(Dispatchers.Default) { json.decodeFromString(ListSerializer(Album.serializer()), albumText) }
            val all = ArrayList<Song>(meta.chunks * SONG_PAGE)
            for (i in 0 until meta.chunks) {
                val text = LibraryCache.read("chunk$i") ?: return
                val page = withContext(Dispatchers.Default) { json.decodeFromString(serializer, text) }
                all += page
                if (i == 0) storedSongs = page
                yield()  // разбор не должен подвешивать экран
            }
            storedSongs = all
            cachedVersion = meta.stamp
        }
    }

    private suspend fun writeLibraryCache(list: List<Song>, albumList: List<Album>, version: String) {
        val serializer = ListSerializer(Song.serializer())
        // отметка пишется последней: оборванная запись не примется за целую
        LibraryCache.delete(CACHE_META)
        LibraryCache.write(CACHE_ALBUMS, withContext(Dispatchers.Default) { json.encodeToString(ListSerializer(Album.serializer()), albumList) })
        val parts = list.chunked(SONG_PAGE)
        parts.forEachIndexed { i, part ->
            val text = withContext(Dispatchers.Default) { json.encodeToString(serializer, part) }
            LibraryCache.write("chunk$i", text)
            yield()
        }
        LibraryCache.write(CACHE_META, json.encodeToString(SongCacheMeta.serializer(), SongCacheMeta(version, parts.size)))
    }

    private suspend fun loadSettings(a: Api) {
        runCatching {
            val s = a.settings()
            s["theme"]?.jsonObject?.let { t ->
                t["seed"]?.jsonPrimitive?.content?.toLongOrNull()?.let { ThemeState.customSeed = Color(it.toULong()) }
                t["wallpaper_seed"]?.jsonPrimitive?.content?.removePrefix("#")?.toLongOrNull(16)?.let {
                    ThemeState.wallpaperSeed = Color(0xFF000000 or it)
                }
            }
        }
    }

    fun saveThemeToServer() = launch { a ->
        val cur = a.settings()["theme"]?.jsonObject.orEmpty().toMutableMap()
        cur["seed"] = JsonPrimitive(ThemeState.customSeed.value.toLong().toString())
        a.putSetting("theme", kotlinx.serialization.json.JsonObject(cur))
    }

    private val wantedStars = mutableStateMapOf<String, Song>()
    private var starRevision = 0L
    private val favoriteIds by derivedStateOf { storedFavorites.mapTo(HashSet()) { it.id } }

    fun isStarred(song: Song) = wantedStars[song.id]?.isStarred ?: (song.id in favoriteIds)

    @OptIn(kotlin.time.ExperimentalTime::class)
    fun toggleStar(song: Song) = launch { a ->
        val working = song.id in wantedStars
        val desired = song.copy(starred = if (isStarred(song)) null else
            kotlin.time.Instant.fromEpochMilliseconds(ru.libra.music.Platform.nowMs()).toString())
        wantedStars[song.id] = desired
        starRevision++
        PlayerController.updateSong(desired)
        if (working) return@launch
        var confirmed = storedFavorites.firstOrNull { it.id == song.id } ?: song.copy(starred = null)
        while (true) {
            val target = wantedStars[song.id] ?: return@launch
            try {
                if (target.isStarred) a.star(listOf(song.id)) else a.unstar(listOf(song.id))
                if (api !== a) return@launch
                confirmed = target
                storedFavorites = orderFavorites(storedFavorites.filter { it.id != song.id } + listOfNotNull(target.takeIf { it.isStarred }))
                storedSongs = storedSongs.map { if (it.id == target.id) it.copy(starred = target.starred) else it }
            } catch (e: Exception) {
                if (api !== a) return@launch
                say(e.message ?: t("could_not_update_favorite"))
            }
            if (wantedStars[song.id] == target || wantedStars[song.id]?.isStarred == confirmed.isStarred) break
        }
        wantedStars.remove(song.id)
        starRevision++
        PlayerController.updateSong(confirmed)
        runCatching { writeLists() }
        OfflineFavorites.sync()
    }

    /** Добавляет в «Любимое» только те треки из списка, которых там ещё нет (без дублей). */
    @OptIn(kotlin.time.ExperimentalTime::class)
    fun starMissing(songs: List<Song>) = launch { a ->
        val missing = songs.filter { !isStarred(it) }.distinctBy { it.id }
        if (missing.isEmpty()) {
            say(t("all_tracks_are_already_in_favorites"))
            return@launch
        }
        val stamp = kotlin.time.Instant.fromEpochMilliseconds(ru.libra.music.Platform.nowMs()).toString()
        val desired = missing.map { it.copy(starred = stamp) }
        val desiredIds = desired.mapTo(HashSet()) { it.id }
        desired.forEach { wantedStars[it.id] = it }
        starRevision++
        try {
            a.star(missing.map { it.id })
            if (api !== a) return@launch
            storedFavorites = orderFavorites(storedFavorites.filter { it.id !in desiredIds } + desired)
            storedSongs = storedSongs.map { if (it.id in desiredIds) it.copy(starred = stamp) else it }
            say(t("added_to_favorites_x", missing.size))
        } catch (e: Exception) {
            if (api !== a) return@launch
            say(e.message ?: t("could_not_add_to_favorites"))
        } finally {
            desiredIds.forEach { wantedStars.remove(it) }
            starRevision++
            runCatching { writeLists() }
            OfflineFavorites.sync()
        }
    }

    fun albumKey(albumArtist: String, album: String): String {
        fun norm(s: String) = s.trim().lowercase().replace(Regex("\\s+"), " ")
        return "${norm(albumArtist)}|${norm(album)}"
    }

    /** Владелец анимированной обложки для трека: сначала свой ("track"), затем альбом ("album") с учётом имени альбома. */
    fun animatedTargetFor(song: Song): Pair<String, String>? {
        if (!extendedDecorActive) return null
        if (song.id in animatedTracks) return "track" to song.id
        val songKey = albumKey(song.albumArtistName, song.album)
        if (songKey in animatedAlbums) return "album" to songKey
        if (song.albumId.isNotEmpty()) {
            val al = albumPages[song.albumId] ?: albums.firstOrNull { it.id == song.albumId }
            if (al != null) {
                val alKey = albumKey(al.artist, al.name)
                if (alKey in animatedAlbums) return "album" to alKey
            }
        }
        return null
    }

    /**
     * Цвет темы из обложки текущего трека. Один цвет на обложку считается один раз за сессию
     * и пишется в Prefs (только для уже сыгранных обложек), чтобы после перезапуска приложения
     * фон и акценты не пересчитывались и не качались заново. Потолок — последние 2000 обложек:
     * файл на пару сотен килобайт, старые вытесняются.
     */
    private val coverSeeds: LinkedHashMap<String, Color> = run {
        val m = LinkedHashMap<String, Color>()
        Prefs.get("cover_seeds_v2")?.lineSequence()?.forEach { line ->
            val tab = line.indexOf('\t')
            if (tab > 0) line.substring(tab + 1).toIntOrNull()?.let { m[line.substring(0, tab)] = Color(it) }
        }
        m
    }
    private var seedJob: Job? = null
    private val seedPreloads = HashSet<String>()
    private val seedJobs = HashMap<String, Job>()
    private val coverPreloadDisposables = HashMap<String, Disposable>()

    private fun cacheSeed(coverArt: String, seed: Color) {
        coverSeeds.remove(coverArt)
        coverSeeds[coverArt] = seed
        while (coverSeeds.size > 2000) coverSeeds.remove(coverSeeds.keys.first())
        Prefs.set("cover_seeds_v2", coverSeeds.entries.joinToString("\n") { "${it.key}\t${it.value.toArgb()}" })
    }

    private var coverContext: PlatformContext? = null

    private suspend fun computeSeed(coverArt: String): Color? {
        val a = api ?: return null
        // сначала уже загруженная обложка из кэша Coil: соседи предзагружены при старте трека,
        // поэтому цвет готов в момент переключения, а не через ~0,6 с отдельной загрузки маленькой копии
        val ctx = coverContext
        if (ctx != null) {
            // для цвета достаточно маленькой ступени: в разы меньше трафика, чем полная обложка
            val req = ImageRequest.Builder(ctx).data(a.coverUrl(coverArt, 320)).size(CoilSize.ORIGINAL).build()
            val fromCache = runCatching { SingletonImageLoader.get(ctx).execute(req) }.getOrNull()?.image
                ?.let { withContext(Dispatchers.Default) { seedFromCoilImage(it) } }
            if (fromCache != null) return fromCache
        }
        val bytes = runCatching { a.http.get(a.coverUrl(coverArt, 128)).readRawBytes() }.getOrNull() ?: return null
        return withContext(Dispatchers.Default) { decodeImage(bytes)?.let { seedFromImage(it) } }
    }

    /**
     * Цвет обложки считается вне главного потока: на телефоне это занимало до 0,6 с и подвешивало экран
     * при каждом переключении трека. При быстром листании считается только последняя обложка.
     */
    fun updateCoverSeed(coverArt: String) {
        if (coverArt.isEmpty()) return
        seedJob?.cancel()
        coverSeeds[coverArt]?.let { ThemeState.coverSeed = it; return }
        seedJob = scope.launch {
            val seed = computeSeed(coverArt)
            if (seed == null) { ThemeState.coverSeed = null; return@launch }  // у трека нет обложки
            cacheSeed(coverArt, seed)
            ThemeState.coverSeed = seed
        }
    }

    /** Цвет обложки как значение: из кэша сразу, иначе посчитать и записать в кэш (текущий цвет темы не трогает). */
    suspend fun seedFor(coverArt: String): Color? {
        if (coverArt.isEmpty()) return null
        coverSeeds[coverArt]?.let { return it }
        // сосед уже считается предзагрузкой — дождаться её, а не качать второй раз параллельно
        var waited = 0
        while (coverArt in seedPreloads && waited < 40) {
            delay(50)
            waited++
            coverSeeds[coverArt]?.let { return it }
        }
        val seed = computeSeed(coverArt) ?: return null
        cacheSeed(coverArt, seed)
        return seed
    }

    /** Посчитать цвет соседней обложки заранее, не меняя текущий: фон при свайпе перекрасится сразу. */
    fun preloadCoverSeed(coverArt: String) {
        if (coverArt.isEmpty() || coverArt in coverSeeds || !seedPreloads.add(coverArt)) return
        seedJobs[coverArt] = scope.launch {
            try {
                computeSeed(coverArt)?.let { cacheSeed(coverArt, it) }
            } finally {
                seedPreloads.remove(coverArt)
            }
        }
    }

    /** Отменить подсчёт цветов вне актуального окна: на медленной сети они крадут загрузку у играющего трека. */
    fun pruneCoverSeedJobs(keep: Set<String>) {
        val it = seedJobs.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key !in keep) { e.value.cancel(); it.remove() }
        }
    }

    /** Предзагрузить картинку в общий реестр: повторный вызов для той же ссылки ничего не ставит в очередь. */
    fun preloadCoverImage(ctx: PlatformContext, coverArt: String, size: Int) {
        val a = api ?: return
        if (coverArt.isEmpty()) return
        val link = a.coverUrl(coverArt, size)
        val prev = coverPreloadDisposables[link]
        if (prev != null && !prev.isDisposed) return
        coverPreloadDisposables[link] = SingletonImageLoader.get(ctx).enqueue(ImageRequest.Builder(ctx).data(link).size(CoilSize.ORIGINAL).build())
    }

    /** Отменить предзагрузки картинок вне актуального окна (играющий трек получит загрузчик первым). */
    fun pruneCoverPreloads(keep: Set<String>) {
        val it = coverPreloadDisposables.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key !in keep) { e.value.dispose(); it.remove() }
        }
    }
}

/** Алфавитный порядок: сначала латиница (и цифры), потом кириллица, потом остальные письменности. */
fun <T> titleOrder(title: (T) -> String): Comparator<T> = compareBy<T>({ scriptRank(title(it)) }, { title(it).lowercase() })

private fun scriptRank(s: String): Int {
    val c = s.trimStart().firstOrNull { it.isLetterOrDigit() } ?: return 3
    return when {
        c.isDigit() || c in 'a'..'z' || c in 'A'..'Z' || c in '\u00C0'..'\u024F' -> 0
        c in '\u0400'..'\u04FF' -> 1
        else -> 2
    }
}

private val coverSeeds = mutableStateMapOf<String, Color>()

/** Вычисляет и запоминает основной цвет обложки и пятна размытого фона до показа экрана (одним запросом). */
suspend fun preloadCoverSeed(api: ru.libra.music.data.Api, coverArt: String) {
    val needSeed = coverArt !in coverSeeds
    val needCurtain = !hasCoverCurtain(coverArt)
    if (coverArt.isEmpty() || (!needSeed && !needCurtain)) return
    runCatching {
        val bytes = api.http.get(api.coverUrl(coverArt, 96)).readRawBytes()
        val computed = withContext(Dispatchers.Default) {
            decodeImage(bytes)?.let { img ->
                val seed = if (needSeed) seedFromImage(img) else null
                val spots = if (needCurtain) curtainSpots(img) else emptyList()
                seed to spots
            }
        } ?: return
        computed.first?.let { coverSeeds[coverArt] = it }
        if (computed.second.isNotEmpty()) storeCoverCurtain(coverArt, computed.second)
    }
}

private fun loadCoverSeed(coverArt: String) {
    if (coverArt.isEmpty() || coverArt in coverSeeds) return
    AppState.launch { a -> preloadCoverSeed(a, coverArt) }
}

/** Те же акцентные цвета темы, что и везде, только от этой обложки: кнопки на странице перекрашиваются, фон остаётся. */
@androidx.compose.runtime.Composable
fun coverAccentScheme(coverArt: String): androidx.compose.material3.ColorScheme {
    val base = androidx.compose.material3.MaterialTheme.colorScheme
    androidx.compose.runtime.LaunchedEffect(coverArt) { loadCoverSeed(coverArt) }
    // пока цвет новой обложки считается — цвета прошлой, а не темы (иначе при смене трека мелькала тема)
    val last = androidx.compose.runtime.remember { arrayOfNulls<Color>(1) }
    val seed = (coverSeeds[coverArt]?.also { last[0] = it } ?: last[0]) ?: return base
    val dark = base.surface.luminance() < 0.5f
    val s = rememberSeedScheme(seed, dark, style = if (seed.isNeutral()) com.materialkolor.PaletteStyle.Monochrome else com.materialkolor.PaletteStyle.Vibrant)
    return base.copy(primary = s.primary, onPrimary = s.onPrimary, primaryContainer = s.primaryContainer, onPrimaryContainer = s.onPrimaryContainer,
        secondary = s.secondary, onSecondary = s.onSecondary, secondaryContainer = s.secondaryContainer, onSecondaryContainer = s.onSecondaryContainer,
        tertiary = s.tertiary, onTertiary = s.onTertiary)
}

private val accentCache = mutableStateMapOf<String, androidx.compose.ui.graphics.Color>()

/** Яркий цвет обложки (для кнопок на ней). Пока не посчитан — основной цвет темы. */
@androidx.compose.runtime.Composable
fun coverAccent(coverArt: String): androidx.compose.ui.graphics.Color {
    val fallback = androidx.compose.material3.MaterialTheme.colorScheme.primary
    androidx.compose.runtime.LaunchedEffect(coverArt) {
        if (coverArt.isEmpty() || coverArt in accentCache) return@LaunchedEffect
        AppState.launch { a ->
            val bytes = a.http.get(a.coverUrl(coverArt, 96)).readRawBytes()
            decodeImage(bytes)?.let { img ->
                val seed = seedFromImage(img)
                // делаем цвет насыщенным и средней яркости — кнопка видна и на светлой, и на тёмной обложке
                val hct = com.materialkolor.hct.Hct.fromInt(seed.toArgb())
                accentCache[coverArt] = if (seed.isNeutral()) androidx.compose.ui.graphics.Color(0xFFE6E6E6)  // нейтральная обложка — светлая кнопка
                else androidx.compose.ui.graphics.Color(com.materialkolor.hct.Hct.from(hct.hue, maxOf(hct.chroma, 48.0), 62.0).toInt())
            }
        }
    }
    return accentCache[coverArt] ?: fallback
}

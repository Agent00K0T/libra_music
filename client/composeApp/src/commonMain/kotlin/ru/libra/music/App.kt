package ru.libra.music

import ru.libra.music.t

import ru.libra.music.ui.AlbumListScreen
import ru.libra.music.ui.RecentTracksScreen
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.AnimatedContent
import ru.libra.music.ui.HomeScreen
import androidx.compose.foundation.background
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.abs
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.navigationBarsPadding
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.ktor3.KtorNetworkFetcherFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.libra.music.data.Api
import ru.libra.music.player.PlayerController
import ru.libra.music.ui.AlbumScreen
import ru.libra.music.ui.AppState
import ru.libra.music.ui.ArtistScreen
import ru.libra.music.ui.FavoritesScreen
import ru.libra.music.ui.HistoryScreen
import ru.libra.music.ui.LibraTheme
import ru.libra.music.ui.LibraryScreen
import ru.libra.music.ui.MiniPlayer
import ru.libra.music.ui.MoreMenu
import ru.libra.music.ui.MoreScreen
import ru.libra.music.ui.PluginsScreen
import ru.libra.music.ui.NowPlayingScreen
import ru.libra.music.ui.PlatformBackHandler
import ru.libra.music.ui.PlatformFonts
import ru.libra.music.ui.PlaylistScreen
import ru.libra.music.ui.Screen
import ru.libra.music.ui.DownloadsScreen
import ru.libra.music.ui.LibraryStatsScreen
import ru.libra.music.ui.TrashScreen
import ru.libra.music.ui.SettingsScreen
import ru.libra.music.ui.StatsScreen
import ru.libra.music.ui.TagEditors

@Composable
fun App(defaultServer: String = "") {
    setSingletonImageLoaderFactory { ctx ->
        ImageLoader.Builder(ctx).components { add(KtorNetworkFetcherFactory()) }
            .apply { coverDiskCache(ctx)?.let { cache -> diskCache { cache } } }.build()
    }
    LaunchedEffect(Unit) {
        PlayerController.api = AppState.api
        watchNetwork { AppState.onNetworkChanged(it) }
        watchPageVisibility { AppState.onPageVisibility(it) }
        PlayerController.tracker.onFlushed = { onEventsFlushed(); AppState.refreshFrequent() }
        if (AppState.api != null) {
            AppState.chooseServer()
            AppState.refreshAll()
        }
    }
    val imageContext = coil3.compose.LocalPlatformContext.current
    LaunchedEffect(Unit) { AppState.watchPlayerCovers(imageContext) }
    PlatformFonts()
    LibraTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (AppState.session == null) LoginScreen(defaultServer) else MainScaffold()
        }
    }
}

/** После отправки прослушиваний — обновить виджет (Android). */
expect fun onEventsFlushed()

/** Пункт меню; [libraryTab] — раздел библиотеки: у них общий экран. */
private data class Tab(val screen: Screen, val title: String, val icon: ImageVector, val libraryTab: Int? = null)

private fun tabs() = listOf(
    Tab(Screen.Home, t("home"), Icons.Rounded.Home),
    Tab(Screen.Library, t("albums"), Icons.Rounded.Album, 1),
    Tab(Screen.Library, t("tracks"), Icons.Rounded.MusicNote, 0),
    Tab(Screen.Library, t("playlists"), Icons.AutoMirrored.Rounded.QueueMusic, 2),
    Tab(Screen.Favorites, t("favorites"), Icons.Rounded.Favorite),
    Tab(Screen.Stats, t("statistics"), Icons.Rounded.BarChart),
    Tab(Screen.More, t("more"), Icons.Rounded.MoreHoriz),
)

private fun Tab.isSelected(root: Screen) = root == screen && (libraryTab == null || libraryTab == AppState.libraryTab)

private fun Tab.openTab() = AppState.openRoot(screen, libraryTab)

/** На телефоне всё мельче на эту долю: кнопки, текст и строки уменьшаются одинаково. */
private const val PHONE_UI_SCALE = 0.88f

@Composable
private fun MainScaffold() {
    val st by PlayerController.state.collectAsState()
    // на главной первый «Назад» только предупреждает: случайно выйти из приложения нельзя
    var exitArmed by remember { mutableStateOf(false) }
    PlatformBackHandler(AppState.canGoBack() || !exitArmed) {
        if (AppState.canGoBack()) AppState.back()
        else { exitArmed = true; AppState.say(t("press_back_again_to_exit")) }
    }
    LaunchedEffect(exitArmed) {
        if (exitArmed) { delay(2500); exitArmed = false }
    }
    LaunchedEffect(st.error) { st.error?.let { AppState.say(it) } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 760.dp
        LaunchedEffect(wide) { AppState.narrow = !wide }
        val baseDensity = LocalDensity.current
        val uiScale = if (wide && ru.libra.music.Platform.name != "android") 1f else PHONE_UI_SCALE
        CompositionLocalProvider(
            ru.libra.music.ui.LocalUiScale provides uiScale,
            // телефон мельче всегда, и в ландшафте тоже (там широкий вид, но экран тот же телефонный)
            LocalDensity provides if (uiScale == 1f) baseDensity else Density(baseDensity.density * uiScale, baseDensity.fontScale),
        ) {
        val root = AppState.stack.first()
        val drawer = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { AppState.openDrawer = { scope.launch { drawer.open() } } }
        // на телефоне «Ещё» — не экран, а выдвижное меню (в том числе по ссылке #more и после сужения окна)
        LaunchedEffect(wide, root) {
            if (!wide && root == Screen.More) { AppState.open(Screen.Home); drawer.open() }
            if (wide) drawer.snapTo(DrawerValue.Closed)
        }
        PlatformBackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
        // Большой плеер: ведёт Animatable хода 0..1. Само движение — функциями этого хода внутри
        // NowPlayingScreen; свайп вверх по мини-плееру и свайп вниз по большому плееру двигают
        // один и тот же ход синхронным значением.
        val rootHeightPx = constraints.maxHeight.toFloat()
        val playerP = remember { Animatable(0f) }
        var playerComposed by remember { mutableStateOf(false) }
        var playerDragP by remember { mutableStateOf<Float?>(null) }
        val playerProgress: () -> Float = { playerDragP ?: playerP.value }
        LaunchedEffect(AppState.nowPlayingOpen) {
            // движение после отпускания пальца продолжает его скорость, а не стартует с нуля
            val releaseVelocity = AppState.playerReleaseVelocity
            AppState.playerReleaseVelocity = 0f
            if (AppState.nowPlayingOpen) {
                val wasComposed = playerComposed
                playerComposed = true
                // даём 2 кадра на раскладку, замер границ и первую отрисовку окна, пока оно ещё
                // на месте мини-плеера: после одного withFrameNanos тяжёлый первый кадр
                // съедает старт пружины, и анимация разворота пролагивает
                if (!wasComposed) {
                    androidx.compose.runtime.withFrameNanos { }
                    androidx.compose.runtime.withFrameNanos { }
                }
                playerP.animateTo(1f, spring(dampingRatio = 1f, stiffness = 320f), initialVelocity = releaseVelocity)
            } else if (playerComposed) {
                playerP.animateTo(0f, spring(dampingRatio = 1f, stiffness = 320f), initialVelocity = releaseVelocity)
                playerComposed = false
            }
        }
        LaunchedEffect(playerP) { snapshotFlow { playerP.value }.collect { AppState.playerMorphProgress = it } }
        ModalNavigationDrawer(
            drawerContent = {
                ModalDrawerSheet(Modifier.fillMaxWidth(0.84f).widthIn(max = 340.dp)) {
                    Spacer(Modifier.height(12.dp))
                    MoreMenu { target -> scope.launch { drawer.close() }; AppState.open(target) }
                }
            },
            drawerState = drawer,
            // свайп только на корневых экранах: на остальных край экрана занят другими жестами
            gesturesEnabled = !wide && !AppState.nowPlayingOpen && (drawer.isOpen || AppState.stack.size == 1),
        ) {
            // вырез камеры: в ландшафте он сбоку, меню и содержимое под него не заходят
            Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
                // смена ширины окна: боковое меню выезжает слева / уезжает влево, содержимое плавно сдвигается
                AnimatedVisibility(
                    wide,
                    enter = slideInHorizontally(tween(NAV_SWAP_MS)) { -it } + expandHorizontally(tween(NAV_SWAP_MS), Alignment.Start),
                    exit = slideOutHorizontally(tween(NAV_SWAP_MS)) { -it } + shrinkHorizontally(tween(NAV_SWAP_MS), Alignment.Start),
                ) {
                    NavigationRail(Modifier.fillMaxHeight().statusBarsPadding(), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        // низкий экран (телефон в ландшафте): подпись только у выбранного пункта, и меню прокручивается
                        val low = this@BoxWithConstraints.maxHeight < LOW_RAIL_HEIGHT
                        Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                            Spacer(Modifier.height(if (low) 4.dp else 16.dp))
                            tabs().forEach { t ->
                                NavigationRailItem(t.isSelected(root), { t.openTab() }, { Icon(t.icon, null) }, label = { Text(t.title) },
                                    alwaysShowLabel = !low)
                            }
                        }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    val edgeToEdgeScreen = AppState.screen is Screen.ArtistPage || AppState.screen is Screen.AlbumPage
                    Box(Modifier.weight(1f).fillMaxWidth().then(if (!edgeToEdgeScreen) Modifier.statusBarsPadding() else Modifier)) {
                        ScreenSwitcher()
                        Box(Modifier.align(Alignment.BottomCenter).widthIn(max = 900.dp)) {
                            MiniPlayer(
                                playerComposed = playerComposed,
                                openHeightPx = rootHeightPx,
                                onStartOpenDrag = { playerComposed = true; playerDragP = 0f },
                                onOpenDragProgress = { playerDragP = it },
                                onFinishOpenDrag = { p, pVel, open ->
                                    scope.launch {
                                        playerP.snapTo(p)
                                        playerDragP = null
                                        if (open) {
                                            AppState.playerReleaseVelocity = pVel
                                            AppState.openPlayer()
                                        } else {
                                            playerP.animateTo(0f, spring(dampingRatio = 1f, stiffness = 320f), initialVelocity = pVel)
                                            if (!AppState.nowPlayingOpen) playerComposed = false
                                        }
                                    }
                                },
                            )
                        }
                        if (!AppState.online && !AppState.offlineBadgeHidden) {
                            val hasMini = PlayerController.currentId.collectAsState().value != null
                            OfflineBadge(
                                Modifier.align(Alignment.BottomEnd)
                                    .padding(end = 16.dp, bottom = if (hasMini) 88.dp else 16.dp),
                            )
                        }
                    }
                    // нижнее меню уезжает вниз за край / выезжает снизу
                    AnimatedVisibility(
                        !wide,
                        enter = slideInVertically(tween(NAV_SWAP_MS)) { it } + expandVertically(tween(NAV_SWAP_MS), Alignment.Top),
                        exit = slideOutVertically(tween(NAV_SWAP_MS)) { it } + shrinkVertically(tween(NAV_SWAP_MS), Alignment.Top),
                    ) {
                        NavigationBar {
                            // пять пунктов; «Статистика» на телефоне — на главной и в выдвижном меню
                            tabs().filter { it.screen != Screen.More && it.screen != Screen.Stats }.forEach { t ->
                                NavigationBarItem(t.isSelected(root), { t.openTab() }, { Icon(t.icon, null) }, alwaysShowLabel = false,
                                    label = { Text(t.title, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) })
                            }
                        }
                    }
                }
            }
        }
        if (playerComposed) {
            NowPlayingScreen(
                playerProgress = playerProgress,
                setPlayerDragProgress = { playerDragP = it },
                snapPlayerProgress = { playerP.snapTo(it) },
                animatePlayerProgress = { target, velocity -> playerP.animateTo(target, spring(dampingRatio = 1f, stiffness = 320f), initialVelocity = velocity) },
            )
        }
        TagEditors()
        AppState.toast?.let { msg ->
            LaunchedEffect(msg) { delay(3500); AppState.toast = null }
            DismissibleToast(
                msg = msg,
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp).navigationBarsPadding().padding(bottom = 140.dp),
                onDismiss = { AppState.toast = null },
            )
        }
        if (AppState.dragFilesHover) {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f)).padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 8.dp) {
                    Column(Modifier.padding(horizontal = 40.dp, vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.UploadFile, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(12.dp))
                        Text(t("drop_files_to_upload"), style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
        }
    }
}

private val LOW_RAIL_HEIGHT = 600.dp  // ниже — боковое меню компактное
private const val NAV_SWAP_MS = 300  // смена нижнего меню на боковое и обратно

private val ROOT_KEYS = setOf(Screen.Home, Screen.Favorites, Screen.Stats, Screen.More).map { it.toString() }.toSet()

/** Всплывающее сообщение/ошибка: можно смахнуть вбок или вниз. */
@Composable
private fun DismissibleToast(msg: String, modifier: Modifier = Modifier, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val offsetX = remember(msg) { Animatable(0f) }
    val offsetY = remember(msg) { Animatable(0f) }
    val fadeAlpha = (1f - (abs(offsetX.value) / 260f).coerceAtLeast(offsetY.value / 140f)).coerceIn(0f, 1f)
    Snackbar(
        modifier
            .graphicsLayer {
                translationX = offsetX.value
                translationY = offsetY.value
                alpha = fadeAlpha
            }
            .pointerInput(msg) {
                detectDragGestures(
                    onDrag = { change, dragAmount ->
                        change.consume()
                        scope.launch {
                            offsetX.snapTo(offsetX.value + dragAmount.x)
                            offsetY.snapTo((offsetY.value + dragAmount.y).coerceAtLeast(0f))
                        }
                    },
                    onDragEnd = {
                        scope.launch {
                            val dx = offsetX.value
                            val dy = offsetY.value
                            if (abs(dx) >= 100f || dy >= 50f) {
                                if (abs(dx) >= dy) {
                                    offsetX.animateTo(if (dx >= 0f) 600f else -600f, tween(160))
                                } else {
                                    offsetY.animateTo(220f, tween(160))
                                }
                                onDismiss()
                            } else {
                                launch { offsetX.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f)) }
                                launch { offsetY.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f)) }
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch {
                            launch { offsetX.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f)) }
                            launch { offsetY.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f)) }
                        }
                    },
                )
            },
    ) { Text(msg) }
}

/** Сети нет: тускло-красный кружок с «!» справа снизу вместо полоски ошибок. */
@Composable
private fun OfflineBadge(modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val badgeColor = Color(0xFFB35A5A).copy(alpha = 0.88f)
    Surface(
        onClick = { open = true },
        modifier = modifier.size(44.dp),
        shape = CircleShape,
        color = badgeColor,
        contentColor = Color.White,
        shadowElevation = 4.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (AppState.offlineChecking) {
                CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.5.dp)
            } else {
                Icon(Icons.Rounded.PriorityHigh, t("no_connection"), Modifier.size(24.dp))
            }
        }
    }
    if (open) {
        val sec = AppState.offlineRetrySeconds
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(t("no_connection")) },
            text = {
                Text(
                    if (AppState.offlineChecking) t("checking_server_connection_only_downloaded_music")
                    else if (sec > 0) t("next_connection_attempt_in_x_s_only_downloaded_m", sec)
                    else t("checking_server_connection_only_downloaded_music"),
                )
            },
            confirmButton = {
                Button(onClick = { open = false; AppState.retryOnlineNow() }) {
                    Text(t("refresh_now"))
                }
            },
            dismissButton = {
                TextButton(onClick = { open = false; AppState.offlineBadgeHidden = true }) {
                    Text(t("hide"))
                }
            },
        )
    }
}

/** Куда идёт переход: глубже или назад — экран едет в нужную сторону, а разделы меняются растворением. */
private data class NavTarget(val screen: Screen, val tab: Int, val depth: Int)

@Composable
private fun ScreenSwitcher() {
    // «Назад» возвращает экран в том же виде: состояние живёт, пока экран в стеке
    val holder = rememberSaveableStateHolder()
    val inStack = AppState.stack.map { if (it == Screen.Library) "Library/${AppState.libraryTab}" else it.toString() }.toSet()
    val opened = remember { HashSet<String>() }
    LaunchedEffect(inStack) {
        opened.filter { it !in inStack && !it.startsWith("Library/") && it !in ROOT_KEYS }.forEach { holder.removeState(it); opened.remove(it) }
        opened += inStack
    }
    val target = NavTarget(AppState.screen, if (AppState.screen == Screen.Library) AppState.libraryTab else 0, AppState.stack.size)
    AnimatedContent(target, Modifier.fillMaxSize(), contentKey = { it.screen to it.tab }, transitionSpec = {
        val spec = tween<IntOffset>(260, easing = FastOutSlowInEasing)
        when {
            targetState.depth > initialState.depth ->
                (slideInHorizontally(spec) { it / 4 } + fadeIn(tween(220))) togetherWith (slideOutHorizontally(spec) { -it / 8 } + fadeOut(tween(120)))
            targetState.depth < initialState.depth ->
                (slideInHorizontally(spec) { -it / 8 } + fadeIn(tween(220))) togetherWith (slideOutHorizontally(spec) { it / 4 } + fadeOut(tween(120)))
            else -> (fadeIn(tween(200, delayMillis = 60)) + scaleIn(tween(240), initialScale = 0.98f)) togetherWith fadeOut(tween(90))
        }
    }) { t ->
        holder.SaveableStateProvider(t.key()) {
        when (val s = t.screen) {
            Screen.Home -> HomeScreen()
            Screen.Library -> LibraryScreen(t.tab)
            Screen.Favorites -> FavoritesScreen()
            Screen.Stats -> StatsScreen()
            Screen.More -> MoreScreen()
            Screen.History -> HistoryScreen()
            Screen.Settings -> SettingsScreen()
            Screen.Plugins -> PluginsScreen()
            Screen.Trash -> TrashScreen()
            Screen.Downloads -> DownloadsScreen()
            Screen.LibraryStats -> LibraryStatsScreen()
            Screen.RecentTracks -> RecentTracksScreen()
            is Screen.AlbumList -> AlbumListScreen(s.type, s.title)
            is Screen.AlbumPage -> AlbumScreen(s.id)
            is Screen.ArtistPage -> ArtistScreen(s.id)
            is Screen.PlaylistPage -> PlaylistScreen(s.id)
        }
        }
    }
}

/** Ключ сохранённого состояния экрана (прокрутка и прочее). Строка: на Android состояние должно сохраняться в Bundle. */
private fun NavTarget.key(): String = if (screen == Screen.Library) "Library/$tab" else screen.toString()

@Composable
private fun LoginScreen(defaultServer: String) {
    var server by remember { mutableStateOf(defaultServer.ifEmpty { Prefs.get("last_server").orEmpty() }) }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(96.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.LibraryMusic, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            Text("Libra Music", style = MaterialTheme.typography.headlineMedium)
            Text(t("your_music_from_your_server"), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            if (defaultServer.isEmpty()) OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), label = { Text(t("server")) }, singleLine = true)
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text(t("username")) }, singleLine = true)
            OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text(t("password")) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    busy = true; error = null
                    scope.launch {
                        runCatching { Api.login(server, user.trim(), pass) }
                            .onSuccess { AppState.onLogin(it) }
                            .onFailure { error = it.message ?: t("could_not_sign_in") }
                        busy = false
                    }
                },
                enabled = !busy && server.isNotBlank() && user.isNotBlank() && pass.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(50),
            ) { Text(if (busy) t("signing_in") else t("sign_in")) }
        }
    }
}

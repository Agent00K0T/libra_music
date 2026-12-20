package ru.libra.music.ui

import ru.libra.music.t
import ru.libra.music.data.Song
import kotlinx.coroutines.launch
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import com.materialkolor.PaletteStyle
import coil3.request.ImageRequest
import coil3.compose.LocalPlatformContext
import coil3.SingletonImageLoader
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material3.Switch
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.runtime.withFrameNanos
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.runtime.State
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.BoxScope
import kotlin.math.roundToInt
import ru.libra.music.Platform
import ru.libra.music.player.PlayerController
import ru.libra.music.player.RepeatMode
import kotlinx.coroutines.delay

private const val WIDE_KEEP = 0.94f  // запас выхода из широкого вида плеера
private val LOW_PLAYER_HEIGHT = 520.dp  // ниже — широкий плеер ужимается по высоте
private const val NARROW_POSITION_MS = 250L  // шаг позиции трека на телефоне

private const val SWIPE_DISMISS_DP = 56

/** Единая система решения пант-жестов, как у перелистывания треков обложки:
 *  быстрый бросок в целевую сторону (>400 dp/s) решает сразу независимо от пройденного,
 *  медленное отпускание — по доле пройденного хода (>30%). Скорость — dp/s в целевую
 *  сторону (положительная), доля — пройденное/ход этого жеста, 0..1. */
private fun flingOrFraction(velocityDpPerSec: Float, fraction: Float): Boolean =
    velocityDpPerSec > 400f || fraction > 0.3f
private val CONTROLS_MIN_HEIGHT = 350.dp
private val COVER_MIN_SIZE = 160.dp

@Composable
fun MiniPlayer(
    modifier: Modifier = Modifier,
    playerComposed: Boolean = false,
    openHeightPx: Float = 800f,
    onStartOpenDrag: () -> Unit = {},
    onOpenDragProgress: (Float) -> Unit = {},
    onFinishOpenDrag: (Float, Float, Boolean) -> Unit = { _, _, _ -> },
) {
    val st by PlayerController.state.collectAsState()
    // при закрытии очереди плеер уезжает вниз, поэтому последний трек нужен и после её очистки
    var lastSong by remember { mutableStateOf<Song?>(null) }
    st.current?.let { lastSong = it }
    AnimatedVisibility(st.current != null, enter = slideInVertically(spring(0.75f, 500f)) { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        lastSong?.let {
            MiniPlayerCard(it, modifier, playerComposed, openHeightPx, onStartOpenDrag, onOpenDragProgress, onFinishOpenDrag)
        }
    }
}

/**
 * Жесты: в сторону — другой трек, вниз — закрыть очередь, вверх — большой плеер.
 * Направление определяется в начале движения и дальше не меняется.
 */
/** Цвет карточки мини-плеера в тоне большого плеера: насыщенный контейнер с приглушением ярких обложек. */
private fun miniPlayerCardColor(scheme: androidx.compose.material3.ColorScheme): Color {
    val dark = scheme.surface.luminance() < 0.5f
    val c1 = scheme.primaryContainer
    val base = scheme.surface
    val top = if (dark) {
        val t = ((c1.luminance() - 0.08f) / 0.24f).coerceIn(0f, 1f)
        val smooth = t * t * (3f - 2f * t)
        lerp(c1, base, smooth * 0.6f)
    } else c1
    return lerp(base, top, 0.78f)
}

@Composable
private fun MiniPlayerCard(
    song: Song,
    modifier: Modifier,
    playerComposed: Boolean,
    openHeightPx: Float,
    onStartOpenDrag: () -> Unit,
    onOpenDragProgress: (Float) -> Unit,
    onFinishOpenDrag: (Float, Float, Boolean) -> Unit,
) {
    val st by PlayerController.state.collectAsState()
    val scope = rememberCoroutineScope()
    val dragX = remember { Animatable(0f) }
    val dragY = remember { Animatable(0f) }
    val back = spring<Float>(0.7f, 500f)
    val density = LocalDensity.current
    LaunchedEffect(density) { AppState.playerCoverSizes["mini"] = coverRequestSize(with(density) { 48.dp.toPx() }, 150) }
    // новая очередь сразу после закрытия: карточка ещё не успела исчезнуть и остаётся со сдвигом
    val hasQueue = st.current != null
    // карточка в цветах обложки, как и большой плеер
    LaunchedEffect(song.coverArt) { AppState.api?.let { AppState.updateCoverSeed(song.coverArt) } }
    LaunchedEffect(hasQueue) {
        if (hasQueue) { dragX.snapTo(0f); dragY.snapTo(0f) }
    }
    MaterialTheme(colorScheme = coverAccentScheme(song.coverArt)) {
    Surface(
        modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)
            // настоящие границы карточки — цель сворачивания окна большого плеера
            .onGloballyPositioned { AppState.miniCardBounds = it.boundsInRoot() }
            .pointerInput(Unit) {
                var horizontal: Boolean? = null
                var openingDrag = false
                var netY = 0f
                val velocity = VelocityTracker()
                detectDragGestures(
                    onDragStart = { horizontal = null; openingDrag = false; netY = 0f; velocity.resetTracking() },
                    onDragCancel = {
                        if (openingDrag) {
                            val p = (-netY / openHeightPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                            val pVel = (-velocity.calculateVelocity().y / openHeightPx.coerceAtLeast(1f)).coerceIn(-3f, 3f)
                            onFinishOpenDrag(p, pVel, false)
                            openingDrag = false
                        } else {
                            scope.launch { dragX.animateTo(0f, back) }; scope.launch { dragY.animateTo(0f, back) }
                        }
                    },
                    onDragEnd = {
                        val width = size.width.toFloat()
                        val x = dragX.value
                        val y = dragY.value
                        val vel = velocity.calculateVelocity()
                        val velXDp = vel.x / density.density
                        val velYDp = vel.y / density.density
                        if (openingDrag) {
                            val p = (-netY / openHeightPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                            val pVel = (-vel.y / openHeightPx.coerceAtLeast(1f)).coerceIn(-3f, 3f)
                            onFinishOpenDrag(p, pVel, flingOrFraction(-velYDp, p))
                            openingDrag = false
                        } else scope.launch {
                            val now = PlayerController.state.value
                            when {
                                horizontal == true && (x < -width * 0.3f || velXDp < -400f) && now.hasNext -> {
                                    dragX.animateTo(-width, tween(140))
                                    PlayerController.next()
                                    dragX.snapTo(width * 0.4f)
                                    dragX.animateTo(0f, back)
                                }
                                horizontal == true && (x > width * 0.3f || velXDp > 400f) && now.index > 0 -> {
                                    dragX.animateTo(width, tween(140))
                                    PlayerController.jumpTo(now.index - 1)
                                    dragX.snapTo(-width * 0.4f)
                                    dragX.animateTo(0f, back)
                                }
                                horizontal == true -> dragX.animateTo(0f, back)
                                horizontal == false && flingOrFraction(velYDp, y / SWIPE_DISMISS_DP.dp.toPx()) -> {
                                    // снимать сдвиг нельзя: карточка вернулась бы на место и уехала второй раз
                                    dragY.animateTo(size.height * 1.5f, tween(170, easing = FastOutLinearInEasing))
                                    PlayerController.closePlayer()
                                }
                                else -> dragY.animateTo(0f, back)
                            }
                        }
                    },
                ) { change, delta ->
                    change.consume()
                    velocity.addPosition(change.uptimeMillis, change.position)
                    val axis = horizontal ?: (kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y)).also { horizontal = it }
                    if (!axis) {
                        netY += delta.y
                        if (!openingDrag && netY < 0f) {
                            openingDrag = true
                            scope.launch { dragY.snapTo(0f) }
                            onStartOpenDrag()
                        }
                        if (openingDrag) {
                            onOpenDragProgress((-netY / openHeightPx.coerceAtLeast(1f)).coerceIn(0f, 1f))
                            return@detectDragGestures
                        }
                    }
                    scope.launch {
                        if (axis) dragX.snapTo(dragX.value + delta.x) else dragY.snapTo(dragY.value + delta.y)
                    }
                }
            }
            .graphicsLayer {
                translationX = dragX.value
                // вверх плеер тянется с сопротивлением: он только показывает, что откроется
                translationY = if (dragY.value < 0) dragY.value / 3f else dragY.value
                alpha = 1f - (kotlin.math.abs(dragX.value) / size.width.coerceAtLeast(1f)).coerceAtMost(1f) * 0.6f -
                    (dragY.value.coerceAtLeast(0f) / size.height.coerceAtLeast(1f)).coerceAtMost(1f) * 0.5f
            }
            .clip(MaterialTheme.shapes.large)
            .handCursor().clickable { AppState.openPlayer() },
        color = miniPlayerCardColor(MaterialTheme.colorScheme),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.large,
    ) {
        Box {
        val pos = smoothPosition()
        // за открытым большим плеером мини-плеера не видно: лишний цикл кадров не нужен
        if (!AppState.nowPlayingOpen && !playerComposed) AudioVisualizer(
            listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary),
            Modifier.matchParentSize().padding(bottom = 2.dp), alpha = 0.35f, sharedKey = "mini",
        )
        Column {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(song.coverArt, Modifier.size(48.dp).onGloballyPositioned { AppState.miniCoverBounds = it.boundsInRoot() }, size = 150, shape = MaterialTheme.shapes.small, vinylSeed = "mf-${song.id}",
                    animatedKey = AppState.albumKey(song.albumArtistName, song.album))
                Spacer(Modifier.width(12.dp))
                AnimatedContent(song, Modifier.weight(1f), transitionSpec = {
                    if (AppState.snapTransitions) EnterTransition.None togetherWith ExitTransition.None
                    else (slideInVertically(tween(300)) { it } + fadeIn(tween(300))) togetherWith (slideOutVertically(tween(300)) { -it } + fadeOut(tween(200)))
                }, contentKey = { it.id }) { s ->
                    Column {
                        Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(s.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
                TipIconButton(t("previous"), { PlayerController.previous() }) { Icon(Icons.Rounded.SkipPrevious, t("previous")) }
                IconButton(onClick = { PlayerController.toggle() }) {
                    if (st.buffering) CircularProgressIndicator(Modifier.size(30.dp), strokeWidth = 2.5.dp)
                    else PlayPauseIcon(st.playing, Modifier.size(30.dp))
                }
                TipIconButton(t("next"), { PlayerController.next() }) { Icon(Icons.Rounded.SkipNext, t("next")) }
            }
            // позиция читается только при рисовании: мини-плеер не пересобирается при каждом шаге
            LinearProgressIndicator(progress = { if (st.durationMs > 0) (pos.value.toFloat() / st.durationMs).coerceIn(0f, 1f) else 0f }, Modifier.fillMaxWidth().height(2.dp), drawStopIndicator = {})
        }
        }
    }
    }
}

/** Линейная интерполяция чисел (графический lerp в импортах — только для цветов). */
private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/** Доля хода [p] на участке [from]..[to] с плавными концами (гладкий старт и стоп). */
private fun smoothSegment(p: Float, from: Float, to: Float): Float {
    val t = ((p - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Анимация обложки «с одного размера до другого»: по доле [progress] (0 — полная,
 *  1 — мини) содержимое сжимается к [miniScale] и едет к мини-обложке с центром
 *  ([miniCenterXPx], [miniCenterYPx]) в пикселях от левого верхнего угла собственных
 *  границ модификатора. Исходит из того, что содержимое отцентрировано в своих границах
 *  (обложка в своём блоке) — масштаб вокруг центра, сдвиг — от центра к мини-центру.
 *  Прогресс читается только в draw-фазе: перекомпоновки на каждый кадр нет. */
private fun Modifier.coverMorph(
    progress: () -> Float,
    miniScale: Float,
    miniCenterXPx: Float,
    miniCenterYPx: Float,
): Modifier = graphicsLayer {
    val p = progress().coerceIn(0f, 1f)
    compositingStrategy = CompositingStrategy.Offscreen
    transformOrigin = TransformOrigin(0.5f, 0.5f)
    val sc = 1f - p * (1f - miniScale)
    scaleX = sc; scaleY = sc
    translationX = p * (miniCenterXPx - size.width / 2f)
    translationY = p * (miniCenterYPx - size.height / 2f)
}

@Composable
fun NowPlayingScreen(
    playerProgress: () -> Float = { 1f },
    setPlayerDragProgress: (Float?) -> Unit = {},
    snapPlayerProgress: suspend (Float) -> Unit = {},
    animatePlayerProgress: suspend (Float, Float) -> Unit = { _, _ -> },
) {
    val st by PlayerController.state.collectAsState()
    val song = st.current ?: run { AppState.nowPlayingOpen = false; return }
    val api = AppState.api ?: return
    var showQueue by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    // телефон: ход открытия очереди 0..1. Список собирается за пару кадров до начала движения —
    // его первая раскладка не ложится в кадры анимации
    val queueP = remember { Animatable(0f) }
    var queueShown by remember { mutableStateOf(false) }
    // очередь едет (открытие/закрытие): на время движения список заморожен, украшения выключены,
    // а невидимое под панелью тяжёлое (визуализатор, перемотка) стоит на паузе — см. пункт 1.6 плана
    var queueMoving by remember { mutableStateOf(false) }
    // Ручное потягивание панели ведёт это синхронное значение (пишется прямо из жеста
    // в том же кадре), а не Animatable через корутины: snapTo из обработчика жеста
    // применяется только на следующем кадре и спорит с соседними вызовами — панель
    // отставала от пальца и дёргалась. Animatable остаётся для кнопочных анимаций.
    var queueDragP by remember { mutableStateOf<Float?>(null) }
    val queueProgress: () -> Float = { queueDragP ?: queueP.value }
    LaunchedEffect(showQueue) {
        if (showQueue) {
            queueMoving = true
            queueShown = true
            repeat(2) { withFrameNanos { } }
            try {
                queueP.animateTo(1f, tween(240, easing = FastOutSlowInEasing))
            } finally {
                queueMoving = false
            }
        } else if (queueShown) {
            // кадр готовим заранее: пока панель ещё непрозрачна, даём плееру под ней
            // кадр-два на замер и раскладку, и только потом запускаем движение одним слоем
            repeat(2) { withFrameNanos { } }
            queueMoving = true
            try {
                queueP.animateTo(0f, tween((180f * queueP.value).toInt().coerceIn(50, 180), easing = FastOutSlowInEasing))
                // снятие панели с экрана — через пару кадров после конца анимации,
                // когда она уже уехала за край: разбор списка не попадает в кадры движения
                repeat(2) { withFrameNanos { } }
                queueShown = false
            } finally {
                queueMoving = false
            }
        }
    }
    PlatformBackHandler(showQueue) { showQueue = false }
    LaunchedEffect(song.coverArt) { AppState.updateCoverSeed(song.coverArt) }

    // Переход обложек «из тумана» везде: показанная страница, соседняя и доля перехода.
    // Фон в drawBehind смешивается между цветами двух обложек по этой же доле, поэтому
    // перекрашивается ровно вместе с обложкой, а не отдельным таймером после неё.
    var shownSong by remember { mutableStateOf(song) }
    var neighborSong by remember { mutableStateOf<Song?>(null) }
    var neighborSide by remember { mutableIntStateOf(1) }
    val stripBusy = remember { booleanArrayOf(false) }
    var prevIndex by remember { mutableIntStateOf(st.index) }
    val fogAnim = remember { Animatable(0f) }
    var shownSeed by remember { mutableStateOf<Color?>(ThemeState.coverSeed) }
    var neighborSeed by remember { mutableStateOf<Color?>(null) }
    // если цвет новой обложки не успел посчитаться к концу туманного перехода, фон догоняет
    // его отдельной плавной анимацией, а не скачком в момент готовности цвета
    val bgLateAnim = remember { Animatable(0f) }
    val bgLate = remember { booleanArrayOf(false) }
    var lateFromBase by remember { mutableStateOf<Color?>(null) }
    var lateFromC1 by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(neighborSong?.coverArt) {
        neighborSeed = neighborSong?.let { AppState.seedFor(it.coverArt) }
    }

    // фон — акцентные цвета обложки (палитра Material You из её основного цвета), плавно меняются
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val coverScheme = rememberSeedScheme(ThemeState.coverSeed ?: MaterialTheme.colorScheme.primary, dark,
        style = if (ThemeState.coverSeed?.isNeutral() == true) PaletteStyle.Monochrome else PaletteStyle.Vibrant)
    // палитры фона — синхронные: иначе в кадре окончания перехода фон на кадр показывал старую палитру
    val schemeA = rememberSeedSchemeSync(shownSeed ?: coverScheme.primary, dark,
        style = if (shownSeed?.isNeutral() == true) PaletteStyle.Monochrome else PaletteStyle.Vibrant)
    val schemeB = rememberSeedSchemeSync(neighborSeed ?: shownSeed ?: coverScheme.primary, dark,
        style = if ((neighborSeed ?: shownSeed)?.isNeutral() == true) PaletteStyle.Monochrome else PaletteStyle.Vibrant)
    // цвет показанной обложки; если он пришёл после перехода — плавно догоняет фон до него
    LaunchedEffect(shownSong.coverArt) {
        val fromBase = schemeA.surface
        val fromC1 = schemeA.primaryContainer
        val s = AppState.seedFor(shownSong.coverArt)
        shownSeed = s
        if (bgLate[0]) {
            bgLate[0] = false
            if (s != null) {
                lateFromBase = fromBase; lateFromC1 = fromC1
                bgLateAnim.snapTo(0f)
                bgLateAnim.animateTo(1f, tween(500, easing = FastOutSlowInEasing))
                bgLateAnim.snapTo(0f)
                lateFromBase = null; lateFromC1 = null
            }
        }
    }

    // заранее грузим обложки соседних треков того же размера — при перелистывании они уже готовы
    var coverPx by remember { mutableStateOf(0f) }
    LaunchedEffect(coverPx) { if (coverPx > 0f) AppState.playerCoverSizes["player"] = coverRequestSize(coverPx, 1000) }
    val ctx = LocalPlatformContext.current
    LaunchedEffect(st.index, st.queue.size, coverPx) {
        if (coverPx <= 0f) return@LaunchedEffect
        val size = coverRequestSize(coverPx, 1000)
        // окно ±3 в обе стороны, картинки и цвета: при быстром листании загрузка обложки
        // с сервера не успевает за фликами, и Coil продолжает показывать предыдущую
        (-3..3).filter { it != 0 }.mapNotNull { st.queue.getOrNull(st.index + it)?.song }.forEach { s ->
            if (s.coverArt.isNotEmpty()) { AppState.preloadCoverSeed(s.coverArt); AppState.preloadCoverImage(ctx, s.coverArt, size) }
        }
    }

    val scope = rememberCoroutineScope()
    // Положение полного листа и безопасной области контента в корне окна: настоящие границы
    // мини-плеера пересчитываем из корневых координат в нужную систему координат.
    val sheetOffset = remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val contentOffset = remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    // пока координаты листа и безопасной области не замерены через onGloballyPositioned,
    // на первом кадре копия мини-плеера и обложка уезжают вниз на высоту строки состояния
    val sheetMeasured = remember { mutableStateOf(false) }
    val contentMeasured = remember { mutableStateOf(false) }
    // Цвет карточки мини-плеера этой обложки: фон окна плеера плавно уходит в него к концу
    // сворачивания, поэтому стык «окно стало карточкой» не виден (без резкой смены цвета).
    val miniCardColor = miniPlayerCardColor(coverAccentScheme(song.coverArt))
    // Фон окна плеера: при закрытии окно сжимается в карточку мини-плеера, и его фон
    // плавно перекрашивается в цвет этой карточки (miniBlend 0 — палитра обложки, 1 — мини-плеер).
    // Отдельного заднем фона, постепенно исчезающего под окном, больше нет.
    fun DrawScope.drawPlayerBackground(miniBlend: Float) {
        // цвета читаются только здесь: доля перехода читается в draw-фазе, экран перерисовывается,
        // а не пересобирается целиком на каждом кадре; фон идёт ровно за туманом обложки
        val f = if (neighborSong == null) 0f else fogAnim.value.coerceIn(0f, 1f)
        val lateB = lateFromBase; val lateC = lateFromC1
        val base: Color
        val c1: Color
        if (f > 0f) {
            base = lerp(schemeA.surface, schemeB.surface, f)
            c1 = lerp(schemeA.primaryContainer, schemeB.primaryContainer, f)
        } else if (bgLateAnim.value > 0f && lateB != null && lateC != null) {
            base = lerp(lateB, schemeB.surface, bgLateAnim.value)
            c1 = lerp(lateC, schemeB.primaryContainer, bgLateAnim.value)
        } else {
            base = schemeA.surface
            c1 = schemeA.primaryContainer
        }
        // сверху цвет обложки, книзу он уходит в фон
        // на светлой обложке цвет приглушён: иначе подписи сверху сливаются с фоном.
        // Приглушение нарастает плавно с яркостью: резкий порог давал мелькание при переходе
        // между тёмной и светлой обложками (яркость смешанного цвета пересекала порог скачком)
        val top = if (dark) {
            val t = ((c1.luminance() - 0.08f) / 0.24f).coerceIn(0f, 1f)
            val smooth = t * t * (3f - 2f * t)
            lerp(c1, base, smooth * 0.6f)
        } else c1
        // ближе к концу сворачивания весь фон плавно уходит в цвет карточки мини-плеера
        val drawBase = lerp(base, miniCardColor, miniBlend)
        val drawTop = lerp(top, miniCardColor, miniBlend)
        drawRect(drawBase)
        drawRect(Brush.verticalGradient(0f to drawTop, 0.75f to drawBase))
    }

    // Свайп вниз вне обложки: ведёт общий ход морфа плеера синхронно (без отставания от пальца).
    Box(Modifier.fillMaxSize().clip(RectangleShape)
        .then(Modifier.pointerInput(Unit) {
            val velocity = VelocityTracker()
            var startP = 1f
            var netY = 0f
            detectVerticalDragGestures(
                onDragStart = {
                    velocity.resetTracking()
                    netY = 0f
                    startP = playerProgress()
                    setPlayerDragProgress(startP)
                },
                onDragCancel = {
                    val vel = (-velocity.calculateVelocity().y / size.height.toFloat().coerceAtLeast(1f)).coerceIn(-3f, 3f)
                    scope.launch {
                        val rel = playerProgress()
                        snapPlayerProgress(rel); setPlayerDragProgress(null); animatePlayerProgress(1f, vel)
                    }
                },
                onDragEnd = {
                    val velYpx = velocity.calculateVelocity().y
                    val velDownDp = velYpx / density
                    // скорость пальца в долях хода: с неё продолжит движение анимация после отпускания
                    val pVel = (-velYpx / size.height.toFloat().coerceAtLeast(1f)).coerceIn(-3f, 3f)
                    val releasedP = playerProgress()
                    val travelled = (startP - releasedP).coerceIn(0f, 1f)
                    scope.launch {
                        snapPlayerProgress(releasedP); setPlayerDragProgress(null)
                        if (flingOrFraction(velDownDp, travelled)) {
                            AppState.playerReleaseVelocity = pVel; AppState.back()
                        } else animatePlayerProgress(1f, pVel)
                    }
                },
            ) { change, amount ->
                change.consume()
                velocity.addPosition(change.uptimeMillis, change.position)
                netY += amount
                val hPx = size.height.toFloat().coerceAtLeast(1f)
                setPlayerDragProgress((startP - netY / hPx).coerceIn(0f, 1f))
            }
        })
        .clickable(remember { MutableInteractionSource() }, indication = null) {}) {
        // все кнопки и ползунок — в цветах обложки
        MaterialTheme(colorScheme = coverScheme) {
        // вырез камеры и системные полосы: фон тянется на весь экран (включая шторку и навигацию),
        // а само содержимое плеера внутри получает отступы от них
        // Читаем в composition-фазе, а не внутри graphicsLayer: иначе в первом кадре
        // onGloballyPositioned успевает выставить true до draw-фазы, и слой рисуется
        // с ещё старыми (нулевыми) overlayCardCyPx / measuredMiniCoverCenter.
        val coordsReady = sheetMeasured.value && contentMeasured.value
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .onGloballyPositioned { sheetOffset.value = it.positionInRoot(); sheetMeasured.value = true }
                .graphicsLayer { alpha = if (coordsReady) 1f else 0f }
        ) {
            // Ход открытия плеера 0..1: окно большого плеера плавно переходит в окно
            // мини-плеера (карточка внизу), обложка масштабно переезжает на своё место
            // в мини-плеере, остальные элементы (название, кнопки, ползунок, верхняя
            // строка, очередь) на ходу исчезают. Всё — функции одного значения хода,
            // поэтому палец в середине любого перехода уводит движение строго обратно.
            // Геометрия карточки мини-плеера: настоящие замеренные границы (мини-плеер сам
            // сообщает их в AppState), пересчитанные в координаты листа; расчётные значения
            // ниже — только запасной вариант на первые кадры до замера.
            val screenWDp = maxWidth
            val screenHDp = maxHeight
            val sheetDensity = LocalDensity.current
            val screenWPx = with(sheetDensity) { screenWDp.toPx() }
            val screenHPx = with(sheetDensity) { screenHDp.toPx() }
            val measuredCard = AppState.miniCardBounds?.let {
                androidx.compose.ui.geometry.Rect(
                    it.left - sheetOffset.value.x, it.top - sheetOffset.value.y,
                    it.right - sheetOffset.value.x, it.bottom - sheetOffset.value.y)
            }
            val cardWPx = measuredCard?.width ?: with(sheetDensity) { (minOf(screenWDp, 900.dp) - 20.dp).toPx() }
            val cardHPx = measuredCard?.height ?: with(sheetDensity) { 66.dp.toPx() }
            val cardCxPx = measuredCard?.center?.x ?: screenWPx / 2f
            val cardCyPx = measuredCard?.center?.y ?: with(sheetDensity) {
                (screenHDp - ((if (AppState.narrow) 118.dp else 38.dp) - 34.dp) - 33.dp).toPx()
            }
            // скругление карточки — настоящее (та же форма, что у карточки мини-плеера)
            val cardCornerPx = MaterialTheme.shapes.large.topStart.toPx(androidx.compose.ui.geometry.Size(screenWPx, screenHPx), sheetDensity)
            fun winE(): Float = smoothSegment(playerProgress(), 0f, 1f)
            fun winScaleX(e: Float): Float = lerpF(cardWPx / screenWPx.coerceAtLeast(1f), 1f, e)
            fun winScaleY(e: Float): Float = lerpF(cardHPx / screenHPx.coerceAtLeast(1f), 1f, e)
            fun coverPlayerMorph(): Float = 1f - winE()
            // остальные элементы: гаснут намного раньше, чем обложка доезжает до них и чем
            // верхняя строка выйдет за край сжимающегося окна (при закрытии — в самом начале
            // хода; при открытии проявляются только когда обложка уже почти на месте)
            fun elementsAlpha(): Float = smoothSegment(playerProgress(), 0.75f, 0.95f)
            // верхняя строка уходит намного раньше остальных: ещё когда окно почти полное,
            // чтобы не оказаться за его сжимающимся верхним краем (при открытии — наоборот,
            // появляется только когда окно уже почти развернулось)
            fun topBarAlpha(): Float = smoothSegment(playerProgress(), 0.9f, 1f)
            // Сжимается только фон окна (отдельный слой ниже): при e=0 он занимает ровно
            // карточку мини-плеера и закруглён как она, при e=1 — весь экран без закругления.
            // Содержимое окна (обложка и элементы) в этом преобразовании не участвует:
            // обложка масштабно едет в мини-плеер своим морфом, элементы просто исчезают.
            Box(Modifier.fillMaxSize().graphicsLayer {
                val e = winE()
                val sx = winScaleX(e); val sy = winScaleY(e)
                scaleX = sx; scaleY = sy
                translationX = (1f - e) * (cardCxPx - screenWPx / 2f)
                translationY = (1f - e) * (cardCyPx - screenHPx / 2f)
                val rx = (cardCornerPx * (1f - e) / sx.coerceAtLeast(0.01f)).coerceAtLeast(0f)
                val ry = (cardCornerPx * (1f - e) / sy.coerceAtLeast(0.01f)).coerceAtLeast(0f)
                // углы карточки круглые на экране в обе стороны: в слое, который сжимается
                // неравномерно по осям, радиусы по осям разные (эллиптические углы)
                shape = object : Shape {
                    override fun createOutline(size: Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                                               density: androidx.compose.ui.unit.Density) =
                        androidx.compose.ui.graphics.Outline.Generic(Path().apply {
                            val w = size.width; val h = size.height
                            val crx = rx.coerceAtMost(w / 2f); val cry = ry.coerceAtMost(h / 2f)
                            moveTo(crx, 0f)
                            lineTo(w - crx, 0f); arcTo(Rect(w - 2f * crx, 0f, w, 2f * cry), -90f, 90f, false)
                            lineTo(w, h - cry); arcTo(Rect(w - 2f * crx, h - 2f * cry, w, h), 0f, 90f, false)
                            lineTo(crx, h); arcTo(Rect(0f, h - 2f * cry, 2f * crx, h), 90f, 90f, false)
                            lineTo(0f, cry); arcTo(Rect(0f, 0f, 2f * crx, 2f * cry), 180f, 90f, false)
                            close()
                        })
                }
                clip = e < 0.999f
            }.drawBehind {
                // фон плавно уходит в цвет карточки мини-плеера к середине сворачивания:
                // дальше окно сжимается уже в её цвете, стыка в конце нет
                drawPlayerBackground(1f - smoothSegment(playerProgress(), 0f, 0.5f))
            }) {}
            BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().displayCutoutPadding()
                .onGloballyPositioned { contentOffset.value = it.positionInRoot(); contentMeasured.value = true }) {
            val innerWDp = maxWidth
            val innerHDp = maxHeight
            // центр настоящей мини-обложки в координатах безопасной области контента — цель морфа обложки
            val measuredMiniCoverCenter = AppState.miniCoverBounds?.let {
                androidx.compose.ui.geometry.Offset(it.center.x - contentOffset.value.x, it.center.y - contentOffset.value.y)
            }
            val overlayCardCxPx = cardCxPx - (contentOffset.value.x - sheetOffset.value.x)
            val overlayCardCyPx = cardCyPx - (contentOffset.value.y - sheetOffset.value.y)
            // широкий вид — и в любом альбомном окне (телефон в ландшафте): там телефонный вид сжимал обложку по высоте.
            // Размер — в настоящих dp, без уменьшения интерфейса (LocalUiScale): уменьшенный на узком окне ПК «вырастал»
            // на 14%, и при сужении окна плеер прыгал в широкий вид. Из широкого — только на 6% ниже порога: у самой
            // границы вид не мигает туда-сюда
            val uiScale = LocalUiScale.current
            val wasWide = remember { booleanArrayOf(false) }
            val keep = if (wasWide[0]) WIDE_KEEP else 1f
            val wide = (screenWDp * uiScale > 840.dp * keep || screenWDp > screenHDp * 1.2f * keep).also { wasWide[0] = it }
            // низкий широкий (телефон в ландшафте): без верхней строки, всё на всю высоту
            val low = wide && screenHDp < LOW_PLAYER_HEIGHT
            // Переход обложек «из тумана»: уходящая растворяется с размытием, новая проявляется
            // из тумана на том же месте. Палец ведёт долю перехода, отпущенный доводит её анимацией;
            // трек меняется в начале доводки (название и фон идут следом за той же долей).
            // m — окно обложки, coverSize — её размер, liftY — подъём в широком виде;
            // miniProgress/morphScale — ход морфа в мини (0 — большая, 1 — мини) и его масштаб:
            // по ним скругление обложки плавно переходит от большого к миниатюрному.
            // масштаб страницы обложки на паузе — вынесен наверх, чтобы подмена картинки
            // в конце морфа могла точно повторять размер morph-обложки
            val coverPlayScale by animateFloatAsState(if (st.playing) 1f else 0.9f, spring(dampingRatio = 0.6f, stiffness = 350f))
            val coverBlock: @Composable (Modifier, Dp, Dp, () -> Float, () -> Float) -> Unit = { m, coverSize, liftY, miniProgress, morphScale ->
                val scale = coverPlayScale
                val density = LocalDensity.current
                val fogBlurPx = with(density) { 14.dp.toPx() }
                // скругление большой обложки и мини-обложки (как в мини-плеере) — конечные точки морфа скругления
                val bigCoverRadiusPx = MaterialTheme.shapes.extraLarge.topStart.toPx(androidx.compose.ui.geometry.Size(with(density) { coverSize.toPx() }, with(density) { coverSize.toPx() }), density)
                val miniCoverRadiusPx = MaterialTheme.shapes.small.topStart.toPx(androidx.compose.ui.geometry.Size(with(density) { coverSize.toPx() }, with(density) { coverSize.toPx() }), density)
                val screenHeightPx = with(density) { screenHDp.toPx() }
                LaunchedEffect(coverSize) { coverPx = with(density) { coverSize.toPx() } }
                // метаданные того же трека (правка тегов/обложки) — обновить показанную страницу
                LaunchedEffect(song) {
                    if (shownSong.id == song.id) shownSong = song
                }
                // смена трека не свайпом (кнопки, автоследующий): соседняя — сразу новая обложка,
                // она проявляется из тумана, а уходящая растворяется; старой в центре не мелькает.
                // Если переход уже идёт (свайп или предыдущая кнопка) — ждём его конца и только потом
                // доводим обложку до актуального трека: иначе при быстрой смене обложка залипала
                // на старой, а название с исполнителем уже были новые.
                LaunchedEffect(song.id, st.index) {
                    if (shownSong.id == song.id) {
                        if (neighborSong != null) { neighborSong = null; scope.launch { fogAnim.snapTo(0f) } }
                        prevIndex = st.index; return@LaunchedEffect
                    }
                    if (AppState.snapTransitions) {
                        shownSong = song; neighborSong = null; fogAnim.snapTo(0f); prevIndex = st.index; return@LaunchedEffect
                    }
                    while (stripBusy[0]) delay(16)
                    if (shownSong.id == song.id) {
                        if (neighborSong != null) { neighborSong = null; scope.launch { fogAnim.snapTo(0f) } }
                        prevIndex = st.index; return@LaunchedEffect
                    }
                    stripBusy[0] = true
                    try {
                        neighborSong = song
                        neighborSide = if (st.index >= prevIndex) 1 else -1
                        fogAnim.snapTo(0f)
                        fogAnim.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
                        fogAnim.snapTo(0f)
                        shownSong = song
                        if (neighborSeed != null) { shownSeed = neighborSeed; bgLate[0] = false } else bgLate[0] = true
                        neighborSong = null
                    } finally {
                        // отменённая анимация (быстрая повторная смена) не должна оставлять флаг взведённым;
                        // а показанную обложку доводим до актуального трека сразу: иначе при серии
                        // быстрых смен каждая анимация отменяется следующей, и обложка замерзала
                        // на стартовом треке, пока листание не останавливалось (подтверждено логом)
                        stripBusy[0] = false
                        val curNow = PlayerController.state.value.current
                        if (curNow != null && shownSong.id != curNow.id) {
                            if (neighborSong?.id == song.id) neighborSong = null
                            bgLate[0] = true
                            shownSong = curNow
                            scope.launch { fogAnim.snapTo(0f) }
                        }
                    }
                    prevIndex = st.index
                }
                val CoverPage: @Composable BoxScope.(Song, Boolean) -> Unit = { s, incoming ->
                    val k = AppState.albumKey(s.albumArtistName, s.album)
                    Box(Modifier.align(Alignment.Center)
                        .offset { IntOffset(0, (-liftY).roundToPx()) }
                        .size(coverSize)
                        // доля и масштаб читаются в draw-фазе: при перетаскивании не пересобираем экран
                        .graphicsLayer {
                            // без соседней страницы показанная обложка всегда чёткая: иначе
                            // отменённый переход оставлял долю тумана, и обложка висела размытой
                            val f = if (neighborSong == null && !incoming) 0f else fogAnim.value.coerceIn(0f, 1f)
                            // в самом конце морфа картинку плавно сменяет та же маленькая картинка,
                            // что рисует мини-плеер (слой поверх, см. ветки раскладки): иначе в
                            // последнем кадре резко менялась сама выборка изображения
                            alpha = (if (incoming) f else 1f - f) * (1f - smoothSegment(coverPlayerMorph(), 0.8f, 1f))
                            // масштаб паузы (0.9) к миниатюре плавно уходит в 1: иначе обложка
                            // прилетала в мини-плеер на 10% меньше настоящей и прыгала в конце
                            val mp = miniProgress().coerceIn(0f, 1f)
                            val pageScale = lerpF(scale, 1f, mp)
                            scaleX = pageScale; scaleY = pageScale
                            val blur = if (incoming) (1f - f) * fogBlurPx else f * fogBlurPx * 0.6f
                            if (blur > 0.5f) renderEffect = BlurEffect(blur, blur, TileMode.Decal)
                            // скругление морфится вместе с размером: в миниатюре — как у мини-плеера,
                            // радиус в локальных координатах делится на общий масштаб морфа и страницы
                            val totalScale = (morphScale().coerceAtLeast(0.01f) * pageScale).coerceAtLeast(0.01f)
                            val radiusLocal = lerpF(bigCoverRadiusPx, miniCoverRadiusPx, mp) / totalScale
                            shape = RoundedCornerShape(CornerSize(radiusLocal))
                            clip = true
                        }) {
                        val animTarget = AppState.animatedTargetFor(s)
                        val animAlbumKey = animTarget?.takeIf { it.first == "album" }?.second ?: k
                        // своя обрезка картинки — прямоугольная: округлость задаёт только слой
                        // страницы выше (морфится каждый кадр, иначе контур формы кешировался)
                        Cover(s.coverArt, Modifier.fillMaxSize(), size = 1000, shape = androidx.compose.ui.graphics.RectangleShape, vinylSeed = "mf-${s.id}", urgent = true,
                            animatedKey = animAlbumKey, animatedTrackId = s.id)
                        // Android: входящей странице того же альбома второе видео не заводим —
                        // второй плеер начал бы с нуля и на коммите прыгнул обратно на первый.
                        // Уходящий плеер продолжает тот же цикл, на коммите он и остаётся показанным.
                        // Также на Android не создаём ExoPlayer/SurfaceView во время анимации
                        // раскрытия: он даёт заметный фриз первого кадра.
                        val animSettled by remember { derivedStateOf { Platform.name != "android" || AppState.playerMorphProgress >= 0.99f } }
                        val sameAnimIncoming = incoming && Platform.name == "android" &&
                            animTarget != null && animTarget == AppState.animatedTargetFor(shownSong)
                        if (animTarget != null && !sameAnimIncoming && animSettled) {
                            AnimatedCoverView(api.mediaUrl(animTarget.first, "animated", animTarget.second), st.playing, Modifier.fillMaxSize())
                        }
                    }
                }
                // Мгновенно завершить текущий переход: показанной становится обложка актуального
                // трека. Нужно при быстром листании: иначе свайп, начавшийся во время доводки
                // предыдущего перехода, терялся, и обложка оставалась на стартовом треке,
                // пока листание не останавливалось.
                fun commitTransition() {
                    val cur = PlayerController.state.value.current
                    if (cur != null) {
                        if (neighborSong?.id == cur.id && neighborSeed != null) {
                            shownSeed = neighborSeed; bgLate[0] = false
                        } else {
                            bgLate[0] = true
                        }
                        shownSong = cur
                        prevIndex = PlayerController.state.value.index
                    }
                    neighborSong = null
                    stripBusy[0] = false
                    scope.launch { fogAnim.snapTo(0f) }
                }
                Box(m.pointerInput(Unit) {
                    val velocityTracker = VelocityTracker()
                    // ось жеста: true — горизонтальный (листать треки), false — вертикальный
                    // (вверх — открыть очередь), направление фиксируется в начале движения
                    var axisHorizontal: Boolean? = null
                    var upNet = 0f
                    var downNet = 0f
                    var dragStartP = 1f
                    fun millis(dist: Float, pitch: Float) =
                        if (pitch <= 0f) 200 else (dist / pitch * 300).toInt().coerceIn(80, 400)
                    detectDragGestures(
                        onDragStart = {
                            velocityTracker.resetTracking()
                            axisHorizontal = null
                            upNet = 0f
                            downNet = 0f
                            dragStartP = playerProgress()
                            setPlayerDragProgress(dragStartP)
                        },
                        onDragCancel = {
                            if (axisHorizontal == true) scope.launch {
                                fogAnim.animateTo(0f, tween(220, easing = FastOutSlowInEasing))
                                neighborSong = null
                            } else if (axisHorizontal == false) scope.launch {
                                val rel = playerProgress()
                                val vel = (-velocityTracker.calculateVelocity().y / screenHeightPx.coerceAtLeast(1f)).coerceIn(-3f, 3f)
                                snapPlayerProgress(rel); setPlayerDragProgress(null); animatePlayerProgress(1f, vel)
                            }
                        },
                        onDragEnd = {
                            if (axisHorizontal == false) {
                                // Вверх — очередь, вниз — закрытие плеера: тот же dragY, что у внешнего
                                // свайпа вниз вне обложки (детектор обложки перехватывает жест первым,
                                // наружу вниз он не пропускает — раньше закрытие плеера с обложки не работало)
                                val velY = velocityTracker.calculateVelocity().y
                                val velUpDp = -velY / density.density
                                val velDownDp = velY / density.density
                                // скорость пальца в долях хода — с неё продолжит анимация после отпускания
                                val pVel = (-velY / screenHeightPx.coerceAtLeast(1f)).coerceIn(-3f, 3f)
                                val releasedP = playerProgress()
                                when {
                                    upNet > 0f && flingOrFraction(velUpDp, upNet / size.height.toFloat().coerceAtLeast(1f)) -> {
                                        showQueue = true
                                        scope.launch { snapPlayerProgress(releasedP); setPlayerDragProgress(null); animatePlayerProgress(1f, pVel) }
                                    }
                                    downNet > 0f && flingOrFraction(velDownDp, (dragStartP - releasedP).coerceIn(0f, 1f)) -> {
                                        scope.launch {
                                            snapPlayerProgress(releasedP); setPlayerDragProgress(null)
                                            AppState.playerReleaseVelocity = pVel; AppState.back()
                                        }
                                    }
                                    else -> scope.launch { snapPlayerProgress(releasedP); setPlayerDragProgress(null); animatePlayerProgress(1f, pVel) }
                                }
                                return@detectDragGestures
                            }
                            if (axisHorizontal != true) return@detectDragGestures
                            if (stripBusy[0]) return@detectDragGestures
                            val pitch = size.width.toFloat()
                            val f = fogAnim.value
                            // как в AndroidX Pager: бросок не медленнее 400 dp/s всегда листает
                            // в свою сторону, медленное отпускание решает доля перетаскивания (>30%)
                            val velX = velocityTracker.calculateVelocity().x
                            val fastPx = 400.dp.toPx()
                            val now = PlayerController.state.value
                            val nextSong = when {
                                now.index + 1 < now.queue.size -> now.queue[now.index + 1].song
                                now.repeat == RepeatMode.ALL && now.queue.isNotEmpty() -> now.queue.first().song
                                else -> null
                            }
                            val prevSong = if (now.index > 0) now.queue[now.index - 1].song else null
                            val signed = if (neighborSide > 0) -f else f
                            val toNext = when {
                                velX <= -fastPx -> nextSong != null
                                velX >= fastPx -> false
                                signed < -0.3f -> nextSong != null
                                else -> false
                            }
                            val toPrev = when {
                                velX >= fastPx -> prevSong != null
                                velX <= -fastPx -> false
                                signed > 0.3f -> prevSong != null
                                else -> false
                            }
                            val fast = kotlin.math.abs(velX) >= fastPx && (toNext || toPrev)
                            when {
                                // Смена трека и флаг занятости — синхронно в обработчике отпускания:
                                // при очень быстрых фликах следующий жест начинается раньше, чем
                                // отложенная корутина успевала бы вызвать next() и взвести флаг,
                                // и переходы накладывались друг на друга.
                                toNext -> {
                                    neighborSide = 1
                                    neighborSong = nextSong
                                    stripBusy[0] = true
                                    PlayerController.next()
                                    scope.launch {
                                        try {
                                            fogAnim.animateTo(1f, tween(if (fast) 200 else millis(1f - f, 1f), easing = FastOutSlowInEasing))
                                            fogAnim.snapTo(0f)
                                            shownSong = PlayerController.state.value.current ?: shownSong
                                            if (neighborSeed != null) { shownSeed = neighborSeed; bgLate[0] = false } else bgLate[0] = true
                                            neighborSong = null
                                            prevIndex = PlayerController.state.value.index
                                        } finally {
                                            stripBusy[0] = false
                                            val curNow = PlayerController.state.value.current
                                            if (curNow != null && shownSong.id != curNow.id) {
                                                bgLate[0] = true
                                                shownSong = curNow
                                                scope.launch { fogAnim.snapTo(0f) }
                                            }
                                        }
                                    }
                                }
                                toPrev -> {
                                    neighborSide = -1
                                    neighborSong = prevSong
                                    stripBusy[0] = true
                                    PlayerController.jumpTo(now.index - 1)
                                    scope.launch {
                                        try {
                                            fogAnim.animateTo(1f, tween(if (fast) 200 else millis(1f - f, 1f), easing = FastOutSlowInEasing))
                                            fogAnim.snapTo(0f)
                                            shownSong = PlayerController.state.value.current ?: shownSong
                                            if (neighborSeed != null) { shownSeed = neighborSeed; bgLate[0] = false } else bgLate[0] = true
                                            neighborSong = null
                                            prevIndex = PlayerController.state.value.index
                                        } finally {
                                            stripBusy[0] = false
                                            val curNow = PlayerController.state.value.current
                                            if (curNow != null && shownSong.id != curNow.id) {
                                                bgLate[0] = true
                                                shownSong = curNow
                                                scope.launch { fogAnim.snapTo(0f) }
                                            }
                                        }
                                    }
                                }
                                else -> scope.launch {
                                    fogAnim.animateTo(0f, tween(millis(f, 1f), easing = FastOutSlowInEasing))
                                    neighborSong = null
                                }
                            }
                        },
                    ) { change, dragAmount ->
                        if (axisHorizontal == null) {
                            axisHorizontal = kotlin.math.abs(dragAmount.x) >= kotlin.math.abs(dragAmount.y)
                            if (axisHorizontal == true && stripBusy[0]) commitTransition()
                        }
                        if (axisHorizontal == false) {
                            change.consume()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            upNet -= dragAmount.y
                            downNet += dragAmount.y
                            // Синхронно ведём общий ход морфа: вниз — к мини-плееру, вверх — обратно
                            setPlayerDragProgress((dragStartP - downNet / screenHeightPx.coerceAtLeast(1f)).coerceIn(0f, 1f))
                        } else if (!stripBusy[0]) {
                            change.consume()
                            val pitch = size.width.toFloat()
                            if (pitch > 0f) {
                                // знаковая доля: влево (минус) — следующий, вправо — предыдущий
                                val signed = (if (neighborSide > 0) -fogAnim.value else fogAnim.value) * pitch + dragAmount.x
                                val clamped = signed.coerceIn(-pitch, pitch)
                                val now = PlayerController.state.value
                                fun withNeighbor(next: Song?) {
                                    if (neighborSong?.id != next?.id) neighborSong = next
                                }
                                if (clamped < 0f) {
                                    neighborSide = 1
                                    withNeighbor(when {
                                        now.index + 1 < now.queue.size -> now.queue[now.index + 1].song
                                        now.repeat == RepeatMode.ALL && now.queue.isNotEmpty() -> now.queue.first().song
                                        else -> null
                                    })
                                } else if (clamped > 0f) {
                                    neighborSide = -1
                                    withNeighbor(if (now.index > 0) now.queue[now.index - 1].song else null)
                                }
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                scope.launch { fogAnim.snapTo(kotlin.math.abs(clamped) / pitch) }
                            }
                        }
                    }
                }) {
                    CoverPage(shownSong, false)
                    neighborSong?.let { CoverPage(it, true) }
                }
            }
            val controls: @Composable (Modifier) -> Unit = { m ->
                PlayerControls(m, stretch = !wide, queueFrozen = !wide && (showQueue || queueMoving),
                    titleAlpha = if (wide) ({ 1f }) else ({ (1f - 2f * queueProgress()).coerceIn(0f, 1f) }),
                    onQueue = { showQueue = !showQueue },
                    onSleep = { showSleep = true }, waveColors = listOf(coverScheme.primary, coverScheme.tertiary, coverScheme.secondary))
            }
            // Общей прозрачности у плеера больше нет: обложка одна едет в шапку панели
            // и остаётся видимой (см. узкую раскладку ниже). Затухают только верхняя
            // строка и кнопки управления; тяжёлое под панелью — на паузе через queueFrozen.
            Column(Modifier.fillMaxSize()) {
                var topBarH by remember { mutableStateOf(0.dp) }
                val density = LocalDensity.current
                val source: @Composable (Modifier, Alignment.Horizontal) -> Unit = { m, align ->
                    Column(m, horizontalAlignment = align) {
                        Text(t("playing_from"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(st.sourceTitle.ifEmpty { song.album }, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!low) Row(Modifier.fillMaxWidth()
                    .graphicsLayer {
                        val p = queueProgress()
                        // исчезает раньше остальных элементов при сворачивании окна (topBarAlpha),
                        // чтобы не оказаться за его верхним краем; на узкой раскладке ещё и
                        // затухает под панелью «Далее»
                        alpha = topBarAlpha() * (if (wide) 1f else 1f - p)
                        // при целиком открытой очереди уезжает за экран: прозрачная
                        // верхняя строка принимала бы нажатия сквозь шапку панели
                        translationY = if (!wide && p == 1f) 10000f else 0f
                    }
                    .onSizeChanged { topBarH = with(density) { it.height.toDp() } }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { AppState.back() }) { Icon(Icons.Rounded.KeyboardArrowDown, t("collapse"), Modifier.size(32.dp)) }
                    source(Modifier.weight(1f), Alignment.CenterHorizontally)
                    Spacer(Modifier.size(48.dp))
                }
                if (wide) {
                    // обложка и кнопки — по центру всей высоты экрана, а не места под верхней строкой: подняты на её полвысоты
                    val lift = if (low) 0.dp else topBarH / 2
                    Box(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxSize().padding(start = 56.dp, end = if (low) 32.dp else 56.dp, top = if (low) 8.dp else 0.dp, bottom = if (low) 8.dp else 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(if (low) 32.dp else 56.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        // очередь — на месте обложки, на всю левую половину: обложка уезжает вверх, очередь выезжает снизу;
                        // кнопки справа стоят на месте
                        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().graphicsLayer { clip = queueP.value > 0f }) {
                            val side = minOf(maxWidth, maxHeight - lift * 2, 560.dp)
                            // Морф обложки в мини-плеер по ходу открытия плеера (широкая раскладка):
                            // цель — настоящий центр мини-обложки (замерен), пересчитанный в локальные
                            // координаты этого блока (минус отступы ряда и верхней строки; по высоте
                            // ещё плюс подъём lift, умноженный на итоговый масштаб мини-обложки —
                            // на столько подъём сжимается вместе с обложкой).
                            val wideDensity = LocalDensity.current
                            val widePlayerMiniScale = 48f / side.value.coerceAtLeast(1f)
                            val wideBoxOriginYPx = with(wideDensity) { (if (low) 8.dp else topBarH).toPx() }
                            val wideLiftPx = with(wideDensity) { lift.toPx() }
                            val wideMiniCenterX = measuredMiniCoverCenter?.let { it.x - with(wideDensity) { 56.dp.toPx() } }
                                ?: with(wideDensity) {
                                    ((screenWDp - minOf(screenWDp, 900.dp)) / 2 + 42.dp - 56.dp).toPx()
                                }
                            val wideMiniCenterY = measuredMiniCoverCenter?.let { it.y - wideBoxOriginYPx + wideLiftPx * widePlayerMiniScale }
                                ?: with(wideDensity) {
                                    (screenHDp - (if (AppState.narrow) 118.dp else 38.dp) - (if (low) 8.dp else topBarH) + lift * widePlayerMiniScale).toPx()
                                }
                            val wideLeftWPx = with(wideDensity) { maxWidth.toPx() }
                            val wideLeftHPx = with(wideDensity) { maxHeight.toPx() }
                            val wideSidePx = with(wideDensity) { side.toPx() }
                            val wideBigRadiusPx = MaterialTheme.shapes.extraLarge.topStart.toPx(androidx.compose.ui.geometry.Size(wideSidePx, wideSidePx), wideDensity)
                            val wideMiniRadiusPx = MaterialTheme.shapes.small.topStart.toPx(androidx.compose.ui.geometry.Size(wideSidePx, wideSidePx), wideDensity)
                            // при полностью открытой и остановленной очереди обложка под ней
                            // прозрачна — не собираем и не рисуем её вовсе
                            if (!showQueue || queueMoving) coverBlock(Modifier.fillMaxSize()
                                .coverMorph({ coverPlayerMorph() }, widePlayerMiniScale, wideMiniCenterX, wideMiniCenterY)
                                .graphicsLayer {
                                    val p = queueP.value
                                    translationY = -p * size.height * 1.5f
                                    alpha = 1f - p
                                }
                                .zIndex(10f), side, lift,
                                { coverPlayerMorph() },
                                { lerpF(1f, widePlayerMiniScale, coverPlayerMorph()) })
                            // та же мини-картинка, что в мини-плеере, поверх морфа в самом его конце
                            // (иначе в последнем кадре резко менялась выборка изображения)
                            if (!showQueue || queueMoving) Box(Modifier.size(48.dp).align(Alignment.TopStart).zIndex(11f).graphicsLayer {
                                val pm = coverPlayerMorph()
                                val sc = lerpF(1f, widePlayerMiniScale, pm)
                                val cx = lerpF(wideLeftWPx / 2f, wideMiniCenterX, pm)
                                val cy = lerpF(wideLeftHPx / 2f, wideMiniCenterY, pm) - wideLiftPx * sc
                                translationX = cx - size.width / 2f
                                translationY = cy - size.height / 2f
                                alpha = smoothSegment(pm, 0.8f, 1f)
                                // подмена точно повторяет morph-обложку по размеру и скруглению
                                val pageScale = lerpF(coverPlayScale, 1f, pm)
                                val overlayScale = (wideSidePx * sc * pageScale / size.width.coerceAtLeast(1f)).coerceAtLeast(0.01f)
                                scaleX = overlayScale; scaleY = overlayScale
                                val radiusLocal = lerpF(wideBigRadiusPx, wideMiniRadiusPx, pm) / overlayScale
                                shape = RoundedCornerShape(CornerSize(radiusLocal))
                                clip = true
                            }) {
                                Cover(song.coverArt, Modifier.fillMaxSize(), size = 150, shape = MaterialTheme.shapes.small, vinylSeed = "mf-${song.id}",
                                animatedKey = AppState.albumKey(song.albumArtistName, song.album), animatedTrackId = song.id)
                            }
                            if (queueShown) QueueList(Modifier.fillMaxSize().graphicsLayer {
                                val p = queueP.value
                                // прозрачность очереди не трогаем, пока открыто только она (слой
                                // просто едет); исчезает список лишь при сворачивании окна целиком
                                translationY = (1f - p) * size.height
                                alpha = if (playerProgress() >= 0.999f) 1f else elementsAlpha()
                            }.then(if (queueMoving) Modifier else Modifier.fadingEdges(top = 0.6f, bottom = 1f, size = 48.dp)), // края списка растворяются, только на остановке
                                frozen = queueMoving)
                        }
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                            // низкое окно: откуда играет — над кнопками, верхней строки нет
                            if (low) source(Modifier.fillMaxWidth().padding(bottom = 4.dp), Alignment.CenterHorizontally)
                            Box(Modifier.fillMaxWidth().offset(y = -lift)
                                .then(if (low) Modifier.weight(1f) else Modifier), contentAlignment = Alignment.Center) {
                                controls(Modifier.fillMaxWidth().graphicsLayer { alpha = elementsAlpha() })
                            }
                        }
                    }
                    // низкое окно: «Свернуть» — в углу, над полем слева
                    if (low) IconButton(onClick = { AppState.back() }, Modifier.align(Alignment.TopStart).padding(4.dp)) {
                        Icon(Icons.Rounded.KeyboardArrowDown, t("collapse"), Modifier.size(32.dp))
                    }
                    }
                } else {
                    // телефон: очередь — панель «Далее» поверх плеера, рисуется в BoxWithConstraints ниже
                    // кнопки занимают всю высоту до низа экрана; на низком экране обложка уменьшается
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val side = (maxWidth - 56.dp).coerceAtMost(maxHeight - CONTROLS_MIN_HEIGHT).coerceAtLeast(COVER_MIN_SIZE)
                        // Обложка одна едет за панелью, как в Oto: при открытой очереди она
                        // свёрнута в маленькую обложку шапки панели (48 dp слева сверху),
                        // при закрытии разворачивается обратно в полную. Мини-центр:
                        // x = 16 dp отступ + половина 48 dp от левого края экрана,
                        // y = 8 dp + половина 48 dp от верха экрана, минус сдвиг блока
                        // обложки вниз (верхняя строка плеера), т.к. центр — локальный.
                        val coverDensity = LocalDensity.current
                        val miniScale = 48f / side.value
                        val miniCenterX = with(coverDensity) { 40.dp.toPx() }
                        val miniCenterY = with(coverDensity) { (32.dp - (if (low) 0.dp else topBarH)).toPx() }
                        val fullBottomDp = (if (low) 0.dp else topBarH) + side
                        val rootHeightDp = (if (low) 0.dp else topBarH) + maxHeight
                        // Морф обложки в мини-плеер по ходу открытия плеера: центр — настоящий
                        // центр мини-обложки (замерен), размер 48 dp — как сама мини-обложка.
                        // Центр здесь локальный для блока обложки (блок под верхней строкой).
                        val playerMiniScale = 48f / side.value.coerceAtLeast(1f)
                        val topOffsetPx = with(coverDensity) { (if (low) 0.dp else topBarH).toPx() }
                        val playerMiniCenterX = measuredMiniCoverCenter?.x ?: with(coverDensity) { 42.dp.toPx() }
                        val playerMiniCenterY = measuredMiniCoverCenter?.let { it.y - topOffsetPx }
                            ?: with(coverDensity) { (rootHeightDp - (if (AppState.narrow) 118.dp else 38.dp) - (if (low) 0.dp else topBarH)).toPx() }
                        val coverBoxHPx = with(coverDensity) { side.toPx() }
                        val narrowBigRadiusPx = MaterialTheme.shapes.extraLarge.topStart.toPx(androidx.compose.ui.geometry.Size(coverBoxHPx, coverBoxHPx), coverDensity)
                        val narrowMiniRadiusPx = MaterialTheme.shapes.small.topStart.toPx(androidx.compose.ui.geometry.Size(coverBoxHPx, coverBoxHPx), coverDensity)
                        // Доля морфа в шапку очереди (общий расчёт для морфа и для скругления обложки)
                        fun queueMorphP(): Float {
                            val p = queueProgress()
                            val desired = 1f - (1f - p) / 0.45f
                            val panelTopDp = 64.dp + (rootHeightDp - 64.dp) * (1f - p)
                            val minP = ((fullBottomDp - (panelTopDp - 8.dp)).value / (fullBottomDp - 56.dp).value).coerceIn(0f, 1f)
                            return maxOf(desired, minP).coerceIn(0f, 1f)
                        }
                        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                            // Обложка доходит до полной раньше панели (к 45% хода): иначе при
                            // потягивании под уезжающей панелью остаётся пустая тёмная полоса —
                            // обложка ещё маленькая и в основном за панелью. Панель после этого
                            // просто уезжает со статичной полной обложкой под ней, как в Oto.
                            // Но обложка не идёт впереди панели и держит исходное расстояние
                            // до её края: в покое при открытой очереди мини-обложка кончается
                            // на 56 dp, край панели — на 64 dp, зазор 8 dp. Рост обложки ограничен
                            // так, чтобы её низ не опускался ближе этого зазора к краю меню.
                            coverBlock(Modifier.fillMaxWidth().height(side)
                                // один общий морф: сначала цель очереди (шапка панели), дальше
                                // из неё — цель мини-плеера; при закрытой очереди сразу в мини-плеер
                                .graphicsLayer {
                                    compositingStrategy = CompositingStrategy.Offscreen
                                    val qm = queueMorphP()
                                    val pm = coverPlayerMorph()
                                    val s1 = lerpF(1f, miniScale, qm)
                                    val sc = lerpF(s1, playerMiniScale, pm)
                                    scaleX = sc; scaleY = sc
                                    val cx = lerpF(lerpF(size.width / 2f, miniCenterX, qm), playerMiniCenterX, pm)
                                    val cy = lerpF(lerpF(size.height / 2f, miniCenterY, qm), playerMiniCenterY, pm)
                                    translationX = cx - size.width / 2f
                                    translationY = cy - size.height / 2f
                                }
                                .zIndex(10f), side, 0.dp,
                                { maxOf(queueMorphP(), coverPlayerMorph()) },
                                {
                                    val qm = queueMorphP()
                                    lerpF(lerpF(1f, miniScale, qm), playerMiniScale, coverPlayerMorph())
                                })
                            controls(Modifier.fillMaxWidth().weight(1f).graphicsLayer {
                                val p = queueProgress()
                                alpha = elementsAlpha() * (1f - p)
                                translationY = if (p == 1f) 10000f else 0f
                            }.padding(horizontal = 24.dp).padding(top = 12.dp, bottom = 20.dp))
                        }
                        // Та же картинка, но нарисованная как в мини-плеере (маленькая ступень
                        // Coil, размер 48 dp без масштаба слоя): в конце морфа плавно сменяет
                        // большую картинку, сжатую слоем, — иначе в последнем кадре резко
                        // менялась сама выборка изображения. Едет за тем же центром, что и морф.
                        Box(Modifier.size(48.dp).align(Alignment.TopStart).zIndex(11f).graphicsLayer {
                            val qm = queueMorphP()
                            val pm = coverPlayerMorph()
                            val cx = lerpF(lerpF(screenWPx / 2f, miniCenterX, qm), playerMiniCenterX, pm)
                            val cy = lerpF(lerpF(coverBoxHPx / 2f, miniCenterY, qm), playerMiniCenterY, pm)
                            translationX = cx - size.width / 2f
                            translationY = cy - size.height / 2f
                            alpha = smoothSegment(pm, 0.8f, 1f)
                            // подмена точно повторяет morph-обложку по размеру и скруглению,
                            // иначе в кадрах подмены видны две обложки разных размеров
                            val sc = lerpF(lerpF(1f, miniScale, qm), playerMiniScale, pm)
                            val pageScale = lerpF(coverPlayScale, 1f, maxOf(qm, pm))
                            val overlayScale = (coverBoxHPx * sc * pageScale / size.width.coerceAtLeast(1f)).coerceAtLeast(0.01f)
                            scaleX = overlayScale; scaleY = overlayScale
                            val radiusLocal = lerpF(narrowBigRadiusPx, narrowMiniRadiusPx, maxOf(qm, pm)) / overlayScale
                            shape = RoundedCornerShape(CornerSize(radiusLocal))
                            clip = true
                        }) {
                            Cover(song.coverArt, Modifier.fillMaxSize(), size = 150, shape = MaterialTheme.shapes.small, vinylSeed = "mf-${song.id}",
                                animatedKey = AppState.albumKey(song.albumArtistName, song.album), animatedTrackId = song.id)
                        }
                    }
                }
            }
            if (!wide && queueShown) {
                val playerScreenHeightPx = screenHPx
                // панель «Далее» — внутри того же окна: при закрытии плеера сжимается
                // в карточку мини-плеера вместе с ним (элементы при этом исчезают)
                PhoneQueue(
                    queueP, queueProgress, { queueDragP = it }, frozen = queueMoving,
                    playerProgress = playerProgress,
                    setPlayerDragProgress = setPlayerDragProgress,
                    snapPlayerProgress = snapPlayerProgress,
                    animatePlayerProgress = animatePlayerProgress,
                    playerScreenHeightPx = playerScreenHeightPx,
                    windowAlpha = { elementsAlpha() },
                ) { showQueue = false }
            }
            // Элементы мини-плеера поверх окна в конце сворачивания (при открытии наоборот гаснут):
            // проявляются ещё во время анимации, полоска прогресса выезжает снизу и показывает
            // текущее положение трека — к концу анимации это уже настоящий мини-плеер без стыка.
            if (playerProgress() < 0.4f) {
                val miniPos = smoothPosition()
                val miniStripSlidePx = cardHPx
                Box(Modifier.align(Alignment.TopStart)
                    .offset { IntOffset((overlayCardCxPx - cardWPx / 2f).toInt(), (overlayCardCyPx - cardHPx / 2f).toInt()) }
                    .size(with(sheetDensity) { cardWPx.toDp() }, with(sheetDensity) { cardHPx.toDp() })
                    .graphicsLayer { alpha = 1f - smoothSegment(playerProgress(), 0f, 0.4f) }
                    .clip(MaterialTheme.shapes.large)
                    .zIndex(-1f)) {
                    MaterialTheme(colorScheme = coverAccentScheme(song.coverArt)) {
                        androidx.compose.runtime.CompositionLocalProvider(
                            androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface
                        ) {
                            Box {
                                val miniVisAppear = 1f - smoothSegment(playerProgress(), 0f, 0.4f)
                                AudioVisualizer(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary),
                                    Modifier.matchParentSize().padding(bottom = 2.dp).graphicsLayer {
                                        translationY = (1f - miniVisAppear) * miniStripSlidePx
                                        scaleY = miniVisAppear.coerceAtLeast(0.01f)
                                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                                    }, alpha = 0.35f * miniVisAppear, sharedKey = "mini")
                                Column {
                                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        // место обложки: сама обложка прилетает морфирующейся рядом выше
                                        Spacer(Modifier.size(48.dp))
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                            Text(song.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary)
                                        }
                                        TipIconButton(t("previous"), { PlayerController.previous() }) { Icon(Icons.Rounded.SkipPrevious, t("previous")) }
                                        IconButton(onClick = { PlayerController.toggle() }) {
                                            if (st.buffering) CircularProgressIndicator(Modifier.size(30.dp), strokeWidth = 2.5.dp)
                                            else PlayPauseIcon(st.playing, Modifier.size(30.dp))
                                        }
                                        TipIconButton(t("next"), { PlayerController.next() }) { Icon(Icons.Rounded.SkipNext, t("next")) }
                                    }
                                    // полоска прогресса выезжает снизу (в пределах клипа карточки)
                                    LinearProgressIndicator(progress = { if (st.durationMs > 0) (miniPos.value.toFloat() / st.durationMs).coerceIn(0f, 1f) else 0f },
                                        Modifier.fillMaxWidth().height(2.dp).graphicsLayer {
                                            translationY = smoothSegment(playerProgress(), 0f, 0.4f) * miniStripSlidePx
                                        }, drawStopIndicator = {})
                                }
                            }
                        }
                    }
                }
            }
            }
        }
        }
    }
    if (showSleep) SleepDialog { showSleep = false }
}

/** Дорожка и время: отдельная функция, чтобы шаг позиции пересобирал только их, а не весь плеер. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekSection(waveColors: List<Color>, frozen: Boolean = false) {
    val st by PlayerController.state.collectAsState()
    var dragging by remember { mutableStateOf(false) }
    var dragPos by remember { mutableFloatStateOf(0f) }
    val dur = st.durationMs.coerceAtLeast(1)
    val pos by smoothPosition(frozen)
    val progress = if (dragging) dragPos else (pos.toFloat() / dur).coerceIn(0f, 1f)
    val sliderColors = SliderDefaults.colors(inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
    // zIndex: спектр выше дорожки и проходит за кнопками
    Box(Modifier.fillMaxWidth().zIndex(-1f)) {
        val room = with(LocalDensity.current) { 96.dp.roundToPx() }
        // под ползунком: нажатия и перетаскивание остаются у Slider
        AudioVisualizer(waveColors, Modifier.matchParentSize().layout { measurable, constraints ->
            // область спектра выше родителя: её низ на верхнем краю дорожки (толщина 4 dp)
            val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, room))
            layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, constraints.maxHeight / 2 - 2.dp.roundToPx() - placeable.height) }
        }, active = !frozen)
        Slider(
            value = progress,
            onValueChange = { dragging = true; dragPos = it },
            onValueChangeFinished = { PlayerController.seekTo((dragPos * dur).toLong()); dragging = false },
            colors = sliderColors,
            // тонкая дорожка: на толстой волна выглядит как нарост
            track = { state ->
                SliderDefaults.Track(state, Modifier.height(4.dp), colors = sliderColors, drawStopIndicator = null, thumbTrackGapSize = 4.dp)
            },
        )
    }
    Row(Modifier.fillMaxWidth()) {
        Text(fmtTime(if (dragging) (dragPos * dur).toLong() else pos), style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.weight(1f))
        Text(fmtTime(st.durationMs), style = MaterialTheme.typography.labelMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerControls(modifier: Modifier, stretch: Boolean, onQueue: () -> Unit, onSleep: () -> Unit,
                           waveColors: List<Color>, queueFrozen: Boolean = false, titleAlpha: () -> Float = { 1f }) {
    val st by PlayerController.state.collectAsState()
    val song = st.current ?: return
    var menu by remember { mutableStateOf(false) }
    // ряд кнопок плеера зафиксирован, а название с исполнителем плавают по центру своего места:
    // место под названием всегда одинаково (две строки), иначе при смене трека кнопки уезжали —
    // на телефоне равномерно расставленные блоки разъезжались, на ПК всё ниже названия сдвигалось
    val density = LocalDensity.current
    fun lineHeightOf(style: androidx.compose.ui.text.TextStyle, fallback: Float) =
        if (style.lineHeight != TextUnit.Unspecified) style.lineHeight else style.fontSize * fallback
    val titleZone = with(density) {
        (lineHeightOf(MaterialTheme.typography.headlineSmall, 1.4f).value * 2 + 6.dp.toSp().value +
            lineHeightOf(MaterialTheme.typography.titleMedium, 1.5f).value).sp.toDp()
    }
    // у строки таймера сна место тоже всегда есть, иначе её появление сдвигало нижний ряд
    val sleepZone = with(density) { (lineHeightOf(MaterialTheme.typography.labelMedium, 1.4f).value + 6.dp.toSp().value).sp.toDp() }
    // название и исполнитель по центру, под ними кнопки, ниже — дорожка, внизу — ряд действий
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (stretch) Arrangement.SpaceEvenly else Arrangement.Top) {
        Box(Modifier.fillMaxWidth().height(titleZone).graphicsLayer { alpha = titleAlpha() }, contentAlignment = Alignment.Center) {
        AnimatedContent(song, Modifier.fillMaxWidth(), contentAlignment = Alignment.Center, transitionSpec = {
            if (AppState.snapTransitions) EnterTransition.None togetherWith ExitTransition.None else fadeIn(tween(220)) togetherWith fadeOut(tween(160))
        }, contentKey = { it.id }) { s ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // такая же ширина слева, как у сердечка справа: название стоит по центру экрана
                Spacer(Modifier.size(48.dp))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(s.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    ArtistLine(s.artistList)
                }
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { StarButton(s, 28.dp) }
            }
        }
        }
        if (!stretch) Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            ToggleButton(st.repeat != RepeatMode.OFF, if (st.repeat == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                t("repeat")) { PlayerController.cycleRepeat() }
            IconButton(onClick = { PlayerController.previous() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, t("back"), Modifier.size(36.dp)) }
            FilledIconButton(onClick = { PlayerController.toggle() }, Modifier.size(80.dp), shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary)) {
                AnimatedContent(st.playing, transitionSpec = { (fadeIn(tween(150)) + scaleIn(tween(150), 0.7f)) togetherWith fadeOut(tween(100)) }) { playing ->
                    PlayPauseIcon(playing, Modifier.size(44.dp))
                }
            }
            IconButton(onClick = { PlayerController.next() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, t("up_next"), Modifier.size(36.dp)) }
            ToggleButton(st.shuffled, Icons.Rounded.Shuffle, t("shuffle")) { PlayerController.toggleShuffle() }
        }
        if (!stretch) Spacer(Modifier.height(16.dp))
        Column { SeekSection(waveColors, frozen = queueFrozen) }
        Box(Modifier.fillMaxWidth().height(sleepZone), contentAlignment = Alignment.Center) { SleepStatus(st.sleep) }
        if (!stretch) Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            ToggleButton(st.sleep.active, Icons.Rounded.Bedtime, t("sleep_timer"), onSleep)
            TipIconButton(t("queue"), onQueue) { Icon(Icons.Rounded.QueueMusic, t("queue")) }
            TipIconButton(t("more"), { menu = true }) { Icon(Icons.Rounded.MoreHoriz, t("more")) }
        }
    }
    if (menu) PlayerMenu(song) { menu = false }
}

/**
 * Сколько осталось до сна. Отдельная функция: раз в секунду пересобирается только эта строка, и только пока
 * таймер стоит и плеер открыт (раньше время обновлялось лишь на паузе и смене трека).
 */
@Composable
private fun SleepStatus(sleep: ru.libra.music.player.SleepTimer) {
    val end = sleep.endsAt
    var now by remember { mutableStateOf(Platform.nowMs()) }
    LaunchedEffect(end) {
        if (end == null) return@LaunchedEffect
        while (true) {
            now = Platform.nowMs()
            // до ближайшей смены секунды в отсчёте
            delay(((end - now) % 1000L).let { if (it <= 0) 1000L else it })
        }
    }
    val status = when {
        end != null -> t("sleep_in_x", fmtTime((end - now).coerceAtLeast(0)))
        sleep.endOfTrack -> t("stop_after_this_track")
        else -> return
    }
    Text(status, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
}

/** Меню «⋯» сгруппированные карточки действий в нижней панели. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerMenu(song: ru.libra.music.data.Song, onClose: () -> Unit) {
    val st by PlayerController.state.collectAsState()
    var addTo by remember { mutableStateOf(false) }
    var saveQueue by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (deleting) DeleteDialog("«${song.title}»", { deleting = false; onClose() }) { AppState.deleteSong(song) }
    // сразу целиком и с отступом от края окна: иначе нижние пункты оказываются за экраном
    ModalBottomSheet(onDismissRequest = onClose, Modifier.padding(bottom = 16.dp), rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = MaterialTheme.shapes.extraLarge, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MenuGroup {
                MenuLine(Icons.AutoMirrored.Rounded.PlaylistAdd, t("add_to_playlist_2")) { addTo = true }
                MenuLine(Icons.Rounded.Save, t("save_queue_as_playlist")) { saveQueue = true }
                MenuLine(Icons.Rounded.ClearAll, t("clear_queue")) { PlayerController.clearQueue(); onClose() }
            }
            MenuGroup {
                if (song.albumId.isNotEmpty()) MenuLine(Icons.Rounded.Album, t("go_to_album")) { onClose(); AppState.open(Screen.AlbumPage(song.albumId)) }
                song.artistList.filter { it.id.isNotEmpty() }.let { arts ->
                    arts.forEach { a ->
                        MenuLine(Icons.Rounded.Person, if (arts.size == 1) t("go_to_artist") else t("artist_x", a.name)) {
                            onClose(); AppState.open(Screen.ArtistPage(a.id))
                        }
                    }
                }
                song.albumArtists.firstOrNull()?.takeIf { it.id.isNotEmpty() && song.artistList.none { a -> a.id == it.id } }?.let { aa ->
                    MenuLine(Icons.Rounded.PersonOutline, t("go_to_album_artist")) { onClose(); AppState.open(Screen.ArtistPage(aa.id)) }
                }
            }
            MenuGroup {
                MenuLine(Icons.Rounded.Edit, t("tag_editor")) { onClose(); TagEditorState.openTrack(song) }
            }
            MenuGroup {
                if (canShareFiles) MenuLine(Icons.Rounded.Share, t("share_file")) { onClose(); AppState.launch { shareSong(it, song) } }
                MenuLine(Icons.Rounded.Download, t("download")) {
                    onClose(); AppState.api?.let { downloadUrl(it.trackFileUrl(song.id), "${song.artistLine} - ${song.title}.${song.suffix}") }
                }
            }
            MenuGroup {
                MenuLine(Icons.Rounded.Delete, t("delete")) { deleting = true }
            }
        }
    }
    if (addTo) AddToPlaylistDialog(listOf(song.id)) { addTo = false; onClose() }
    if (saveQueue) SavePlaylistDialog(st.queue.map { it.song.id }) { saveQueue = false; onClose() }
}

@Composable
private fun MenuGroup(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh), content = content)
}

@Composable
private fun MenuLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp))
        Spacer(Modifier.width(18.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun AddToPlaylistDialog(songIds: List<String>, onClose: () -> Unit) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("add_to_playlist_2")) },
        text = {
            Column {
                AppState.playlists.forEach { p ->
                    TextButton(enabled = !AppState.collections.playlists.busy(p.id), onClick = {
                        AppState.collections.add(p, songIds)
                        onClose()
                    }) { Text(p.name) }
                }
                OutlinedTextField(newName, { newName = it }, Modifier.fillMaxWidth(), label = { Text(t("new_playlist")) }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = newName.isNotBlank(), onClick = {
                AppState.collections.create(newName.trim(), songIds)
                onClose()
            }) { Text(t("create")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("cancel")) } },
    )
}

@Composable
private fun SavePlaylistDialog(songIds: List<String>, onClose: () -> Unit) {
    var name by remember { mutableStateOf(t("queue")) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("save_queue")) },
        text = { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(t("playlist_name")) }, singleLine = true) },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                AppState.collections.create(name.trim(), songIds)
                onClose()
            }) { Text(t("save")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("cancel")) } },
    )
}

/**
 * Очередь. За обложку: потянуть вверх/вниз — переставить трек,
 * влево/вправо — убрать из очереди (строка уезжает и исчезает).
 */
@Composable
private fun QueueList(modifier: Modifier, frozen: Boolean = false) {
    val st by PlayerController.state.collectAsState()
    val list = rememberLazyListState(initialFirstVisibleItemIndex = st.index.coerceAtLeast(0))
    var dragKey by remember { mutableStateOf<Long?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var swipeKey by remember { mutableStateOf<Long?>(null) }
    var swipeX by remember { mutableFloatStateOf(0f) }
    LazyColumn(modifier.fillMaxWidth(), state = list, userScrollEnabled = !frozen, contentPadding = PaddingValues(horizontal = 8.dp)) {
        itemsIndexed(st.queue, key = { _, entry -> entry.key }) { i, entry ->
            val key = entry.key
            val dragging = dragKey == key
            var rowH by remember { mutableFloatStateOf(1f) }
            var rowW by remember { mutableFloatStateOf(1f) }
            val offX = if (swipeKey == key) swipeX else 0f
            Row(
                Modifier
                    .then(if (dragging || frozen) Modifier.zIndex(if (dragging) 1f else 0f) else Modifier.animateItem())
                    .onSizeChanged { rowH = it.height.toFloat(); rowW = it.width.toFloat() }
                    // подсветка текущего трека — на всю строку, вместе с ручкой
                    .clip(MaterialTheme.shapes.small)
                    .background(if (i == st.index) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .clickable { PlayerController.jumpTo(PlayerController.state.value.queue.indexOfFirst { it.key == key }) }
                    .graphicsLayer {
                        translationY = if (dragging) dragY else 0f
                        translationX = offX
                        alpha = 1f - (kotlin.math.abs(offX) / rowW).coerceIn(0f, 0.8f)
                        shadowElevation = if (dragging) 12f else 0f
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // на время движения панели жесты строк отключены: список едет как одна картинка
                val gesture = if (frozen) Modifier else Modifier.pointerInput(key) {
                    var axis = 0 // 0 — ещё не ясно, 1 — вертикально (перестановка), 2 — горизонтально (удаление)
                    detectDragGestures(
                        onDragStart = { axis = 0 },
                        onDragEnd = {
                            if (axis == 2 && kotlin.math.abs(swipeX) > rowW * 0.35f) {
                                val idx = PlayerController.state.value.queue.indexOfFirst { it.key == key }
                                PlayerController.removeAt(idx)
                            }
                            dragKey = null; dragY = 0f; swipeKey = null; swipeX = 0f
                        },
                        onDragCancel = { dragKey = null; dragY = 0f; swipeKey = null; swipeX = 0f },
                    ) { change, delta ->
                        change.consume()
                        if (axis == 0) axis = if (kotlin.math.abs(delta.y) >= kotlin.math.abs(delta.x)) 1 else 2
                        // Между событиями жеста список может ещё не успеть перерисоваться.
                        val latest = PlayerController.state.value
                        val cur = latest.queue.indexOfFirst { it.key == key }
                        if (cur < 0) return@detectDragGestures
                        if (axis == 1) {
                            dragKey = key
                            dragY += delta.y
                            // прошли полстроки — меняемся местами с соседом
                            if (dragY > rowH / 2 && cur < latest.queue.lastIndex) {
                                PlayerController.move(cur, cur + 1)
                                dragY -= rowH
                            } else if (dragY < -rowH / 2 && cur > 0) {
                                PlayerController.move(cur, cur - 1)
                                dragY += rowH
                            }
                        } else if (cur != latest.index) {
                            swipeKey = key
                            swipeX += delta.x
                        }
                    }
                }
                SongRow(entry.song, onClick = {}, clickable = false, highlightCurrent = false, coverModifier = gesture, coverBadge = i + 1, trailing = {
                    Box(gesture.size(40.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.DragHandle, t("drag"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                })
            }
        }
    }
}

@Composable
private fun SleepDialog(onDismiss: () -> Unit) {
    val st by PlayerController.state.collectAsState()
    var minutes by remember { mutableFloatStateOf(30f) }
    var endOfTrack by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("sleep_timer")) },
        text = {
            Column {
                Text(if (endOfTrack) t("at_the_end_of_the_current_track") else t("in_x_min", minutes.toInt()),
                    style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(12.dp))
                Slider(minutes, { minutes = it; endOfTrack = false }, valueRange = 5f..180f, steps = 34, enabled = !endOfTrack)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t("at_end_of_track"), Modifier.weight(1f))
                    Switch(endOfTrack, { endOfTrack = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (endOfTrack) PlayerController.setSleep(null, endOfTrack = true) else PlayerController.setSleep(minutes.toInt())
                onDismiss()
            }) { Text(t("start")) }
        },
        dismissButton = {
            Row {
                // «Выключить» — только когда таймер уже стоит
                if (st.sleep.active) TextButton(onClick = { PlayerController.setSleep(null); onDismiss() }) { Text(t("turn_off")) }
                TextButton(onClick = onDismiss) { Text(t("close")) }
            }
        },
    )
}


/** Кнопка-переключатель: включена — подложка и основной цвет, выключена — заметно тусклая. */
@Composable
private fun ToggleButton(active: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    TipIconButton(
        label, onClick,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
            contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
        ),
    ) { Icon(icon, label) }
}

/**
 * Плавная позиция для ползунка: плеер сообщает позицию раз в 0,5 с, а между отчётами
 * она досчитывается по часам кадров — полоса движется непрерывно и на коротких треках.
 */
@Composable
private fun PlayPauseIcon(playing: Boolean, modifier: Modifier) {
    AnimatedContent(playing, transitionSpec = {
        (scaleIn(spring(0.6f, 700f), initialScale = 0.6f) + fadeIn(tween(90))) togetherWith (scaleOut(tween(90), targetScale = 0.6f) + fadeOut(tween(90)))
    }) { on ->
        Icon(if (on) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, t("pause_play"), modifier)
    }
}

@Composable
private fun smoothPosition(frozen: Boolean = false): State<Long> {
    val st by PlayerController.state.collectAsState()
    val shown = remember { mutableStateOf(PlayerController.position.value) }
    // отчёт плеера заметно разошёлся с расчётом (перемотка, новый трек, буферизация) — встать на него
    LaunchedEffect(Unit) {
        PlayerController.position.collect { if (kotlin.math.abs(it - shown.value) > 700) shown.value = it }
    }
    LaunchedEffect(st.playing, st.buffering, st.current?.id, frozen) {
        // заморожено (очередь открыта поверх узкого плеера): покадровый цикл не крутим,
        // позицию при этом продолжает поправлять сборщик отчётов движка выше
        if (!st.playing || st.buffering || frozen) return@LaunchedEffect
        var last = withFrameMillis { it }
        while (true) {
            // на телефоне реже: обновление каждый кадр заставляет браузер без остановки перерисовывать весь экран.
            if (AppState.narrow) delay(NARROW_POSITION_MS)
            val now = withFrameMillis { it }
            val limit = st.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
            shown.value = (shown.value + (now - last)).coerceAtMost(limit)
            last = now
        }
    }
    return shown
}

/** Имя исполнителя-ссылка: при наведении — подчёркивание и мягкая подложка-«пилюля», без серого прямоугольника. */
/**
 * Исполнители в одну строку: сколько влезает — ссылками, дальше «…» (остальные — в меню «⋯»).
 * Строка по центру; один очень длинный исполнитель обрезается сам.
 */
@Composable
private fun ArtistLine(artists: List<ru.libra.music.data.ArtistRef>) {
    val sep = MaterialTheme.colorScheme.onSurfaceVariant
    Layout(content = {
        artists.forEachIndexed { i, a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                ArtistLink(a.name, a.id)
                if (i < artists.lastIndex) {
                    val sepText = if (i == artists.lastIndex - 1) " & " else ", "
                    Text(sepText, style = MaterialTheme.typography.titleMedium, color = sep)
                }
            }
        }
        Text("…", Modifier.padding(horizontal = 2.dp), style = MaterialTheme.typography.titleMedium, color = sep)
    }) { measurables, constraints ->
        val max = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0)
        val items = measurables.dropLast(1).map { it.measure(loose) }
        val more = measurables.last().measure(loose)
        val total = items.sumOf { it.width }
        var shown = items.size
        var useMore = false
        if (total > max) {
            useMore = true
            var w = more.width
            shown = 0
            while (shown < items.size && w + items[shown].width <= max) { w += items[shown].width; shown++ }
            if (shown == 0) { shown = 1; useMore = false }  // первый не влез даже один — он обрезан сам
        }
        val used = items.take(shown).sumOf { it.width } + if (useMore) more.width else 0
        val height = (items.take(shown).maxOfOrNull { it.height } ?: 0).coerceAtLeast(more.height)
        // своей ширины: колонка плеера ставит строку по центру
        layout(used.coerceIn(constraints.minWidth, max), height) {
            var x = 0
            items.take(shown).forEach { p -> p.placeRelative(x, (height - p.height) / 2); x += p.width }
            if (useMore) more.placeRelative(x, (height - more.height) / 2)
        }
    }
}

@Composable
private fun ArtistLink(name: String, id: String) {
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val bg by animateColorAsState(if (hovered) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent, tween(180))
    Text(name,
        Modifier
            .drawBehind {
                // симметричная «пилюля» при наведении без сдвига текста, чтобы запятые стояли вплотную к имени
                if (bg.alpha > 0f) {
                    val padX = 4.dp.toPx()
                    val r = 8.dp.toPx()
                    drawRoundRect(
                        color = bg,
                        topLeft = androidx.compose.ui.geometry.Offset(-padX, 0f),
                        size = androidx.compose.ui.geometry.Size(size.width + padX * 2, size.height),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
                    )
                }
            }
            .hoverable(src)
            .clickable(src, indication = null, enabled = id.isNotEmpty()) { AppState.open(Screen.ArtistPage(id)) }
            .padding(vertical = 1.dp),
        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1,
        overflow = TextOverflow.Ellipsis, textDecoration = if (hovered) TextDecoration.Underline else null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhoneQueue(
    queueP: Animatable<Float, AnimationVector1D>,
    progress: () -> Float,
    setDragProgress: (Float?) -> Unit,
    frozen: Boolean = false,
    playerProgress: () -> Float = { 1f },
    setPlayerDragProgress: (Float?) -> Unit = {},
    snapPlayerProgress: suspend (Float) -> Unit = {},
    animatePlayerProgress: suspend (Float, Float) -> Unit = { _, _ -> },
    playerScreenHeightPx: Float = 1f,
    windowAlpha: () -> Float = { 1f },
    onClose: () -> Unit,
) {
    val st by PlayerController.state.collectAsState()
    val song = st.current ?: return
    val scope = rememberCoroutineScope()
    // Панель ведёт ОДНО значение queueP (как шторка в Oto): палец двигает его же,
    // а не отдельный сдвиг поверх анимации. Два сдвига суммой давали прыжок вверх
    // при отпускании: анимация закрытия ещё не началась (подготовка кадра), а сдвиг
    // пальца уже гас сам по себе — панель уезжала к шапке и только потом вниз.
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragStartP by remember { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        // сверху мини-плеер; нажатие — обратно к большому плееру
        Row(Modifier.fillMaxWidth().graphicsLayer { alpha = progress() * windowAlpha() }
            .pointerInput(Unit) {
                val velocity = VelocityTracker()
                var startP = 1f
                var netY = 0f
                detectVerticalDragGestures(
                    onDragStart = {
                        velocity.resetTracking()
                        netY = 0f
                        startP = playerProgress()
                        setPlayerDragProgress(startP)
                    },
                    onDragCancel = {
                        val vel = (-velocity.calculateVelocity().y / playerScreenHeightPx.coerceAtLeast(1f)).coerceIn(-3f, 3f)
                        scope.launch {
                            val rel = playerProgress()
                            snapPlayerProgress(rel); setPlayerDragProgress(null); animatePlayerProgress(1f, vel)
                        }
                    },
                    onDragEnd = {
                        val velYpx = velocity.calculateVelocity().y
                        val velDownDp = velYpx / density
                        val pVel = (-velYpx / playerScreenHeightPx.coerceAtLeast(1f)).coerceIn(-3f, 3f)
                        val releasedP = playerProgress()
                        val travelled = (startP - releasedP).coerceIn(0f, 1f)
                        scope.launch {
                            snapPlayerProgress(releasedP); setPlayerDragProgress(null)
                            if (flingOrFraction(velDownDp, travelled)) {
                                AppState.playerReleaseVelocity = pVel; AppState.back()
                            } else animatePlayerProgress(1f, pVel)
                        }
                    },
                ) { change, amount ->
                    change.consume()
                    velocity.addPosition(change.uptimeMillis, change.position)
                    netY += amount
                    setPlayerDragProgress((startP - netY / playerScreenHeightPx.coerceAtLeast(1f)).coerceIn(0f, 1f))
                }
            }
            .clickable(onClick = onClose)
            .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // Своей маленькой обложки в шапке нет: здесь та же обложка плеера,
            // свёрнутая движением (см. PlayerControls/coverBlock в узкой раскладке).
            Spacer(Modifier.size(48.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).graphicsLayer { alpha = (2f * progress() - 1f).coerceIn(0f, 1f) }) {
                Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artistLine, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { PlayerController.previous() }) { Icon(Icons.Rounded.SkipPrevious, t("back")) }
            IconButton(onClick = { PlayerController.toggle() }) {
                if (st.buffering) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
                else PlayPauseIcon(st.playing, Modifier.size(28.dp))
            }
            IconButton(onClick = { PlayerController.next() }) { Icon(Icons.Rounded.SkipNext, t("up_next")) }
        }
        // панель «Далее» выезжает снизу; потянуть за верх вниз — закрыть
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val h = constraints.maxHeight.toFloat()
            // Слой — снаружи: он двигает панель вместе с фоном и клипом как готовую текстуру.
            // Наоборот (слой внутри) фон оставался бы на месте, а содержимое уезжало вниз —
            // получалась чёрная полоса фона над уехавшим содержимым до конца анимации.
            Column(Modifier.fillMaxSize()
                .graphicsLayer {
                    translationY = (1f - progress()) * h
                    // при обычном открытии/закрытии очереди окно неподвижно и прозрачность
                    // постоянна — слой просто едет; гаснет панель лишь при сворачивании окна
                    alpha = windowAlpha()
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().pointerInput(Unit) {
                    val velocity = VelocityTracker()
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragging = true
                            velocity.resetTracking()
                            dragOffset = 0f
                            dragStartP = progress()
                            setDragProgress(progress())
                        },
                        // отпустили ниже порога — панель от текущего места возвращается вверх;
                        // выше порога — закрытие продолжает движение вниз от места пальца
                        // (effect в NowPlayingScreen анимирует queueP дальше к нулю)
                        onDragEnd = {
                            dragging = false
                            val releasedP = progress()
                            val velDownDp = velocity.calculateVelocity().y / density
                            if (flingOrFraction(velDownDp, dragOffset / h.coerceAtLeast(1f))) {
                                // сначала переносим текущее место пальца в Animatable тем же
                                // значением (без скачка), потом закрытие анимирует дальше к нулю
                                scope.launch { queueP.snapTo(releasedP); setDragProgress(null); onClose() }
                            } else {
                                scope.launch { queueP.snapTo(releasedP); setDragProgress(null); queueP.animateTo(1f, tween((180f * (1f - releasedP)).toInt().coerceIn(50, 180), easing = FastOutSlowInEasing)) }
                            }
                            dragOffset = 0f
                        },
                        onDragCancel = {
                            dragging = false
                            val releasedP = progress()
                            dragOffset = 0f
                            scope.launch { queueP.snapTo(releasedP); setDragProgress(null); queueP.animateTo(1f, tween((180f * (1f - releasedP)).toInt().coerceIn(50, 180), easing = FastOutSlowInEasing)) }
                        },
                    ) { change, amount ->
                        change.consume()
                        velocity.addPosition(change.uptimeMillis, change.position)
                        dragOffset = (dragOffset + amount).coerceAtLeast(0f)
                        // Синхронно в этом же кадре — панель не отстаёт от пальца.
                        if (h > 0f) setDragProgress((dragStartP - dragOffset / h).coerceIn(0f, 1f))
                    }
                }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.padding(top = 10.dp).size(32.dp, 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)))
                    Text(t("up_next_2"), Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.headlineSmall)
                }
                QueueList(Modifier.fillMaxWidth().weight(1f), frozen = frozen || dragging)
            }
        }
    }
}

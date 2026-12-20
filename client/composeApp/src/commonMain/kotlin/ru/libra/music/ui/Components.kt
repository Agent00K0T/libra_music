package ru.libra.music.ui

import ru.libra.music.t
import androidx.compose.ui.composed
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import io.ktor.client.statement.readRawBytes
import io.ktor.client.request.get
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.animation.core.spring
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.ScaleFactor
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HeartBroken
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import ru.libra.music.data.Album
import ru.libra.music.data.Artist
import ru.libra.music.data.Playlist
import ru.libra.music.data.Song
import ru.libra.music.player.PlayerController

@Composable
fun Cover(
    coverArt: String,
    modifier: Modifier = Modifier,
    size: Int = 400,
    shape: Shape = MaterialTheme.shapes.medium,
    /** Цвет пластинки-заглушки. По умолчанию у каждого трека свой, но всегда один и тот же. */
    vinylSeed: String = coverArt,
    /** Срочная обложка плеера: сначала маленькая ступень, поверх полная; пока грузится — заглушка, не чужая обложка. */
    urgent: Boolean = false,
    /** Ключ альбома для показа первого кадра анимированной обложки, если она есть. */
    animatedKey: String? = null,
    /** Идентификатор трека для приоритетной личной анимированной обложки. */
    animatedTrackId: String? = null,
) = CoverBox(modifier, size, shape, { VinylPlaceholder(vinylSeed, Modifier.fillMaxSize()) }, urgent) { px ->
    if (AppState.extendedDecorActive && animatedTrackId != null && animatedTrackId in AppState.animatedTracks) {
        AppState.api?.animatedTrackPosterUrl(animatedTrackId, px)
    } else if (AppState.extendedDecorActive && animatedKey != null && animatedKey in AppState.animatedAlbums) {
        AppState.api?.animatedPosterUrl(animatedKey, px)
    } else if (coverArt.isEmpty()) null
    else AppState.api?.coverUrl(coverArt, px)
}

/**
 * Своя заглушка вместо синей пластинки Navidrome: диск с цветной наклейкой.
 * Цвета наклейки и фона следуют текущей теме приложения.
 */
@Composable
fun VinylPlaceholder(seed: String, modifier: Modifier = Modifier) {
    val label = MaterialTheme.colorScheme.primary
    val back = MaterialTheme.colorScheme.primaryContainer
    Canvas(modifier.background(back)) {
        val c = Offset(size.width / 2, size.height / 2)
        val r = size.minDimension * 0.44f
        drawCircle(Color(0xFF121212), r, c)
        for (k in 1..5) drawCircle(Color.White.copy(alpha = 0.06f), r * (0.5f + k * 0.09f), c, style = Stroke(width = r * 0.012f))
        drawCircle(label, r * 0.38f, c)
        drawCircle(Color(0xFF121212), r * 0.06f, c)
    }
}

/** Картинка исполнителя: фото или обложка самого старого альбома; пока её нет — значок человека. */
@Composable
fun ArtistCover(
    artistId: String?,
    modifier: Modifier = Modifier,
    size: Int = 300,
    shape: Shape = CircleShape,
) = CoverBox(modifier, size, shape, {
    Icon(Icons.Rounded.Person, null, Modifier.fillMaxSize(0.4f), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
}) { px -> artistId?.takeIf { it.isNotEmpty() }?.let { AppState.api?.artistCoverUrl(it, px) } }

@Composable
private fun CoverBox(modifier: Modifier, size: Int, shape: Shape, placeholder: @Composable () -> Unit, urgent: Boolean = false, url: (Int) -> String?) {
    // ступень размера подбираем под элемент на экране в пикселях, иначе картинку сильно ужимает или растягивает
    BoxWithConstraints(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        val px = with(LocalDensity.current) { maxOf(maxWidth, maxHeight).toPx() }
        val want = coverRequestSize(px, size)
        val link = url(want)
        // заглушка только если картинки точно нет: на время загрузки она мелькала бы у каждого трека
        var failed by remember(link) { mutableStateOf(false) }
        if (link == null || failed) placeholder()
        link?.let {
            // Size.ORIGINAL: загрузчик не ужимает сам, размер уже подобран сервером; уменьшает отрисовка с High
            val request = ImageRequest.Builder(LocalPlatformContext.current).data(it).size(coil3.size.Size.ORIGINAL).build()
            if (urgent) {
                // Срочная (плеер): пока полная картинка грузится, видна маленькая ступень или заглушка,
                // но не предыдущая чужая обложка (key по ссылке сбрасывает загрузчик на новую картинку).
                // Догрузившаяся полная картинка проявляется через размытие поверх маленькой ступени
                var loaded by remember(link) { mutableStateOf(false) }
                // заглушка — только при долгой загрузке: из кэша картинка приходит раньше паузы,
                // и винил на каждом переключении не мелькает
                var showPlaceholder by remember(link) { mutableStateOf(false) }
                LaunchedEffect(link) { delay(250); if (!loaded) showPlaceholder = true }
                val blurIn = remember(link) { Animatable(0f) }
                val blurInScope = rememberCoroutineScope()
                val loadStartedAt = remember(link) { ru.libra.music.Platform.nowMs() }
                val blurMaxPx = with(LocalDensity.current) { 14.dp.toPx() }
                if (!loaded && showPlaceholder) placeholder()
                val smallWant = COVER_SIZES.getOrNull(COVER_SIZES.indexOf(want) - 1) ?: want
                val smallLink = url(smallWant)
                if (smallLink != null && smallLink != link) {
                    key(smallLink) {
                        AsyncImage(model = ImageRequest.Builder(LocalPlatformContext.current).data(smallLink).size(coil3.size.Size.ORIGINAL).build(), contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(), filterQuality = FilterQuality.High)
                    }
                }
                key(link) {
                    AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            val p = blurIn.value.coerceIn(0f, 1f)
                            alpha = p
                            val blur = (1f - p) * blurMaxPx
                            if (blur > 0.5f) renderEffect = BlurEffect(blur, blur, TileMode.Decal)
                        }, filterQuality = FilterQuality.High, onSuccess = {
                            loaded = true
                            // из кэша (быстро) — сразу резко, после сетевой загрузки — проявление через размытие
                            val slow = ru.libra.music.Platform.nowMs() - loadStartedAt > 80
                            blurInScope.launch {
                                if (slow) blurIn.animateTo(1f, tween(300, easing = FastOutSlowInEasing)) else blurIn.snapTo(1f)
                            }
                        }, onError = { failed = true })
                }
            } else {
                AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(), filterQuality = FilterQuality.High, onError = { failed = true })
            }
        }
    }
}

/** Ступени размеров обложек на сервере (те же, что SIZES в covers.py). */
private val COVER_SIZES = listOf(96, 192, 320, 512, 768, 1024, 1536)

/** Какую ступень просить под px на экране: не меньше элемента, чтобы не растягивать картинку. */
fun coverRequestSize(px: Float, fallback: Int): Int {
    val want = if (px.isFinite() && px > 0) px.toInt() else fallback
    return COVER_SIZES.firstOrNull { it >= want } ?: COVER_SIZES.last()
}

fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${sec.toString().padStart(2, '0')}" else "$m:${sec.toString().padStart(2, '0')}"
}

fun fmtMinutes(min: Double): String {
    val m = min.toInt()
    return if (m >= 60) t("x_h_x_min", m / 60, m % 60) else t("x_min", m)
}

/** Затемнение недоступной без сети обложки с «вырезанным» значком «!» — через него видно яркую обложку. */
@Composable
fun OfflineCoverScrim(shape: Shape, modifier: Modifier = Modifier) {
    Canvas(
        modifier.fillMaxSize().clip(shape).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        drawRect(Color.Black.copy(alpha = 0.58f))
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.28f
        val stroke = (size.minDimension * 0.065f).coerceAtLeast(2f)
        drawCircle(
            color = Color.Black,
            radius = r,
            center = Offset(cx, cy),
            style = Stroke(width = stroke),
            blendMode = BlendMode.Clear,
        )
        drawLine(
            color = Color.Black,
            start = Offset(cx, cy - r * 0.46f),
            end = Offset(cx, cy + r * 0.08f),
            strokeWidth = stroke * 1.15f,
            cap = StrokeCap.Round,
            blendMode = BlendMode.Clear,
        )
        drawCircle(
            color = Color.Black,
            radius = stroke * 0.65f,
            center = Offset(cx, cy + r * 0.44f),
            blendMode = BlendMode.Clear,
        )
    }
}

@Composable
fun SongRow(
    song: Song,
    onClick: () -> Unit,
    showCover: Boolean = true,
    index: Int? = null,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    clickable: Boolean = true,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    /** Очередь подсвечивает текущий трек сама, на всю строку, и вешает на обложку перетаскивание. */
    highlightCurrent: Boolean = true,
    coverModifier: Modifier = Modifier,
    /** Номер на обложке (очередь). */
    coverBadge: Int? = null,
    /** Что-то после меню: в очереди — ручка для перетаскивания. */
    trailing: (@Composable () -> Unit)? = null,
) {
    // только «этот ли трек играет»: при паузе и правке очереди строка не пересобирается
    val currentId = PlayerController.currentId.collectAsState()
    val current by remember(song.id) { derivedStateOf { currentId.value == song.id } }
    var menu by remember { mutableStateOf(false) }
    var menuPosition by remember { mutableStateOf(Offset.Zero) }
    // меню собирается только после первого открытия: закрытое в каждой строке списка — лишняя работа
    var menuUsed by remember { mutableStateOf(false) }
    val offlineBlocked = !AppState.online && !AppState.isSongCached(song.id)
    val rowClick = {
        if (offlineBlocked) AppState.say(t("track_is_not_downloaded_offline"))
        else onClick()
    }
    Box(Modifier.fillMaxWidth()) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
            .desktopContextMenuAt { menuPosition = it; menuUsed = true; menu = true }
            .background(when {
                selected -> MaterialTheme.colorScheme.secondaryContainer
                current && highlightCurrent -> MaterialTheme.colorScheme.surfaceContainer
                else -> androidx.compose.ui.graphics.Color.Transparent
            })
            .then(if (clickable) Modifier.handCursor().clickable(onClick = rowClick) else Modifier).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showCover) Box(coverModifier.size(50.dp)) {
            Cover(song.coverArt, Modifier.fillMaxSize(), size = 150, shape = MaterialTheme.shapes.small, vinylSeed = "mf-${song.id}",
                animatedKey = AppState.albumKey(song.albumArtistName, song.album))
            if (offlineBlocked) OfflineCoverScrim(MaterialTheme.shapes.small)
            if (coverBadge != null) Box(Modifier.align(Alignment.BottomCenter).offset(y = 6.dp).defaultMinSize(20.dp, 20.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
                Text("$coverBadge", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        else if (index != null) {
            if (offlineBlocked) Box(Modifier.width(32.dp), contentAlignment = Alignment.CenterStart) {
                Icon(Icons.Rounded.ErrorOutline, t("unavailable_offline"), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
            } else Text("$index", Modifier.width(32.dp), style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).graphicsLayer { alpha = if (offlineBlocked) 0.5f else 1f }) {
            Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal),
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            // длительность в подзаголовке: название занимает всю ширину
            Row {
                Text(song.artistLine, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("  ·  ${fmtTime(song.duration * 1000L)}", maxLines = 1, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // сердечко нажимается: так же, как в плеере
        if (AppState.isStarred(song)) TipIconButton(t("remove_from_favorites"), { AppState.toggleStar(song) }, Modifier.size(32.dp)) {
            Icon(Icons.Rounded.Favorite, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Box {
            if (!desktopContextMenus) TipIconButton(t("track_actions"), { menu = true; menuUsed = true }) { Icon(Icons.Rounded.MoreVert, t("track_actions")) }
            if (!desktopContextMenus && menuUsed) SongMenu(song, menu, onRemoveFromPlaylist) { menu = false }
        }
        trailing?.invoke()
    }
    if (desktopContextMenus && menuUsed) Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(menuPosition.x.toInt(), menuPosition.y.toInt()) }) {
        SongMenu(song, menu, onRemoveFromPlaylist) { menu = false }
    }
    }
}

/** Правая кнопка вызывает меню (на ПК и на Android с мышью) и не запускает действие левой кнопки. */
fun Modifier.desktopContextMenuAt(onOpen: (Offset) -> Unit): Modifier = composed {
    val currentOpen by rememberUpdatedState(onOpen)
    Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    currentOpen(event.changes.first().position)
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }
}

/** Склонение по числу: plural(2, "трек", "трека", "треков") = "2 трека". */
fun plural(n: Int, one: String, few: String, many: String): String {
    val english = when (one) {
        "трек" -> "track"
        "альбом" -> "album"
        "исполнитель" -> "artist"
        "сингл" -> "single"
        "день" -> "day"
        else -> null
    }
    if (ru.libra.music.Language.current == "en" && english != null) {
        return "$n $english${if (n == 1) "" else "s"}"
    }
    val word = when {
        n % 100 in 11..14 -> many
        n % 10 == 1 -> one
        n % 10 in 2..4 -> few
        else -> many
    }
    return "$n $word"
}

fun tracksCount(n: Int): String = plural(n, "трек", "трека", "треков")

/** Указатель-рука на ПК: видно, что на элемент можно нажать. */
fun Modifier.handCursor(): Modifier = pointerHoverIcon(PointerIcon.Hand)

/**
 * Кнопка-значок с подсказкой при наведении (ПК). Без мыши (телефон) — обычная кнопка:
 * TooltipBox — самая дорогая часть строки трека, а в длинных списках таких кнопок десятки.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TipIconButton(
    tip: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    content: @Composable () -> Unit,
) {
    if (!hasHover) {
        IconButton(onClick, modifier, enabled, colors, content = content)
        return
    }
    TooltipBox(TooltipDefaults.rememberPlainTooltipPositionProvider(), { PlainTooltip { Text(tip) } }, rememberTooltipState()) {
        IconButton(onClick, modifier.handCursor(), enabled, colors, content = content)
    }
}

/** Кнопка поверх картинки: тёмная подложка, чтобы значок был виден на любой обложке и фото. */
@Composable
fun OnPhotoButton(tip: String, icon: ImageVector, modifier: Modifier = Modifier, iconModifier: Modifier = Modifier, onClick: () -> Unit) {
    TipIconButton(tip, onClick, modifier, colors = IconButtonDefaults.iconButtonColors(
        containerColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f),
        contentColor = androidx.compose.ui.graphics.Color.White)) { Icon(icon, tip, iconModifier) }
}

/** Сколько главных цветов обложки берётся для штор. */
private const val CURTAIN_SPOTS = 5

/** Пятно штор: цвет, его место на обложке (0..1) и доля обложки этого цвета. */
class CurtainSpot(val color: Color, val x: Float, val y: Float, val share: Float)

/** Шторы по обложкам: считаются на устройстве и живут, пока работает приложение. */
private val curtainCache = androidx.compose.runtime.mutableStateMapOf<String, List<CurtainSpot>>()

internal fun hasCoverCurtain(coverArt: String): Boolean = coverArt in curtainCache

internal fun storeCoverCurtain(coverArt: String, spots: List<CurtainSpot>) {
    if (coverArt.isNotEmpty() && spots.isNotEmpty()) curtainCache[coverArt] = spots
}

/** Насыщеннее в [k] раз (через HSL), чтобы пятна не выглядели блёкло под затемнением. */
private fun saturate(r: Float, g: Float, b: Float, k: Float): Color {
    val max = maxOf(r, g, b); val min = minOf(r, g, b); val l = (max + min) / 2
    if (max == min) return Color(r, g, b)
    val d = max - min
    val s = if (l > 0.5f) d / (2 - max - min) else d / (max + min)
    val h = when (max) {
        r -> ((g - b) / d + (if (g < b) 6 else 0))
        g -> ((b - r) / d + 2)
        else -> ((r - g) / d + 4)
    } * 60f
    return Color.hsl(h, (s * k).coerceAtMost(1f), l)
}

/**
 * Главные цвета обложки (k-means на 48×48), самый частый — первым. У каждого — среднее место
 * его пикселей на обложке, туда и ставится пятно.
 */
fun curtainSpots(image: androidx.compose.ui.graphics.ImageBitmap, k: Int = CURTAIN_SPOTS): List<CurtainSpot> {
    val w = image.width; val h = image.height
    if (w <= 0 || h <= 0) return emptyList()
    val px = IntArray(w * h)
    image.readPixels(px)
    // уменьшаем до 48×48: для палитры этого хватает, а расчёт быстрый
    val side = 48
    val n = side * side
    val pr = FloatArray(n); val pg = FloatArray(n); val pb = FloatArray(n)
    for (i in 0 until n) {
        val p = px[(i / side * h / side) * w + (i % side * w / side)]
        pr[i] = ((p shr 16) and 0xFF) / 255f; pg[i] = ((p shr 8) and 0xFF) / 255f; pb[i] = (p and 0xFF) / 255f
    }
    // начальные центры — самые частые группы цветов (8 уровней на канал), без повторов
    val bins = IntArray(512)
    val binOf = IntArray(n) { i -> ((pr[i] * 7.99f).toInt() shl 6) or ((pg[i] * 7.99f).toInt() shl 3) or (pb[i] * 7.99f).toInt() }
    binOf.forEach { bins[it]++ }
    val seeds = (0 until 512).filter { bins[it] > 0 }.sortedByDescending { bins[it] }.take(k)
    val cr = FloatArray(seeds.size); val cg = FloatArray(seeds.size); val cb = FloatArray(seeds.size)
    seeds.forEachIndexed { c, bin ->
        val idx = (0 until n).filter { binOf[it] == bin }
        cr[c] = idx.map { pr[it] }.average().toFloat(); cg[c] = idx.map { pg[it] }.average().toFloat(); cb[c] = idx.map { pb[it] }.average().toFloat()
    }
    val m = seeds.size
    val label = IntArray(n)
    repeat(8) {
        for (i in 0 until n) {
            var best = 0; var bestD = Float.MAX_VALUE
            for (c in 0 until m) {
                val dr = pr[i] - cr[c]; val dg = pg[i] - cg[c]; val db = pb[i] - cb[c]
                val d = dr * dr + dg * dg + db * db
                if (d < bestD) { bestD = d; best = c }
            }
            label[i] = best
        }
        for (c in 0 until m) {
            var sr = 0f; var sg = 0f; var sb = 0f; var cnt = 0
            for (i in 0 until n) if (label[i] == c) { sr += pr[i]; sg += pg[i]; sb += pb[i]; cnt++ }
            if (cnt > 0) { cr[c] = sr / cnt; cg[c] = sg / cnt; cb[c] = sb / cnt }
        }
    }
    return (0 until m).mapNotNull { c ->
        var sx = 0f; var sy = 0f; var cnt = 0
        for (i in 0 until n) if (label[i] == c) { sx += i % side; sy += i / side; cnt++ }
        if (cnt == 0) null
        else CurtainSpot(saturate(cr[c], cg[c], cb[c], 1.3f), (sx / cnt + 0.5f) / side, (sy / cnt + 0.5f) / side, cnt.toFloat() / n)
    }.sortedByDescending { it.share }
}

/**
 * Шторы на странице альбома: фон — самый частый цвет обложки, остальные главные цвета —
 * мягкими пятнами там, где они стоят на обложке. К низу растворяются в фоне.
 */
@Composable
fun CoverCurtain(coverArt: String, modifier: Modifier = Modifier) {
    val bg = MaterialTheme.colorScheme.background
    LaunchedEffect(coverArt) {
        if (coverArt.isEmpty() || coverArt in curtainCache) return@LaunchedEffect
        AppState.launch { a ->
            val bytes = a.http.get(a.coverUrl(coverArt, 96)).readRawBytes()
            withContext(Dispatchers.Default) { decodeImage(bytes)?.let { curtainSpots(it) } }
                ?.takeIf { it.isNotEmpty() }?.let { curtainCache[coverArt] = it }
        }
    }
    val spots = curtainCache[coverArt]
    val shown by animateFloatAsState(if (spots != null) 0.85f else 0f, tween(400))
    Box(modifier.clipToBounds()) {
        if (spots != null) Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
            drawRect(spots[0].color)
            // пятно: сплошное в середине, мягко гаснет к краю; крупнее у цвета, которого на обложке больше
            for (s in spots.drop(1)) {
                val r = size.width * (0.13f + 1.2f * s.share) + size.minDimension * 0.25f
                drawCircle(Brush.radialGradient(0f to s.color, 0.35f to s.color, 1f to s.color.copy(alpha = 0f),
                    center = Offset(s.x * size.width, s.y * size.height), radius = r),
                    radius = r, center = Offset(s.x * size.width, s.y * size.height))
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to bg.copy(alpha = 0.1f), 0.55f to bg.copy(alpha = 0.55f), 1f to bg)))
    }
}

@Composable
private fun MenuItem(text: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        onClick = onClick,
        leadingIcon = { Icon(icon, null, Modifier.size(20.dp)) },
        modifier = Modifier.height(40.dp),
        contentPadding = PaddingValues(horizontal = 14.dp),
    )
}

@Composable
fun SongMenu(song: Song, expanded: Boolean, onRemoveFromPlaylist: (() -> Unit)? = null, onDismiss: () -> Unit) {
    var addToPlaylist by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (addToPlaylist) AddToPlaylistDialog(listOf(song.id)) { addToPlaylist = false }
    if (deleting) DeleteDialog("«${song.title}»", { deleting = false }) { AppState.deleteSong(song) }
    DropdownMenu(expanded, onDismiss, Modifier.widthIn(max = 260.dp), shape = MaterialTheme.shapes.medium) {
        MenuItem(t("play_next"), Icons.Rounded.VerticalAlignTop) { PlayerController.playNext(song); onDismiss() }
        MenuItem(t("add_to_queue"), Icons.Rounded.VerticalAlignBottom) { PlayerController.enqueue(listOf(song)); onDismiss() }
        MenuItem(if (AppState.isStarred(song)) t("remove_from_favorites") else t("add_to_favorites"),
            if (AppState.isStarred(song)) Icons.Rounded.HeartBroken else Icons.Rounded.FavoriteBorder) { AppState.toggleStar(song); onDismiss() }
        MenuItem(t("add_to_playlist"), Icons.AutoMirrored.Rounded.PlaylistAdd) { addToPlaylist = true; onDismiss() }
        if (onRemoveFromPlaylist != null) MenuItem(t("remove_from_playlist"), Icons.Rounded.RemoveCircleOutline) { onRemoveFromPlaylist(); onDismiss() }
        MenuItem(t("edit_tags"), Icons.Rounded.Edit) { TagEditorState.openTrack(song); onDismiss() }
        if (canShareFiles) MenuItem(t("share_file"), Icons.Rounded.Share) { onDismiss(); AppState.launch { shareSong(it, song) } }
        MenuItem(t("download"), Icons.Rounded.Download) {
            onDismiss(); AppState.api?.let { downloadUrl(it.trackFileUrl(song.id), "${song.artistLine} - ${song.title}.${song.suffix}") }
        }
        val currentScreen = AppState.screen
        val onThisAlbum = currentScreen is Screen.AlbumPage && currentScreen.id == song.albumId
        val onThisArtist = currentScreen is Screen.ArtistPage && song.artistList.any { it.id == currentScreen.id }
        if (song.albumId.isNotEmpty() && !onThisAlbum && !onThisArtist) MenuItem(t("album"), Icons.Rounded.Album) { onDismiss(); AppState.open(Screen.AlbumPage(song.albumId)) }
        val artists = song.artistList.filter { it.id.isNotEmpty() }
        var showArtists by remember(expanded) { mutableStateOf(false) }
        if (artists.size == 1) MenuItem(t("artist"), Icons.Rounded.Person) { onDismiss(); AppState.open(Screen.ArtistPage(artists[0].id)) }
        else if (artists.size > 1) {
            MenuItem(t("artists"), Icons.Rounded.Person) { showArtists = !showArtists }
            if (showArtists) artists.forEach { a ->
                MenuItem("   " + a.name, Icons.Rounded.Person) { onDismiss(); AppState.open(Screen.ArtistPage(a.id)) }
            }
        }
        MenuItem(t("delete"), Icons.Rounded.Delete) { onDismiss(); deleting = true }
    }
}

/** Ограничитель одновременно играющих анимированных обложек в сетке: иначе при большом
 *  списке альбомов создадутся десятки видеодекодеров. Наведённая карточка (ПК) получает место сразу. */
private object GridAnimatedSlots {
    private const val MAX_ACTIVE = 4
    private val active = androidx.compose.runtime.mutableStateListOf<Any>()

    fun acquire(token: Any, priority: Boolean = false): Boolean {
        if (token in active) return true
        if (active.size < MAX_ACTIVE) {
            active.add(token)
            return true
        }
        if (priority && active.isNotEmpty()) {
            active.removeAt(0)
            active.add(token)
            return true
        }
        return false
    }

    fun release(token: Any) {
        active.remove(token)
    }

    fun hasSlot(token: Any): Boolean = token in active
}

@Composable
fun AlbumCard(album: Album, modifier: Modifier = Modifier, actions: Boolean = true, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val key = AppState.albumKey(album.artist, album.name)
    val animated = AppState.extendedDecorActive && key in AppState.animatedAlbums
    val slotToken = remember(key) { Any() }
    val wantAnim = animated && !AppState.nowPlayingOpen
    androidx.compose.runtime.LaunchedEffect(wantAnim, hovered) {
        if (wantAnim) GridAnimatedSlots.acquire(slotToken, priority = hovered && hasHover)
        else GridAnimatedSlots.release(slotToken)
    }
    androidx.compose.runtime.DisposableEffect(slotToken) {
        onDispose { GridAnimatedSlots.release(slotToken) }
    }
    val playAnim = wantAnim && (GridAnimatedSlots.hasSlot(slotToken) || (hovered && hasHover))
    var menu by remember { mutableStateOf(false) }
    var menuUsed by remember { mutableStateOf(false) }
    var menuPos by remember { mutableStateOf(Offset.Zero) }
    val offlineBlocked = !AppState.online && !AppState.isAlbumCached(album)
    Box(modifier.pressScale().clip(MaterialTheme.shapes.medium)
        .desktopContextMenuAt { menuPos = it; menuUsed = true; menu = true }
        .handCursor().hoverable(src).clickable(onClick = onClick).padding(6.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                Cover(album.coverArt, Modifier.fillMaxSize(), size = 600, shape = MaterialTheme.shapes.large, vinylSeed = "al-${album.id}",
                    animatedKey = key)
                if (playAnim) {
                    AppState.api?.let { AnimatedCoverView(it.mediaUrl("album", "animated", key), true, Modifier.fillMaxSize().clip(MaterialTheme.shapes.large)) }
                }
                if (offlineBlocked) OfflineCoverScrim(MaterialTheme.shapes.large)
                if (actions) {
                    CoverAction(Icons.Rounded.PlayArrow, t("play"), Modifier.align(Alignment.BottomStart).padding(8.dp), 40.dp) {
                        if (offlineBlocked) AppState.say(t("no_downloaded_tracks_in_this_album_offline"))
                        else AppState.playAlbum(album)
                    }
                    if (!desktopContextMenus) Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) { AlbumMenuButton(album, onCover = true) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(album.name, Modifier.graphicsLayer { alpha = if (offlineBlocked) 0.5f else 1f }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold)
            Text(album.artist, Modifier.graphicsLayer { alpha = if (offlineBlocked) 0.5f else 1f }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (menuUsed) Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(menuPos.x.toInt(), menuPos.y.toInt()) }) {
            AlbumMenu(album, menu) { menu = false }
        }
    }
}

@Composable
fun ArtistCard(artist: Artist, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clip(MaterialTheme.shapes.medium).handCursor().clickable(onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        ArtistCover(artist.id, Modifier.fillMaxWidth().aspectRatio(1f))
        Spacer(Modifier.height(8.dp))
        Text(artist.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
    ) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        action?.invoke()
    }
}

/**
 * Быстрая перемотка списка в стиле Oto:
 * в покое скрыта (список занимает всю ширину), при прокрутке справа выезжает
 * полностью округлый бегунок с двумя стрелками (▲▼); при перетаскивании бегунка
 * список мгновенно прокручивается, а слева от него всплывает пузырёк с буквой.
 */
@Composable
fun FastAlphabetScroller(
    listState: androidx.compose.foundation.lazy.LazyListState,
    labels: List<String>,
    modifier: Modifier = Modifier,
) = FastAlphabetScrollerCore(
    labels = labels,
    isScrolling = listState.isScrollInProgress,
    scrollFractionProvider = {
        val total = (listState.layoutInfo.totalItemsCount - listState.layoutInfo.visibleItemsInfo.size).coerceAtLeast(1)
        (listState.firstVisibleItemIndex.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    },
    onScrollTo = { listState.requestScrollToItem(it) },
    modifier = modifier,
)

@Composable
fun FastAlphabetScroller(
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    labels: List<String>,
    modifier: Modifier = Modifier,
) = FastAlphabetScrollerCore(
    labels = labels,
    isScrolling = gridState.isScrollInProgress,
    scrollFractionProvider = {
        val total = (gridState.layoutInfo.totalItemsCount - gridState.layoutInfo.visibleItemsInfo.size).coerceAtLeast(1)
        (gridState.firstVisibleItemIndex.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    },
    onScrollTo = { gridState.requestScrollToItem(it) },
    modifier = modifier,
)

@Composable
private fun FastAlphabetScrollerCore(
    labels: List<String>,
    isScrolling: Boolean,
    scrollFractionProvider: () -> Float,
    onScrollTo: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (labels.size <= 40) return
    val letters = remember(labels) {
        labels.map { raw ->
            val first = raw.trim().firstOrNull()?.uppercaseChar()
            if (first != null && first.isLetter()) first else '#'
        }
    }
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    var trackH by remember { mutableFloatStateOf(1f) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var lastTarget by remember { mutableStateOf(-1) }

    val thumbW = 40.dp
    val thumbH = 40.dp
    val thumbHPx = with(density) { thumbH.toPx() }
    val maxTravel = (trackH - thumbHPx).coerceAtLeast(1f)

    // Показываем бегунок во время прокрутки или перетаскивания, скрываем через 1.5 с покоя
    LaunchedEffect(isScrolling, dragging) {
        if (isScrolling || dragging) {
            visible = true
        } else if (visible) {
            delay(1500)
            visible = false
        }
    }

    val scrollFraction by remember { derivedStateOf { scrollFractionProvider() } }
    val currentFraction: () -> Float = { if (dragging) dragFraction else scrollFraction }
    val slideIn by animateFloatAsState(if (visible) 0f else 1f, tween(200))

    Box(
        modifier
            .width(thumbW + 12.dp)
            .padding(end = 6.dp)
            .onSizeChanged { trackH = it.height.toFloat().coerceAtLeast(1f) },
        contentAlignment = Alignment.TopEnd,
    ) {
        val thumbSlideX = slideIn * with(density) { (thumbW + 16.dp).toPx() }

        // Всплывающий пузырёк с текущей буквой слева от бегунка (только во время перетаскивания)
        if (dragging) {
            val bubbleSize = 52.dp
            val frac = dragFraction
            val currentIdx = (frac * labels.lastIndex.coerceAtLeast(0)).toInt().coerceIn(0, letters.lastIndex)
            val activeLetter = letters[currentIdx]
            val bubbleOffsetY = (frac * maxTravel + (thumbHPx - with(density) { bubbleSize.toPx() }) / 2f)
                .coerceIn(0f, (trackH - with(density) { bubbleSize.toPx() }).coerceAtLeast(0f))
            Surface(
                Modifier
                    .offset { androidx.compose.ui.unit.IntOffset((-with(density) { (thumbW + 14.dp).toPx() }).toInt(), bubbleOffsetY.toInt()) }
                    .size(bubbleSize),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                shadowElevation = 4.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        activeLetter.toString(),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }

        // Полностью округлый бегунок у правого края с двумя стрелками
        if (visible || slideIn < 0.999f) {
            Surface(
                Modifier
                    .offset {
                        val y = (currentFraction() * maxTravel).coerceIn(0f, maxTravel)
                        androidx.compose.ui.unit.IntOffset(thumbSlideX.toInt(), y.toInt())
                    }
                    .size(width = thumbW, height = thumbH)
                    .pointerInput(labels.size, maxTravel) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: continue
                                if (change.pressed) {
                                    if (!dragging) {
                                        dragging = true
                                        dragFraction = scrollFraction
                                        lastTarget = -1
                                    }
                                    change.consume()
                                    val deltaY = change.position.y - change.previousPosition.y
                                    dragFraction = (dragFraction + deltaY / maxTravel).coerceIn(0f, 1f)
                                    val total = labels.lastIndex.coerceAtLeast(0)
                                    val target = (dragFraction * total).toInt().coerceIn(0, total)
                                    // Не дёргаем список повторно на той же позиции — сильно снижает нагрузку
                                    if (target != lastTarget) {
                                        lastTarget = target
                                        onScrollTo(target)
                                    }
                                } else if (dragging) {
                                    dragging = false
                                    lastTarget = -1
                                }
                            }
                        }
                    },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shadowElevation = 3.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.UnfoldMore,
                        t("fast_scroll"),
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
fun EmptyState(text: String, icon: ImageVector = Icons.Rounded.MusicNote) {
    Column(Modifier.fillMaxWidth().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(12.dp))
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun StarButton(song: Song, size: Dp = 24.dp) {
    IconButton(onClick = { AppState.toggleStar(song) }) {
        Icon(if (AppState.isStarred(song)) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, t("favorites"), Modifier.size(size),
            tint = if (AppState.isStarred(song)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Горизонтальный ряд (альбомы, топы). На ПК листается перетаскиванием мышью (зажать и тащить),
 * края не обрезаются, а плавно растворяются — только с той стороны, куда ещё можно листать.
 */
@Composable
fun HRow(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    state: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    androidx.compose.foundation.lazy.LazyRow(
        modifier.dragScrollRow(state),
        state = state, contentPadding = contentPadding, horizontalArrangement = horizontalArrangement, content = content,
        userScrollEnabled = true,
    )
}

/**
 * Горизонтальная прокрутка как в статистике, для любого ряда (список, сетка в две строки):
 * на ПК тянется мышью, края растворяются с той стороны, куда ещё можно листать.
 */
fun Modifier.dragScrollRow(state: androidx.compose.foundation.gestures.ScrollableState): Modifier = composed {
    val left by animateFloatAsState(if (state.canScrollBackward) 1f else 0f)
    val right by animateFloatAsState(if (state.canScrollForward) 1f else 0f)
    this.fadingEdges(left = left, right = right).pointerInput(state) {
        // тянем мышью: короткое нажатие остаётся кликом, сдвиг больше порога — прокрутка
        detectHorizontalDragGestures { change, dx ->
            change.consume()
            state.dispatchRawDelta(-dx)
        }
    }
}

/**
 * Растворение краёв (вместо резкой обрезки): доли 0..1 — насколько сильно у каждого края.
 * Каждый вызов — отдельный внеэкранный слой, поэтому разные края с разной шириной — одним вызовом ([bottomSize]).
 */
fun Modifier.fadingEdges(left: Float = 0f, right: Float = 0f, top: Float = 0f, bottom: Float = 0f, size: Dp = 36.dp,
                         bottomSize: Dp = size): Modifier =
    this.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val s = size.toPx()
        val sb = bottomSize.toPx()
        if (left > 0f) drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 1f - left), s / this.size.width to Color.Black), blendMode = BlendMode.DstIn)
        if (right > 0f) drawRect(Brush.horizontalGradient(1f - s / this.size.width to Color.Black, 1f to Color.Black.copy(alpha = 1f - right)), blendMode = BlendMode.DstIn)
        if (top > 0f) drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 1f - top), s / this.size.height to Color.Black), blendMode = BlendMode.DstIn)
        if (bottom > 0f) drawRect(Brush.verticalGradient(1f - sb / this.size.height to Color.Black, 1f to Color.Black.copy(alpha = 1f - bottom)), blendMode = BlendMode.DstIn)
    }

/** Круглая кнопка поверх обложки: тёмная подложка, чтобы значок читался на любой картинке. */
@Composable
internal fun CoverAction(icon: ImageVector, label: String, modifier: Modifier, size: Dp, onClick: () -> Unit) {
    Box(modifier.size(size).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).handCursor().clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(size * 0.62f), tint = Color.White)
    }
}

@Composable
fun AlbumMenu(album: Album, expanded: Boolean, onDismiss: () -> Unit) {
    var deleting by remember { mutableStateOf(false) }
    var toPlaylist by remember { mutableStateOf<List<String>?>(null) }
    if (deleting) DeleteDialog(t("album_x", album.name), { deleting = false }) { AppState.deleteAlbum(album) }
    toPlaylist?.let { AddToPlaylistDialog(it) { toPlaylist = null } }
    DropdownMenu(expanded, onDismiss, shape = MaterialTheme.shapes.medium) {
        MenuItem(t("play"), Icons.Rounded.PlayArrow) { onDismiss(); AppState.playAlbum(album) }
        MenuItem(t("shuffle"), Icons.Rounded.Shuffle) { onDismiss(); AppState.playAlbum(album, shuffle = true) }
        MenuItem(t("play_next"), Icons.Rounded.VerticalAlignTop) { onDismiss(); AppState.playAlbumNext(album) }
        MenuItem(t("add_to_queue"), Icons.Rounded.VerticalAlignBottom) { onDismiss(); AppState.queueAlbum(album) }
        MenuItem(t("add_to_favorites"), Icons.Rounded.FavoriteBorder) {
            onDismiss()
            AppState.launch { a -> AppState.starMissing(a.album(album.id).song) }
        }
        MenuItem(t("add_to_playlist"), Icons.AutoMirrored.Rounded.PlaylistAdd) {
            onDismiss()
            AppState.launch { a -> toPlaylist = a.album(album.id).song.map { it.id } }
        }
        MenuItem(t("edit_album"), Icons.Rounded.Edit) { onDismiss(); TagEditorState.openAlbum(album) }
        if (canShareFiles) MenuItem(t("share"), Icons.Rounded.Share) {
            onDismiss()
            AppState.say(t("preparing_archive"))
            AppState.launch { shareFile(it, it.zipUrl(album = album.id), "${album.artist} - ${album.name}.zip") }
        }
        MenuItem(t("download_archive"), Icons.Rounded.Download) {
            onDismiss(); AppState.api?.let { downloadUrl(it.zipUrl(album = album.id), "${album.artist} - ${album.name}.zip") }
        }
        if (album.artistId.isNotEmpty()) MenuItem(t("go_to_artist"), Icons.Rounded.Person) {
            onDismiss(); AppState.open(Screen.ArtistPage(album.artistId))
        }
        MenuItem(t("delete"), Icons.Rounded.Delete) { onDismiss(); deleting = true }
    }
}

@Composable
fun AlbumMenuButton(album: Album, onCover: Boolean = false, onPhoto: Boolean = false, openSignal: Int = 0) {
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(openSignal) { if (openSignal > 0) open = true }
    Box {
        if (onCover) CoverAction(Icons.Rounded.MoreVert, t("album_actions"), Modifier, 32.dp) { open = true }
        else if (onPhoto) OnPhotoButton(t("album_actions"), Icons.Rounded.MoreVert) { open = true }
        else TipIconButton(t("album_actions"), { open = true }) { Icon(Icons.Rounded.MoreVert, t("album_actions")) }
        AlbumMenu(album, open) { open = false }
    }
}

/**
 * Меню плейлиста — как у альбома: на карточке в сетке и на странице плейлиста.
 */
@Composable
fun PlaylistMenu(playlist: Playlist, expanded: Boolean, onDismiss: () -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (AppState.collections.playlists.busy(playlist.id)) return
    val name = playlist.name
    fun withSongs(block: (List<Song>) -> Unit) = AppState.launch { a ->
        val songs = playlist.entry.ifEmpty { a.playlist(playlist.id).entry }
        if (songs.isEmpty()) AppState.say(t("playlist_is_empty")) else block(songs)
    }
    if (renaming) PlaylistNameDialog(t("rename_playlist"), name, t("save"), { renaming = false }) { newName ->
        AppState.collections.rename(playlist, newName)
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(t("delete_playlist")) },
        text = { Text(t("x_will_be_deleted_the_tracks_will_remain_in_the", name)) },
        confirmButton = {
            TextButton(onClick = {
                deleting = false
                AppState.collections.delete(playlist)
            }) { Text(t("delete"), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(t("cancel")) } },
    )
    DropdownMenu(expanded, onDismiss, shape = MaterialTheme.shapes.medium) {
        val source = "playlist:${playlist.id}"
        MenuItem(t("play"), Icons.Rounded.PlayArrow) { onDismiss(); withSongs { PlayerController.playList(it, 0, source, name) } }
        MenuItem(t("shuffle"), Icons.Rounded.Shuffle) {
            onDismiss(); withSongs { PlayerController.playList(it, 0, source, name, shuffle = true) }
        }
        MenuItem(t("play_next"), Icons.Rounded.VerticalAlignTop) {
            onDismiss(); withSongs { PlayerController.playNext(it); AppState.say(t("x_will_play_next", name)) }
        }
        MenuItem(t("add_to_queue"), Icons.Rounded.VerticalAlignBottom) {
            onDismiss(); withSongs { PlayerController.enqueue(it); AppState.say(t("x_added_to_the_queue", name)) }
        }
        MenuItem(t("add_to_favorites"), Icons.Rounded.FavoriteBorder) {
            onDismiss(); withSongs { AppState.starMissing(it) }
        }
        MenuItem(t("rename"), Icons.Rounded.Edit) { onDismiss(); renaming = true }
        if (canShareFiles) MenuItem(t("share"), Icons.Rounded.Share) {
            onDismiss()
            AppState.say(t("preparing_archive"))
            AppState.launch { shareFile(it, it.zipUrl(playlist = playlist.id), "$name.zip") }
        }
        MenuItem(t("download_archive"), Icons.Rounded.Download) {
            onDismiss(); AppState.api?.let { downloadUrl(it.zipUrl(playlist = playlist.id), "$name.zip") }
        }
        MenuItem(t("delete"), Icons.Rounded.Delete) { onDismiss(); deleting = true }
    }
}

@Composable
fun PlaylistMenuButton(playlist: Playlist, onCover: Boolean = false, openSignal: Int = 0) {
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(openSignal) { if (openSignal > 0) open = true }
    if (AppState.collections.playlists.busy(playlist.id)) return
    Box {
        if (onCover) CoverAction(Icons.Rounded.MoreVert, t("playlist_actions"), Modifier, 32.dp) { open = true }
        else TipIconButton(t("playlist_actions"), { open = true }) { Icon(Icons.Rounded.MoreVert, t("playlist_actions")) }
        PlaylistMenu(playlist, open) { open = false }
    }
}

@Composable
fun AlbumRow(album: Album, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var menuUsed by remember { mutableStateOf(false) }
    var menuPos by remember { mutableStateOf(Offset.Zero) }
    val offlineBlocked = !AppState.online && !AppState.isAlbumCached(album)
    Box {
        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
            .desktopContextMenuAt { menuPos = it; menuUsed = true; menu = true }
            .handCursor().clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp)) {
                Cover(album.coverArt, Modifier.fillMaxSize(), size = 150, shape = MaterialTheme.shapes.small, vinylSeed = "al-${album.id}",
                    animatedKey = AppState.albumKey(album.artist, album.name))
                if (offlineBlocked) OfflineCoverScrim(MaterialTheme.shapes.small)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).graphicsLayer { alpha = if (offlineBlocked) 0.5f else 1f }) {
                Text(album.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal))
                Text(listOfNotNull(album.artist.takeIf { it.isNotEmpty() }, album.year.takeIf { it > 0 }?.toString()).joinToString("  ·  "),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!desktopContextMenus) AlbumMenuButton(album)
        }
        if (menuUsed) Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(menuPos.x.toInt(), menuPos.y.toInt()) }) {
            AlbumMenu(album, menu) { menu = false }
        }
    }
}

/** Кнопка сортировки: название поля и стрелка направления. */
@Composable
fun SortChip(label: String, ascending: Boolean, options: List<Pair<String, Boolean>>, onPick: (Int) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Surface(onClick = { menu = true }, Modifier.height(44.dp).handCursor(), shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label.uppercase(), style = MaterialTheme.typography.labelLarge, letterSpacing = 1.sp)
                Spacer(Modifier.width(8.dp))
                Icon(if (ascending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward, null, Modifier.size(18.dp))
            }
        }
        DropdownMenu(menu, { menu = false }, shape = MaterialTheme.shapes.medium) {
            options.forEachIndexed { i, (name, active) ->
                DropdownMenuItem({ Text(name) }, { menu = false; onPick(i) }, trailingIcon = {
                    if (active) Icon(if (ascending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward, null, Modifier.size(18.dp))
                })
            }
        }
    }
}

/** Поле поиска сверху на корневых экранах: писать можно сразу, результаты появляются на этом же экране. */
@Composable
fun RootSearchBar() {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).height(52.dp),
        shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (AppState.narrow) TipIconButton(t("menu"), { AppState.openDrawer?.invoke() }) { Icon(Icons.Rounded.Menu, t("menu")) }
            else Icon(Icons.Rounded.Search, null, Modifier.padding(horizontal = 12.dp))
            Spacer(Modifier.width(4.dp))
            val focus = LocalFocusManager.current
            BasicTextField(AppState.searchQuery, { AppState.searchQuery = it }, Modifier.weight(1f), singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                decorationBox = { field ->
                    if (AppState.searchQuery.isEmpty()) Text(t("search_music"), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    field()
                })
            if (AppState.searchQuery.isNotEmpty()) TipIconButton(t("clear"), { AppState.searchQuery = ""; focus.clearFocus() }) { Icon(Icons.Rounded.Close, t("clear")) }
        }
    }
}

/** Карточка чуть проседает под пальцем и пружинит обратно. Нажатие не перехватывает. */
fun Modifier.pressScale(): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, spring(dampingRatio = 0.6f, stiffness = 700f))
    this.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            pressed = true
            waitForUpOrCancellation()
            pressed = false
        }
    }.graphicsLayer { scaleX = scale; scaleY = scale }
}

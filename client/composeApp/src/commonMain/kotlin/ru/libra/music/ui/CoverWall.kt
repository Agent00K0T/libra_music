package ru.libra.music.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import ru.libra.music.data.Song

// с запасом на самый длинный ряд: пока обложек не меньше, чем плиток в ряду, они в нём не повторяются
private const val MAX_COVERS = 40
private const val TILT = -25f
private const val DRIFT_DP_PER_SECOND = 5f
private const val GAP_RATIO = 0.07f  // зазор — доля плитки: на маленьких плитках он тоже маленький
// ряды сдвигаются на доли пикселя: 30 раз в секунду на глаз не отличить от каждого кадра (120 Гц), а работы вчетверо меньше
private const val DRIFT_FRAME_MS = 33L

private class WallBitmap(val size: Int, val image: ImageBitmap)

/** Загруженные обложки стены: переживают переходы между экранами. */
private val wallBitmaps = HashMap<String, WallBitmap>()

/** Обложки для стены: по одной на альбом, иначе один альбом заполнит всю стену. */
fun wallCovers(songs: List<Song>): List<String> =
    songs.filter { it.coverArt.isNotEmpty() }.distinctBy { it.albumId.ifEmpty { it.coverArt } }.map { it.coverArt }.take(MAX_COVERS)

/**
 * Наклонённая стена обложек: при [animate] медленно плывёт.
 * Всё рисуется одним холстом: отдельная картинка на плитку тормозила бы из-за сотни элементов.
 */
@Composable
fun CoverWall(covers: List<String>, modifier: Modifier = Modifier, tile: Dp = 96.dp, animate: Boolean = true) {
    val pixels = with(LocalDensity.current) { tile.toPx() }
    val request = coverRequestSize(pixels, 192)
    // стена появляется целиком: если добавлять обложки по одной, раскладка каждый раз меняется и плитки мелькают
    var images by remember(covers) {
        mutableStateOf(covers.mapNotNull { wallBitmaps[it]?.image }.takeIf { it.size == covers.size }.orEmpty())
    }
    LaunchedEffect(covers, request) {
        coroutineScope {
            covers.filter { (wallBitmaps[it]?.size ?: 0) < request }.map { cover ->
                async {
                    val api = AppState.api ?: return@async
                    runCatching { decodeImage(api.http.get(api.coverUrl(cover, request)).readRawBytes()) }
                        .getOrNull()?.let { wallBitmaps[cover] = WallBitmap(request, it) }
                }
            }.awaitAll()
        }
        images = covers.mapNotNull { wallBitmaps[it]?.image }
    }
    val fade by animateFloatAsState(if (images.isEmpty()) 0f else 1f, tween(250))
    // плитки со скруглёнными углами готовятся один раз в фоне: маска на каждую плитку в каждом кадре дорога для GPU телефона
    val side = ceil(pixels).toInt() + 1
    var tiles by remember(images, side) { mutableStateOf<List<ImageBitmap>?>(null) }
    LaunchedEffect(images, side) {
        if (images.isEmpty()) return@LaunchedEffect
        tiles = withContext(Dispatchers.Default) { images.map { roundedTile(it, side, pixels, pixels * 0.14f) } }
    }
    // читается только при рисовании: новый кадр не пересобирает экран
    var drift by remember { mutableFloatStateOf(0f) }
    val moving = animate && !AppState.nowPlayingOpen
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            delay(DRIFT_FRAME_MS)
            val now = withFrameNanos { it }
            drift += (now - last) / 1_000_000_000f * DRIFT_DP_PER_SECOND
            last = now
        }
    }
    val density = LocalDensity.current.density
    Canvas(modifier.clipToBounds().alpha(fade)) {
        if (images.isEmpty()) return@Canvas
        val ready = tiles?.takeIf { it.size == images.size }
        val step = pixels * (1f + GAP_RATIO)
        val corner = CornerRadius(pixels * 0.14f)
        val tilePath = Path().apply { addRoundRect(RoundRect(0f, 0f, pixels, pixels, corner)) }
        // с запасом: при наклоне углы панели дальше от центра, чем её стороны
        val reach = size.width + size.height
        val rows = ceil(reach / step).toInt() + 1
        val cols = ceil(reach / step).toInt() + 2
        val top = center.y - rows * step / 2f
        val left = center.x - cols * step / 2f
        rotate(TILT) {
            for (row in 0 until rows) {
                // ряды идут навстречу друг другу, и у каждого своя скорость
                val direction = if (row % 2 == 0) 1f else -1f
                val speed = 0.75f + 0.5f * ((row * 7) % 5) / 4f
                val shift = drift * density * speed * direction + row * step * 0.37f
                val firstCol = floor(shift / step).toInt()
                val rest = shift - firstCol * step
                // соседние ряды начинаются с разных мест списка, чтобы одна обложка не стояла рядом с собой по диагонали
                val rowStart = row * (images.size / 2 + 3)
                for (col in 0 until cols) {
                    val i = (col - firstCol + rowStart).mod(images.size)
                    // сдвиг дробный: при округлении до пикселя плитки двигались бы рывками
                    translate(left + (col - 1) * step + rest, top + row * step) {
                        if (ready != null) drawImage(ready[i], filterQuality = FilterQuality.Low)
                        else clipPath(tilePath) {
                            // пока плитки готовятся (доли секунды) — по-старому
                            val image = images[i]
                            drawImage(image, srcOffset = IntOffset.Zero, srcSize = IntSize(image.width, image.height),
                                dstOffset = IntOffset.Zero, dstSize = IntSize(side, side), filterQuality = FilterQuality.Medium)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Плитка стены: обложка [side]×[side] с прозрачными скруглёнными углами (сама плитка — [visible] px, остальное — запас
 * в пиксель, как раньше давала маска). Углы стираются сглаженной фигурой, поэтому края мягкие и без GPU.
 */
private fun roundedTile(src: ImageBitmap, side: Int, visible: Float, radius: Float): ImageBitmap {
    val out = ImageBitmap(side, side)
    val canvas = androidx.compose.ui.graphics.Canvas(out)
    canvas.drawImageRect(src, IntOffset.Zero, IntSize(src.width, src.height), IntOffset.Zero, IntSize(side, side),
        Paint().apply { filterQuality = FilterQuality.Medium })
    val outside = Path.combine(PathOperation.Difference,
        Path().apply { addRect(Rect(0f, 0f, side.toFloat(), side.toFloat())) },
        Path().apply { addRoundRect(RoundRect(0f, 0f, visible, visible, CornerRadius(radius))) })
    canvas.drawPath(outside, Paint().apply { isAntiAlias = true; blendMode = BlendMode.Clear })
    return out
}

/**
 * Панель плейлиста и «Любимого»: слева текст, справа стена обложек, которая растворяется к тексту.
 */
@Composable
fun CollectionPanel(covers: List<String>, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val base = MaterialTheme.colorScheme.primaryContainer
    Box(modifier.fillMaxWidth().padding(16.dp).heightIn(min = 148.dp).clip(MaterialTheme.shapes.extraLarge)
        .background(Brush.linearGradient(listOf(base, MaterialTheme.colorScheme.tertiaryContainer)))) {
        if (covers.isNotEmpty()) {
            CoverWall(covers, Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to base, 0.3f to base, 0.72f to Color.Transparent)))
        }
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(0.62f).padding(22.dp), content = content)
    }
}

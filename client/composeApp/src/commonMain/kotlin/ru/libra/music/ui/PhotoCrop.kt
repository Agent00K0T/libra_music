package ru.libra.music.ui

import ru.libra.music.t
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ScaleFactor
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.attafitamim.krop.core.crop.CropState
import com.attafitamim.krop.core.crop.cropState
import com.attafitamim.krop.core.crop.cropperStyle
import com.attafitamim.krop.core.images.ImageBitmapSrc
import com.attafitamim.krop.ui.ImageCropperDialog
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import kotlin.math.max
import ru.libra.music.data.MediaCrop

/** Рамка по умолчанию: квадрат 1:1 по центру изображения для не-квадратных фото. */
private fun defaultRegion(width: Float, height: Float): Rect {
    val side = minOf(width, height)
    val left = (width - side) / 2f
    val top = (height - side) / 2f
    return Rect(left, top, left + side, top + side)
}

/** Поставить рамку точно: при включённой привязке пропорций библиотека подгоняла бы её под старую. */
private fun CropState.placeRegion(rect: Rect) {
    aspectLock = false
    region = rect
    aspectLock = true
}

/**
 * Показать картинку так, чтобы кадр заполнил место целиком, а его центр оказался в центре места.
 * Сразу и масштаб, и выравнивание: так Coil рисует картинку без своего кода отрисовки.
 */
class HeaderCrop(private val crop: MediaCrop) : ContentScale, Alignment {
    override fun computeScaleFactor(srcSize: Size, dstSize: Size): ScaleFactor {
        val toCrop = max(dstSize.width / (crop.w * srcSize.width), dstSize.height / (crop.h * srcSize.height))
        // и вся картинка не должна оказаться меньше места
        val scale = max(toCrop, max(dstSize.width / srcSize.width, dstSize.height / srcSize.height))
        return ScaleFactor(scale, scale)
    }

    override fun align(size: IntSize, space: IntSize, layoutDirection: LayoutDirection): IntOffset {
        val x = space.width / 2f - (crop.x + crop.w / 2f) * size.width
        val y = space.height / 2f - (crop.y + crop.h / 2f) * size.height
        return IntOffset(
            x.toInt().coerceIn(minOf(space.width - size.width, 0), 0),
            y.toInt().coerceIn(minOf(space.height - size.height, 0), 0),
        )
    }
}

/**
 * Обязательный выбор кадра после каждой загрузки фото, поэтому отмены нет.
 * Рамка из библиотеки Krop (Apache-2.0); результат — только координаты, файл не обрезается.
 */
@Composable
fun PhotoCropDialog(url: String, onFailed: () -> Unit, onSave: (MediaCrop) -> Unit) {
    var state by remember { mutableStateOf<CropState?>(null) }
    LaunchedEffect(url) {
        AppState.launch { a ->
            val bitmap = decodeImage(a.http.get(url).readRawBytes())
            if (bitmap == null) { AppState.say(t("could_not_open_photo")); onFailed() }
            else {
                val w = bitmap.width.toFloat()
                val h = bitmap.height.toFloat()
                // Фото уже 1:1 (в пределах 2%): кадрирование не требуется, сохраняем целиком
                if (w > 0f && h > 0f && kotlin.math.abs(w - h) <= max(w, h) * 0.02f) {
                    onSave(MediaCrop(0f, 0f, 1f, 1f))
                } else {
                    state = cropState(ImageBitmapSrc(bitmap))
                }
            }
        }
    }
    val current = state
    if (current == null) {
        Dialog(onDismissRequest = {}) { Box(Modifier.padding(32.dp)) { CircularProgressIndicator() } }
        return
    }
    val style = remember { cropperStyle(aspects = emptyList(), autoZoom = false, shapes = emptyList()) }
    ImageCropperDialog(
        state = current,
        style = style,
        dialogProperties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false, dismissOnClickOutside = false),
        topBar = { s ->
            Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(t("crop_photo"), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { s.placeRegion(defaultRegion(s.src.size.width.toFloat(), s.src.size.height.toFloat())) }) { Text(t("reset")) }
                TextButton(onClick = {
                    val w = s.src.size.width.toFloat()
                    val h = s.src.size.height.toFloat()
                    val r = s.region
                    onSave(MediaCrop((r.left / w).coerceIn(0f, 1f), (r.top / h).coerceIn(0f, 1f),
                        (r.width / w).coerceIn(0.01f, 1f), (r.height / h).coerceIn(0.01f, 1f)))
                }) { Text(t("save")) }
            }
        },
        cropControls = {},  // поворот и смена формы для шапки не нужны
    )
    // Библиотека один раз подгоняет масштаб под рамку, когда узнаёт размер окна. Пока рамка на всё фото,
    // фото видно целиком; нужную рамку ставим уже после этого, иначе фото уходит за край экрана.
    LaunchedEffect(current) {
        repeat(3) { withFrameNanos { } }
        val w = current.src.size.width.toFloat()
        val h = current.src.size.height.toFloat()
        current.placeRegion(defaultRegion(w, h))
    }
}

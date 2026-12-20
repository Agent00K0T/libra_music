package ru.libra.music.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.floor
import kotlin.math.max
import ru.libra.music.Platform
import ru.libra.music.player.PlayerController
import ru.libra.music.player.SpectrumProcessor

private const val MAX_BANDS = 32  // на один канал (половину)
private const val MIN_BANDS = 8
private val BAR_STEP = 9.dp        // столбик 6 dp и зазор 3 dp: на узком экране столбиков меньше, а не тоньше
private const val STEP_MS = 1000f / 60f
// на телефоне реже: браузер при каждом кадре перерисовывает весь экран и занимает 2–3 ядра; приложению проще.
// На ПК узкое окно — не телефон: без паузы, иначе пауза + ожидание кадра экрана давали ~20 кадров/с
private val NARROW_FRAME_MS = when (Platform.name) { "web" -> 66L; "desktop" -> 0L; else -> 33L }

private val sharedSpectra = mutableMapOf<String, Pair<Int, SpectrumProcessor>>()

private fun getOrCreateSpectrum(key: String?, bands: Int): SpectrumProcessor {
    if (key == null) return SpectrumProcessor(bands * 2)
    val existing = sharedSpectra[key]
    if (existing != null && existing.first == bands) return existing.second
    return SpectrumProcessor(bands * 2).also { next ->
        existing?.second?.let { next.copyFrom(it) }
        sharedSpectra[key] = bands to next
    }
}

/**
 * Столбчатый спектр: от центра в стороны, в центре басы, по краям верха.
 * Левая половина — левый канал, правая — правый. Разбор идёт одним массивом в порядке на экране:
 * чувствительность у каналов общая, иначе громкость каждого выравнивалась бы и разница между ними пропала.
 * Столбики стоят на нижнем крае [modifier], наибольшая высота — вся его высота.
 * Рисуется только при данных от движка. При паузе столбики опадают, и цикл кадров останавливается.
 */
@Composable
fun AudioVisualizer(
    colors: List<Color>,
    modifier: Modifier = Modifier,
    alpha: Float = 0.8f,
    active: Boolean = true,
    sharedKey: String? = null,
) {
    val st by PlayerController.state.collectAsState()
    val density = LocalDensity.current
    var bands by remember { mutableIntStateOf(MAX_BANDS) }
    val left = remember(bands) { FloatArray(bands) }
    val right = remember(bands) { FloatArray(bands) }
    val raw = remember(bands) { FloatArray(bands * 2) }
    val spectrumHolder = remember(sharedKey) { arrayOfNulls<SpectrumProcessor>(1) }
    val spectrum = remember(bands, sharedKey) {
        getOrCreateSpectrum(sharedKey, bands).also { next ->
            if (sharedKey == null) spectrumHolder[0]?.let { next.copyFrom(it) }
            spectrumHolder[0] = next
        }
    }
    // читается только при рисовании: новый кадр не пересобирает весь плеер
    var frame by remember { mutableIntStateOf(0) }
    val colorSpec = if (AppState.snapTransitions) snap<Color>() else tween(700)
    val top by animateColorAsState(colors[0], colorSpec)
    val bottom by animateColorAsState(colors[1], colorSpec)

    val narrow = AppState.narrow
    val enabled = AppState.visualizerEnabled
    LaunchedEffect(st.playing, bands, narrow, active, enabled) {
        // неактивен или выключен в настройках: замер спектра не крутим
        if (!active || !enabled) return@LaunchedEffect
        // число столбиков — по своим массивам: при смене ширины окна bands меняется раньше, чем этот цикл
        // перезапустится, и с новым числом старые массивы выходили бы за границу
        val n = left.size
        var last = withFrameMillis { it }
        var pending = 0f
        while (true) {
            if (narrow && NARROW_FRAME_MS > 0) delay(NARROW_FRAME_MS)
            val now = withFrameMillis { it }
            pending = (pending + (now - last)).coerceAtMost(STEP_MS * 4)
            last = now
            // один замер на кадр: БПФ дорогое, а чаще экран всё равно не обновится
            val live = st.playing && PlayerController.readSpectrum(left, right)
            if (live) for (i in 0 until n) { raw[n - 1 - i] = left[i]; raw[n + i] = right[i] }
            // обработка настроена на 60 Гц: на экране 120 Гц столбики падали бы вдвое быстрее
            while (pending >= STEP_MS) {
                pending -= STEP_MS
                spectrum.process(if (live) raw else null)
            }
            frame++
            if (!live && spectrum.values.all { it < 0.002f }) break
        }
    }

    if (active && enabled) Canvas(modifier.onSizeChanged { size ->
        val fit = with(density) { size.width.toDp() / BAR_STEP }.toInt() / 2
        bands = fit.coerceIn(MIN_BANDS, MAX_BANDS)
    }) {
        frame // подписка на новые кадры
        val values = spectrum.values
        val count = values.size
        // растягиваем столбики ровно на всю ширину полосы прогресса без потери пикселей на округлении
        val gap = max(1f, (size.width / count) * 0.3f)
        val bar = max(1f, (size.width - gap * (count - 1)) / count)
        val stride = bar + gap
        val start = 0f
        val brush = Brush.verticalGradient(listOf(top, bottom), startY = 0f, endY = size.height)
        for (i in 0 until count) {
            val value = values[i]
            // столбик опускается до самой дорожки; по целым пикселям, иначе меньше пикселя даёт размытую полоску
            val height = floor(value * size.height)
            if (height < 1f) continue
            drawRect(brush, Offset(start + i * stride, size.height - height), Size(bar, height), alpha = alpha)
        }
    }
}

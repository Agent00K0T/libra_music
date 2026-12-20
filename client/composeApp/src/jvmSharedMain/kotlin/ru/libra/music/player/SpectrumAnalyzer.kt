package ru.libra.music.player

import ru.libra.music.Platform
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private const val FFT_SIZE = 4096
// ПК: ответвление спектра опережает звук на ~2,1 с, плюс окно БПФ — нужен запас (≈5,5 с при 48 кГц)
private const val RING_SIZE = 1 shl 18
private const val IDLE_MS = 1000L       // спектр никто не читает (свёрнуто): звук не разбирается
// не реже кадра экрана (60 Гц): иначе каждый третий кадр повторяет прошлый и столбики дёргаются
private const val MIN_FFT_MS = 12L

/**
 * (Общий код Android и ПК — jvmSharedMain: блокировки JVM; в браузере спектр считает сам Web Audio.)
 * Спектр для столбиков из сырого звука: те же полосы, что считает веб через AnalyserNode (окно Блэкмана,
 * БПФ 4096, логарифмические полосы 20 Гц — 20 кГц). БПФ — обычный алгоритм Кули — Тьюки с основанием 2.
 * Звук подаёт движок платформы (Android — ExoPlayer, ПК — GStreamer), читает — визуализатор.
 * [outputLatencyMs] — сколько звук идёт отсюда до колонок: столбики не должны опережать музыку.
 */
class SpectrumAnalyzer(private val outputLatencyMs: Int) {
    private val lock = Any()
    private val rings = arrayOf(FloatArray(RING_SIZE), FloatArray(RING_SIZE))  // левый и правый канал
    private var written = 0L
    private var sampleRate = 0
    private var lastRead = 0L

    private val window = FloatArray(FFT_SIZE) {
        val x = 2.0 * PI * it / FFT_SIZE
        (0.42 - 0.5 * cos(x) + 0.08 * cos(2 * x)).toFloat()
    }
    private val re = FloatArray(FFT_SIZE)
    private val im = FloatArray(FFT_SIZE)
    private val mags = arrayOf(FloatArray(FFT_SIZE / 2 + 1), FloatArray(FFT_SIZE / 2 + 1))
    private val cosTable = FloatArray(FFT_SIZE / 2) { cos(2.0 * PI * it / FFT_SIZE).toFloat() }
    private val sinTable = FloatArray(FFT_SIZE / 2) { sin(2.0 * PI * it / FFT_SIZE).toFloat() }
    private val reversed = IntArray(FFT_SIZE).also { table ->
        val bits = FFT_SIZE.countTrailingZeroBits()
        for (i in table.indices) {
            var r = 0
            for (b in 0 until bits) if (i and (1 shl b) != 0) r = r or (1 shl (bits - 1 - b))
            table[i] = r
        }
    }
    private var lastFft = 0L
    private var hasMags = false
    /**
     * Сколько кадров записанного ещё не прозвучало, сверх [outputLatencyMs] (движок, который получает звук
     * заранее, — ПК: задаёт по меткам времени перед каждым чтением).
     */
    @Volatile var aheadFrames = 0L

    /** Новый поток звука (другая частота): прошлое сбрасывается. */
    fun reset(rate: Int) = synchronized(lock) {
        sampleRate = rate
        written = 0
        hasMags = false
        rings.forEach { it.fill(0f) }
    }

    /** Звук никто не смотрит (свёрнуто, визуализатор закрыт): движку можно не подавать его сюда. */
    val idle: Boolean get() = Platform.nowMs() - lastRead > IDLE_MS

    /** Один кадр (левый, правый). Вызывать внутри [write]. */
    fun push(left: Float, right: Float) {
        val at = (written and (RING_SIZE - 1L)).toInt()
        rings[0][at] = left
        rings[1][at] = right
        written++
    }

    /** Подать пачку кадров одним захватом блокировки (поток звука движка). */
    fun write(block: SpectrumAnalyzer.() -> Unit) = synchronized(lock) { block() }

    /** Заполняет оба массива полосами от низких к высоким. Вызывается из потока интерфейса. */
    fun read(left: FloatArray, right: FloatArray): Boolean {
        val now = Platform.nowMs()
        lastRead = now
        val rate = sampleRate
        // звук ещё не дошёл сюда (начало трека): «нет данных» остановило бы цикл спектра, поэтому нули
        if (rate <= 0) {
            left.fill(0f)
            right.fill(0f)
            return true
        }
        if (!hasMags || now - lastFft >= MIN_FFT_MS) {
            transform(0)
            transform(1)
            lastFft = now
        }
        bands(mags[0], left, rate)
        bands(mags[1], right, rate)
        return true
    }

    private fun bands(from: FloatArray, out: FloatArray, rate: Int) {
        val ratio = min(20000f, rate / 2f) / 20f
        val last = from.size - 1
        for (i in out.indices) {
            val freq = 20f * ratio.pow(i.toFloat() / max(1, out.size - 1))
            val bin = max(freq * FFT_SIZE / rate, 1f).coerceAtMost(last.toFloat())
            val low = floor(bin).toInt()
            val high = min(low + 1, last)
            out[i] = from[low] + (from[high] - from[low]) * (bin - low)
        }
    }

    private fun transform(channel: Int) {
        val ring = rings[channel]
        synchronized(lock) {
            val behind = (outputLatencyMs * sampleRate / 1000L + aheadFrames).coerceAtMost(RING_SIZE - FFT_SIZE.toLong())
            val end = written - behind
            for (i in 0 until FFT_SIZE) {
                val pos = end - FFT_SIZE + i
                re[reversed[i]] = if (pos < 0) 0f else ring[(pos and (RING_SIZE - 1L)).toInt()] * window[i]
            }
        }
        im.fill(0f)
        var size = 2
        while (size <= FFT_SIZE) {
            val half = size / 2
            val step = FFT_SIZE / size
            var start = 0
            while (start < FFT_SIZE) {
                for (k in 0 until half) {
                    val w = k * step
                    val a = start + k
                    val b = a + half
                    val tr = re[b] * cosTable[w] + im[b] * sinTable[w]
                    val ti = im[b] * cosTable[w] - re[b] * sinTable[w]
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
                start += size
            }
            size *= 2
        }
        val out = mags[channel]
        for (i in out.indices) out[i] = hypot(re[i], im[i])
        hasMags = true
    }
}

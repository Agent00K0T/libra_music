package ru.libra.music.player

import kotlin.math.ln1p
import kotlin.math.max

/**
 * Преобразует измеренные амплитуды в высоту столбиков.
 * Общий уровень для двух каналов сохраняет разницу громкости между ними.
 * Расчёт времени рассчитан на 60 вызовов в секунду.
 */
class SpectrumProcessor(bandCount: Int) {
    val values = FloatArray(bandCount)
    private val previous = FloatArray(bandCount)
    private val peaks = FloatArray(bandCount)
    private val falling = FloatArray(bandCount)
    private var reference = 1f

    /** Сохраняет текущее состояние столбиков при изменении размера окна (числа полос). */
    fun copyFrom(other: SpectrumProcessor) {
        reference = other.reference
        val srcLen = other.values.size
        if (srcLen == 0 || values.isEmpty()) return
        for (i in values.indices) {
            val src = (i * srcLen / values.size).coerceIn(0, srcLen - 1)
            values[i] = other.values[src]
            previous[i] = other.previous[src]
            peaks[i] = other.peaks[src]
            falling[i] = other.falling[src]
        }
    }

    /** При отсутствии данных столбики плавно опускаются до нуля. */
    fun process(magnitudes: FloatArray?) {
        var loudest = 0f
        if (magnitudes != null) {
            for (i in values.indices) {
                val sample = magnitudes.getOrNull(i) ?: 0f
                if (sample.isFinite()) loudest = max(loudest, sample)
            }
        }
        // Плавно подстраиваем общий масштаб, не усиливая полную тишину.
        val target = max(1f, loudest)
        val speed = if (target > reference) 0.18f else 0.003f
        reference += (target - reference) * speed
        val divisor = ln1p(reference)
        for (i in values.indices) {
            val sample = magnitudes?.getOrNull(i) ?: 0f
            val level = if (sample.isFinite()) max(0f, sample - 0.05f) else 0f
            var height = (ln1p(level) / divisor).coerceIn(0f, 0.9f)
            // Движение и сглаживание адаптированы из Noctalia, MIT:
            // https://github.com/noctalia-dev/noctalia/blob/main/src/pipewire/pipewire_spectrum.cpp
            // Copyright (c) 2026 noctalia-dev; текст — docs/third-party/noctalia-LICENSE.
            if (height < previous[i]) {
                height = max(peaks[i] * (1f - falling[i] * falling[i] * (1.54f / 0.77f)), 0f)
                falling[i] += 0.04f
            } else {
                peaks[i] = height
                falling[i] = 0f
            }
            previous[i] = height
            values[i] = (values[i] * 0.77f + height * 0.23f).coerceIn(0f, 0.9f)
            if (values[i] < 0.0001f) values[i] = 0f
        }
    }
}

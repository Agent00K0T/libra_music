package ru.libra.music.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Звук проходит здесь раньше, чем попадает в колонки: столбики не должны опережать музыку. */
private const val OUTPUT_LATENCY_MS = 250

/**
 * Ответвление звука ExoPlayer для столбиков: разрешение на запись звука не нужно.
 * Сам спектр считает общий SpectrumAnalyzer (jvmSharedMain) — тот же, что у приложения для ПК.
 */
@OptIn(UnstableApi::class)
class SpectrumTap : TeeAudioProcessor.AudioBufferSink {
    private val analyzer = SpectrumAnalyzer(OUTPUT_LATENCY_MS)
    @Volatile private var channels = 0
    @Volatile private var encoding = C.ENCODING_INVALID

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        channels = channelCount
        this.encoding = encoding
        analyzer.reset(sampleRateHz)
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (analyzer.idle) return
        val ch = channels
        if (ch <= 0) return
        val data = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        analyzer.write {
            when (encoding) {
                C.ENCODING_PCM_16BIT -> while (data.remaining() >= 2 * ch) {
                    var l = 0f; var r = 0f
                    for (i in 0 until ch) {
                        val v = data.short / 32768f
                        if (i == 0) l = v
                        if (i == 1) r = v
                    }
                    push(l, if (ch > 1) r else l)
                }
                C.ENCODING_PCM_FLOAT -> while (data.remaining() >= 4 * ch) {
                    var l = 0f; var r = 0f
                    for (i in 0 until ch) {
                        val v = data.float
                        if (i == 0) l = v
                        if (i == 1) r = v
                    }
                    push(l, if (ch > 1) r else l)
                }
            }
        }
    }

    /** Заполняет оба массива полосами от низких к высоким. Вызывается из потока интерфейса. */
    fun read(left: FloatArray, right: FloatArray): Boolean = analyzer.read(left, right)
}

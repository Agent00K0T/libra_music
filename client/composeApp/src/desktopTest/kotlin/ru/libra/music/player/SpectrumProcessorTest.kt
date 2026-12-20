package ru.libra.music.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.math.PI
import kotlin.math.sin

class SpectrumProcessorTest {
    @Test
    fun suddenChangesMoveSmoothlyButRemainResponsive() {
        val processor = SpectrumProcessor(1)
        processor.process(floatArrayOf(20f))
        assertTrue(processor.values[0] in 0.20f..0.21f)
        repeat(5) { processor.process(floatArrayOf(20f)) }
        assertTrue(processor.values[0] > 0.4f)
        val before = processor.values[0]
        processor.process(null)
        assertTrue(kotlin.math.abs(before - processor.values[0]) < 0.1f)
    }

    @Test
    fun repeatedNotesProduceDistinctPeaks() {
        // Короткие удары с паузой, при обработке 60 кадров в секунду.
        for (period in listOf(30, 40)) {
            val processor = SpectrumProcessor(1)
            repeat(8) {
                repeat(4) { processor.process(floatArrayOf(20f)) }
                val peak = processor.values[0]
                repeat(period - 4) { processor.process(floatArrayOf(0f)) }
                val trough = processor.values[0]
                assertTrue(peak > 0.4f)
                assertTrue(trough < peak * 0.5f, "Пауза между ударами слишком незаметна")
            }
        }
    }

    @Test
    fun silentBandsStaySeparateFromActiveBand() {
        val processor = SpectrumProcessor(3)
        repeat(30) { processor.process(floatArrayOf(0f, 20f, 0f)) }
        assertTrue(processor.values[1] > 0.1f)
        assertEquals(0f, processor.values[0])
        assertEquals(0f, processor.values[2])
    }

    @Test
    fun channelsRetainTheirRelativeVolume() {
        val processor = SpectrumProcessor(4)
        repeat(120) { processor.process(floatArrayOf(10f, 20f, 1f, 2f)) }
        assertTrue(processor.values[1] > processor.values[3])
        assertTrue(processor.values.all { it in 0f..0.9f })
    }

    @Test
    fun silenceAndInvalidInputFadeWithoutSticking() {
        val processor = SpectrumProcessor(2)
        repeat(30) { processor.process(floatArrayOf(20f, 5f)) }
        assertTrue(processor.values[0] > 0.1f)
        repeat(200) { processor.process(null) }
        assertEquals(0f, processor.values[0])
        processor.process(floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY))
        assertTrue(processor.values.all { it == 0f })
    }

    @Test
    fun quietAndLoudTracksBothRemainVisible() {
        for (amplitude in listOf(1f, 100f)) {
            val processor = SpectrumProcessor(1)
            repeat(180) { processor.process(floatArrayOf(amplitude)) }
            assertTrue(processor.values[0] > 0.1f)
        }
    }

    @Test
    fun realStereoSamplesProduceDifferentChannels() {
        val analyzer = SpectrumAnalyzer(0)
        analyzer.reset(48000)
        analyzer.write {
            repeat(8192) { i ->
                val sample = sin(2 * PI * 1000 * i / 48000).toFloat()
                push(sample * 0.8f, sample * 0.1f)
            }
        }
        val left = FloatArray(32)
        val right = FloatArray(32)
        assertTrue(analyzer.read(left, right))
        val processor = SpectrumProcessor(64)
        repeat(60) { processor.process(left + right) }
        assertTrue(processor.values.sliceArray(0 until 32).max() > processor.values.sliceArray(32 until 64).max())
    }
}

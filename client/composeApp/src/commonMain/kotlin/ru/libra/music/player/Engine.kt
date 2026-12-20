package ru.libra.music.player


/** Трек для движка: что играть сейчас и что подгрузить следующим. */
data class EngineTrack(val id: String, val url: String, val title: String, val artist: String, val coverUrl: String, val durationMs: Long = 0)

/**
 * Звуковой движок платформы.
 * Android — Media3 ExoPlayer (+ MediaSession, фоновое воспроизведение).
 * Веб — HTMLAudioElement (+ Web Audio для спектра).
 * Следующий трек всегда передаётся заранее: он подгружается, пока играет текущий (старт без ожидания).
 */
interface AudioEngine {
    val positionMs: Long
    val durationMs: Long
    val isPlaying: Boolean

    /**
     * Намерение играть (playWhenReady / wantPlay): не меняется на короткой буферизации,
     * например при перемотке. На него смотрит кнопка плеера, чтобы не мигать; фактический
     * звук по-прежнему показывает [isPlaying] — на него смотрит учёт прослушивания.
     */
    val wantPlay: Boolean
    val isBuffering: Boolean

    /** Громкость 0..1 (для плавного затухания таймера сна). */
    var volume: Float

    fun setTracks(current: EngineTrack, next: EngineTrack?, startMs: Long = 0, play: Boolean = true)
    fun setNext(next: EngineTrack?)
    fun play()
    fun pause()
    fun seekTo(ms: Long)
    fun stop()

    /**
     * Амплитуды по логарифмическим полосам 20 Гц – 20 кГц для визуализатора (БПФ 4096, без нормировки на размер),
     * отдельно для левого и правого канала. В моно-записи каналы одинаковые. false — данных нет.
     */
    fun readSpectrum(left: FloatArray, right: FloatArray): Boolean = false

    var listener: EngineListener?
}

interface EngineListener {
    /** Текущий трек доиграл, и движок сам перешёл на заранее подгруженный следующий. */
    fun onAdvancedToNext()

    /** Текущий трек доиграл, следующего нет. */
    fun onEnded()

    fun onStateChanged()

    fun onError(message: String)

}

expect fun createEngine(): AudioEngine

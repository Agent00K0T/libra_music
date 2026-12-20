package ru.libra.music.player

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import javax.swing.SwingUtilities

/** JNA-интерфейс клиентского API libmpv (только нужные функции). */
private interface MpvApi : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer?): Int
    fun mpv_terminate_destroy(ctx: Pointer?)
    fun mpv_set_option_string(ctx: Pointer?, name: String, value: String): Int
    fun mpv_command(ctx: Pointer?, args: Pointer?): Int
    fun mpv_command_async(ctx: Pointer?, replyUserdata: Long, args: Pointer?): Int
    fun mpv_set_property_async(ctx: Pointer?, replyUserdata: Long, name: String, format: Int, data: Pointer?): Int
    fun mpv_observe_property(ctx: Pointer?, replyUserdata: Long, name: String, format: Int): Int
    fun mpv_wait_event(ctx: Pointer?, timeout: Double): Pointer?
    fun mpv_error_string(error: Int): String?
}

/** PulseAudio simple API: вывод звука, который прописал ao=pcm в FIFO (заодно — отвод для спектра). */
private interface PulseSimpleApi : Library {
    fun pa_simple_new(server: String?, name: String, dir: Int, dev: String?, streamName: String?, ss: Pointer?, map: Pointer?, attr: Pointer?, error: Pointer?): Pointer?
    fun pa_simple_write(s: Pointer?, data: ByteArray, bytes: Int, error: Pointer?): Int
    fun pa_simple_flush(s: Pointer?)
    fun pa_simple_free(s: Pointer?)
}

@Structure.FieldOrder("format", "rate", "channels")
internal class PaSampleSpec : Structure() {
    @JvmField var format: Int = 5 // PA_SAMPLE_FLOAT32LE (по pulse/sample.h этой системы)
    @JvmField var rate: Int = 48000
    @JvmField var channels: Byte = 2
}

private interface CLib : Library {
    fun setlocale(category: Int, locale: String): String?
}

private object MpvNative {
    val api: MpvApi = Native.load("mpv", MpvApi::class.java)
    // libmpv требует C-локаль для чисел: с ru_RU.UTF-8 mpv_create возвращает null (проверено тестом)
    val localeOk: Boolean = runCatching {
        Native.load("c", CLib::class.java).setlocale(1, "C") != null
    }.getOrDefault(false)
}

private const val MPV_FMT_STRING = 1
private const val MPV_FMT_FLAG = 3
private const val MPV_FMT_DOUBLE = 5
private const val MPV_EVENT_END_FILE = 7
private const val MPV_EVENT_FILE_LOADED = 8
private const val MPV_EVENT_PLAYBACK_RESTART = 21
private const val MPV_EVENT_PROPERTY_CHANGE = 22
private const val MPV_END_FILE_EOF = 0
private const val MPV_END_FILE_ERROR = 4

/**
 * Движок на libmpv: переходы ведём сами по
 * событию END_FILE, позицию и длительность спрашиваем у mpv.
 * Звук mpv пишет через ao=pcm в FIFO; поток читает сэмплы: в спектрометр и в PulseAudio (с громкостью).
 */
class MpvEngine : AudioEngine {
    private val api = MpvNative.api
    private var handle: Pointer? = null
    @Volatile private var curTrack: EngineTrack? = null
    @Volatile private var nextTrack: EngineTrack? = null
    @Volatile private var wanted = false
    @Volatile private var ended = false
    @Volatile private var loaded = false
    @Volatile private var pendingSeekMs = -1L
    @Volatile private var lastPosMs = 0L
    @Volatile private var lastDurMs = 0L
    @Volatile private var pausedFlag = false
    @Volatile private var pausedForCache = false
    @Volatile private var volumeValue = 1f
    override var listener: EngineListener? = null
    private val spectrum = SpectrumAnalyzer(100)
    @Volatile private var tapRate = 48000
    @Volatile private var tapChannels = 2
    @Volatile private var tapIsFloat = true
    private val commands = Executors.newSingleThreadExecutor { Thread(it, "libra-mpv-cmd").apply { isDaemon = true } }
    private var sinkPtr: Pointer? = null
    private var sinkRate = -1
    private var sinkChannels = -1
    @Volatile private var tapVersion = 0
    @Volatile private var sinkVersion = -1
    @Volatile private var tapReadBytes = 0L
    @Volatile private var tapWrittenBytes = 0L
    @Volatile private var tapWriteMs = 0L

    init {
        handle = api.mpv_create()
        if (handle != null) {
            api.mpv_set_option_string(handle, "vo", "null")
            api.mpv_set_option_string(handle, "gapless-audio", "no")
            // Без кэша mpv: с кэшем перемотка на недокачанное место дочитывается по порядку (11,8 с при 150 КБ/с),
            // а без него демuxер сразу просит диапазон с нового места — там докачка прыжком (MediaCache)
            api.mpv_set_option_string(handle, "cache", "no")
            // Потолок опережающего чтения demuxer: без него после перемотки он читает ~1,4 МБ вперёд,
            // прежде чем начнётся звук (замер на медленной сети: 9,4 с из 11,8)
            api.mpv_set_option_string(handle, "demuxer-max-bytes", "65536")
            api.mpv_set_option_string(handle, "demuxer-readahead-secs", "0")
            api.mpv_set_option_string(handle, "audio-buffer", "0")
            val fifo = tapFifo()
            api.mpv_set_option_string(handle, "ao", "pcm")
            api.mpv_set_option_string(handle, "ao-pcm-file", fifo.absolutePath)
            api.mpv_set_option_string(handle, "ao-pcm-waveheader", "no")
            api.mpv_set_option_string(handle, "ao-pcm-append", "yes")
            api.mpv_set_option_string(handle, "audio-format", "float")
            val err = api.mpv_initialize(handle)
            api.mpv_observe_property(handle, 1, "time-pos", MPV_FMT_DOUBLE)
            api.mpv_observe_property(handle, 2, "duration", MPV_FMT_DOUBLE)
            api.mpv_observe_property(handle, 3, "pause", MPV_FMT_FLAG)
            api.mpv_observe_property(handle, 4, "paused-for-cache", MPV_FMT_FLAG)
            // Параметры звука для отвода тоже событиями: синхронные запросы с событийного потока
            // встают за ядром на секунды и задерживают переходы (замер 1.5, журнал 26)
            api.mpv_observe_property(handle, 5, "audio-params/samplerate", 4) // MPV_FORMAT_INT64
            api.mpv_observe_property(handle, 6, "audio-params/channel-count", 4)
            api.mpv_observe_property(handle, 7, "audio-params/format", MPV_FMT_STRING)
            Thread({ eventLoop() }, "libra-mpv-events").apply { isDaemon = true; start() }
            Thread({ tapReaderLoop(fifo) }, "libra-mpv-tap").apply { isDaemon = true; start() }
            Thread({ tapWriterLoop() }, "libra-mpv-tapwr").apply { isDaemon = true; start() }
        }
    }

    private fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)

    private fun tapFifo(): File {
        val f = File(ru.libra.music.Dirs.cache, "mpv-tap.fifo")
        if (!f.exists()) {
            f.parentFile?.mkdirs()
            runCatching { ProcessBuilder("mkfifo", f.absolutePath).start().waitFor() }
        }
        return f
    }

    /** Кусок PCM из FIFO. Читатель кладёт в очередь, писатель кормит спектр и пишет в PulseAudio. */
    private class TapChunk(val data: ByteArray, val frames: Int, val version: Int, val eof: Boolean = false)

    // Очередь развязывает два потока: читатель только опустошает FIFO (иначе ядро mpv встанет на записи),
    // писатель может блокироваться в PulseAudio, не держа ядро. Переполнение = давление на ядро, как раньше.
    private val tapQueue = java.util.concurrent.ArrayBlockingQueue<TapChunk>(6)

    // Выход глушится сразу на нашей стороне: ядро mpv применяет паузу/смену с опозданием до ~2 с (поток
    // звука упирается в буфер), а без глушения в это время играет хвост прежнего трека (замер 1.5, журнал 28).
    // Режимы: 0 — слышно; 1 — пауза: читатель FIFO останавливается, поток звука mpv встаёт на месте
    // (иначе при выбрасывании кусков он гоняется вперёд с позицией, журнал 29); 2 — смена трека:
    // читатель быстро выгребает FIFO, чтобы ядро скорее применило loadfile.
    @Volatile private var gateMode = 2
    @Volatile private var loadGen = 0
    // Какой трек реально загружен в mpv (ставится по FILE_LOADED в событийном потоке): события конца
    // ЧУЖОГО файла (прежний трек доигрывает при смене) нельзя считать концом текущего — иначе каскад (журнал 30)
    @Volatile private var loadedId: String? = null
    // После перемотки mpv ещё ~1,5 с докладывает старую позицию: не даём ползунку скакать назад (журнал 31)
    @Volatile private var seekTargetMs = -1L
    @Volatile private var seekGuardUntilMs = 0L
    // Перемотка ещё не применилась плеером: звук не открывать, иначе сначала сыграет кусок со старой позиции
    @Volatile private var seekPending = false
    // Воспроизведение реально началось (PLAYBACK_RESTART): до этого mpv докладывает позицию чтения демuxера,
    // и ползунок бежит во время загрузки вместо того чтобы стоять
    @Volatile private var started = false

    /** Поток-читатель: только выгребает PCM из FIFO в очередь, ничего больше не делает. */
    private fun tapReaderLoop(fifo: File) {
        val readBuf = ByteArray(16384)
        var pending = ByteArray(0)
        while (true) {
            try {
                FileInputStream(fifo).use { input ->
                    while (true) {
                        val n = input.read(readBuf)
                        if (n < 0) break
                        if (n == 0) continue
                        if (tapVersion != sinkVersion) {
                            // формат сменился посреди потока: хвост старого формата выбрасываем
                            sinkVersion = tapVersion
                            pending = ByteArray(0)
                        }
                        pending = if (pending.isEmpty()) readBuf.copyOf(n) else pending + readBuf.copyOf(n)
                        val ch = tapChannels.coerceIn(1, 8)
                        val frameSize = ch * if (tapIsFloat) 4 else 2
                        val frames = pending.size / frameSize
                        if (frames == 0) continue
                        val data = pending.copyOf(frames * frameSize)
                        pending = pending.copyOfRange(frames * frameSize, pending.size)
                        // Пауза: FIFO не выгребаем — поток звука mpv встанет на текущей позиции, а не умчится
                        while (gateMode == 1) {
                            try { Thread.sleep(15) } catch (_: InterruptedException) { return }
                        }
                        tapQueue.put(TapChunk(data, frames, tapVersion))
                        tapReadBytes += data.size.toLong()
                    }
                }
            } catch (t: Throwable) {
                try { Thread.sleep(200) } catch (_: InterruptedException) { return }
            }
            // FIFO закрылся (файл кончился/остановлен): писатель закроет sink после уже взятых кусков
            runCatching { tapQueue.put(TapChunk(ByteArray(0), 0, -1, eof = true)) }
        }
    }

    /** Поток-писатель: спектр + громкость + запись в PulseAudio. Блокировки здесь ядро mpv не трогают. */
    private fun tapWriterLoop() {
        val pulse = runCatching { Native.load("pulse-simple", PulseSimpleApi::class.java) }.getOrNull()
        var lastStatLog = System.currentTimeMillis()
        var wasAudible = false
        while (true) {
            val chunk = try {
                tapQueue.take()
            } catch (_: InterruptedException) {
                return
            }
            if (chunk.eof) {
                closeSink(pulse)
                wasAudible = false
                continue
            }
            if (chunk.version != tapVersion || gateMode != 0) {
                // Чужой кусок или выход заглушён (пауза/смена): выбрасываем и один раз сбрасываем буфер
                // PulseAudio, чтобы уже записанный звук не доигрывал хвост прежнего трека
                if (wasAudible) {
                    wasAudible = false
                    val s = sinkPtr
                    if (pulse != null && s != null) runCatching { pulse.pa_simple_flush(s) }
                }
                continue
            }
            wasAudible = true
            val t0 = System.nanoTime()
            try {
                processTapChunk(chunk.data, chunk.frames, tapChannels.coerceIn(1, 8), pulse)
            } catch (t: Throwable) {
                // Ошибка вывода/спектра не должна рвать FIFO: mpv получит EOF и пропустит трек
            }
            tapWrittenBytes += chunk.data.size.toLong()
            tapWriteMs += (System.nanoTime() - t0) / 1_000_000L
            val now = System.currentTimeMillis()
            if (now - lastStatLog >= 2000) {
                lastStatLog = now
                tapWriteMs = 0
            }
        }
    }

    private fun processTapChunk(data: ByteArray, frames: Int, ch: Int, pulse: PulseSimpleApi?) {
        if (!spectrum.idle) {
            spectrum.write {
                if (tapIsFloat) {
                    val fb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    repeat(frames) {
                        val l = if (fb.hasRemaining()) fb.get() else 0f
                        var r = l
                        if (ch > 1 && fb.hasRemaining()) r = fb.get()
                        if (ch > 2) repeat(ch - 2) { if (fb.hasRemaining()) fb.get() }
                        push(l, r)
                    }
                } else {
                    val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                    repeat(frames) {
                        val l = if (bb.hasRemaining()) bb.short / 32768f else 0f
                        var r = l
                        if (ch > 1 && bb.hasRemaining()) r = bb.short / 32768f
                        if (ch > 2) repeat(ch - 2) { if (bb.hasRemaining()) bb.short }
                        push(l, r)
                    }
                }
            }
        }
        val vol = volumeValue
        if (vol != 1f) {
            if (tapIsFloat) {
                val fb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                var idx = 0
                while (idx < fb.capacity()) { fb.put(idx, fb.get(idx) * vol); idx++ }
            } else {
                val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                while (bb.hasRemaining()) {
                    val v = (bb.short * vol).toInt().coerceIn(-32768, 32767).toShort()
                    bb.putShort(bb.position() - 2, v)
                }
            }
        }
        ensureSink(pulse)
        val sink = sinkPtr
        if (pulse != null && sink != null) {
            if (pulse.pa_simple_write(sink, data, data.size, null) != 0) {
                closeSink(pulse)
            }
        }
    }

    private fun ensureSink(pulse: PulseSimpleApi?) {
        if (pulse == null) return
        if (tapRate !in 8000..384000 || tapChannels !in 1..8) {
            return
        }
        if (sinkPtr != null && sinkRate == tapRate && sinkChannels == tapChannels) return
        closeSink(pulse)
        val spec = PaSampleSpec()
        spec.format = if (tapIsFloat) 5 else 3 // FLOAT32LE / S16LE по pulse/sample.h
        spec.rate = tapRate
        spec.channels = tapChannels.coerceIn(1, 8).toByte()
        spec.write()
        // pa_buffer_attr — 7 полей по 4 байта = 28; раньше выделяли 20, latencies читались из чужой памяти
        val attr = Memory(28)
        val latencyBytes = tapRate * tapChannels.coerceIn(1, 8) * (if (tapIsFloat) 4 else 2) / 10
        attr.setInt(0, -1) // maxlength
        attr.setInt(4, latencyBytes) // tlength
        attr.setInt(8, -1); attr.setInt(12, -1); attr.setInt(16, -1); attr.setInt(20, -1); attr.setInt(24, -1)
        val errPtr = Memory(4)
        sinkPtr = pulse.pa_simple_new(null, "Libra Music", 1, null, "Libra Music", spec.pointer, null, attr, errPtr)
        sinkRate = if (sinkPtr != null) tapRate else -1
        sinkChannels = if (sinkPtr != null) tapChannels else -1
    }

    private fun closeSink(pulse: PulseSimpleApi?) {
        val s = sinkPtr ?: return
        sinkPtr = null
        sinkRate = -1; sinkChannels = -1
        runCatching { pulse?.pa_simple_flush(s); pulse?.pa_simple_free(s) }
    }



    /** mpv не понимает file:/path с одной чертой (считает относительным путём) — отдаём обычный путь. */
    private fun playable(uri: String): String =
        if (uri.startsWith("file:")) runCatching { java.net.URI(uri).path }.getOrDefault(uri) else uri

    private fun command(vararg args: String) {
        // Только async: синхронный mpv_command ждёт завершения загрузки и держит очередь команд (замер 1.5)
        val h = handle ?: return
        val mem = Memory((args.size + 1) * Native.POINTER_SIZE.toLong())
        val strings = args.map { Memory((it.length + 1).toLong()).apply { setString(0, it) } }
        args.forEachIndexed { i, _ -> mem.setPointer(i * Native.POINTER_SIZE.toLong(), strings[i]) }
        mem.setPointer(args.size * Native.POINTER_SIZE.toLong(), null)
        api.mpv_command_async(h, 0, mem)
    }

    private fun setFlag(name: String, on: Boolean) {
        val h = handle ?: return
        val mem = Memory(4).apply { setInt(0, if (on) 1 else 0) }
        api.mpv_set_property_async(h, 0, name, MPV_FMT_FLAG, mem)
    }

    private fun eventLoop() {
        val h = handle ?: return
        while (true) {
            val ev = api.mpv_wait_event(h, 0.1) ?: continue
            when (ev.getInt(0)) {
                MPV_EVENT_END_FILE -> {
                    val data = ev.getPointer(16)
                    val reason = data?.getInt(0) ?: -1
                    val errCode = data?.getInt(4) ?: 0
                    onEndFile(reason, errCode)
                }
                MPV_EVENT_FILE_LOADED -> {
                    loaded = true
                    loadedId = curTrack?.id
                    val ms = pendingSeekMs
                    // Со стартовой перемоткой звук глушим до PLAYBACK_RESTART, чтобы не играл кусок с начала
                    gateMode = if (!wanted) 1 else if (ms >= 0 || seekPending) 2 else 0
                    if (ms >= 0) {
                        pendingSeekMs = -1
                        noteSeekJumpTo(ms)
                        commands.execute { command("seek", (ms / 1000.0).toString(), "absolute") }
                    }
                    ui { listener?.onStateChanged() }
                }
                MPV_EVENT_PLAYBACK_RESTART -> {
                    started = true
                    // Перемотка применилась (или старт после загрузки): открываем звук обратно
                    seekPending = false
                    MediaCache.clearSeekJump(curTrack)
                    if (wanted && gateMode == 2) gateMode = 0
                }
                MPV_EVENT_PROPERTY_CHANGE -> {
                    // В mpv_event_property поле data — УКАЗАТЕЛЬ на значение, а не само значение:
                    // сначала разыменовать (data+16), потом читать по формату. format==NONE — значения нет.
                    val data = ev.getPointer(16)
                    val valPtr = data?.getPointer(16)
                    if (data != null && valPtr != null && data.getInt(8) != 0) {
                        when (ev.getLong(8)) {
                            1L -> {
                                val v = valPtr.getDouble(0)
                                // До FILE_LOADED позицию не обновляем: иначе во время загрузки ползунок
                                // бежит от прежнего/зондируемого трека, а потом встаёт в ноль
                                if (loaded && started && v.isFinite() && v >= 0 && !pausedForCache) {
                                    val p = (v * 1000).toLong()
                                    val guarding = seekPending && System.currentTimeMillis() < seekGuardUntilMs && p < seekTargetMs - 2000
                                    if (!guarding) lastPosMs = p
                                }
                            }
                            2L -> { val v = valPtr.getDouble(0); if (v.isFinite() && v > 0) lastDurMs = (v * 1000).toLong() }
                            3L -> {
                                val v = valPtr.getInt(0) != 0
                                pausedFlag = v
                            }
                            4L -> {
                                val v = valPtr.getInt(0) != 0
                                pausedForCache = v
                            }
                            // Параметры звука отвода — только событиями, без синхронных запросов (см. init)
                            5L -> { val v = valPtr.getLong(0); if (v in 8000..384000 && v.toInt() != tapRate) { tapRate = v.toInt(); tapVersion++; spectrum.reset(tapRate) } }
                            6L -> { val v = valPtr.getLong(0); if (v in 1..8 && v.toInt() != tapChannels) { tapChannels = v.toInt(); tapVersion++ } }
                            7L -> {
                                val s = valPtr.getPointer(0)?.getString(0)
                                val f = s == null || s.contains("float")
                                if (f != tapIsFloat) { tapIsFloat = f; tapVersion++ }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun onEndFile(reason: Int, errCode: Int) {
        if (loadedId != curTrack?.id) {
            // Конец файла, который уже не текущий (прежний доиграл при смене трека): не наш переход
            return
        }
        when (reason) {
            MPV_END_FILE_EOF -> {
                if (lastDurMs > 0 && lastPosMs < lastDurMs - 5000 && lastPosMs < lastDurMs * 9 / 10) {
                    // Преждевременный конец (обрыв недокачанного потока): не листаем очередь каскадом
                    ended = true
                    ui { listener?.onError("Не удалось воспроизвести трек") }
                    return
                }
                val n = nextTrack
                if (wanted && n != null) {
                    curTrack = n
                    nextTrack = null
                    ended = false
                    loaded = false
                    started = false
                    lastPosMs = 0
                    MediaCache.focus(n, null)
                    commands.execute {
                        // Сразу играем с того, что успеет скачаться: MediaCache отдаёт по мере загрузки,
                        // перемотка на недокачанное место докачивает прыжком туда
                        if (curTrack?.id == n.id) command("loadfile", playable(MediaCache.localUrl(n)), "replace")
                    }
                    ui { listener?.onAdvancedToNext() }
                } else {
                    ended = true
                    ui { listener?.onEnded() }
                }
            }
            MPV_END_FILE_ERROR -> {
                ended = true
                ui { listener?.onError("Не удалось воспроизвести трек") }
            }
            else -> Unit // STOP и прочие — не наш переход
        }
    }

    // Значения только из кэша событий PROPERTY_CHANGE: синхронные запросы к mpv с UI-потока
    // блокируют интерфейс, когда ядро занято записью звука в FIFO (замер 1.5, зависание)
    override val positionMs: Long
        get() {
            // Во время буферизации mpv докладывает демuxer-позицию (сколько прочитано), а не слышимую:
            // ползунок не должен бежать и потом вставать в 0 — держим последнее значение
            return lastPosMs
        }

    override val durationMs: Long get() = if (loaded) lastDurMs else 0

    override val isPlaying: Boolean get() = wanted && started && !ended && !pausedFlag
    override val wantPlay: Boolean get() = wanted && !ended
    // Пока первый кадр не вышел (started=false) или ядро ждёт данные — это буферизация: интерфейс показывает спиннер
    override val isBuffering: Boolean get() = wanted && !ended && (!started || pausedForCache)

    override var volume: Float
        get() = volumeValue
        set(v) {
            // громкость применяет поток отвода при записи в PulseAudio (mpv держим на 100)
            volumeValue = v.coerceIn(0f, 1f)
        }

    override fun setTracks(current: EngineTrack, next: EngineTrack?, startMs: Long, play: Boolean) {
        curTrack = current
        nextTrack = next
        tapVersion++ // очередь отвода: куски прежнего трека писатель выбросит, а не доиграет в новый
        gateMode = 2 // выход заглушён до FILE_LOADED нового трека: хвост прежнего не доигрывает
        ended = false
        loaded = false
        started = false
        pendingSeekMs = if (startMs > 0) startMs else -1
        lastPosMs = startMs.coerceAtLeast(0)
        wanted = play
        setFlag("pause", !play)
        MediaCache.focus(current, next)
        val gen = ++loadGen
        commands.execute {
            // Прежний файл останавливаем сразу: иначе при заглушённом выходе он гоняется до конца
            // и его EOF путается с концом нового трека (журнал 30)
            if (gen == loadGen) command("stop")
            // Играем сразу с того, что успеет скачаться (MediaCache отдаёт по мере загрузки);
            // перемотка на недокачанное место докачивает прыжком именно туда
            if (gen == loadGen) command("loadfile", playable(MediaCache.localUrl(current)), "replace")
        }
        listener?.onStateChanged()
    }

    override fun setNext(next: EngineTrack?) {
        nextTrack = next
        curTrack?.let { MediaCache.focus(it, next) }
    }

    override fun play() {
        wanted = true
        ended = false
        gateMode = if (seekPending) 2 else 0
        setFlag("pause", false)
        listener?.onStateChanged()
    }

    override fun pause() {
        lastPosMs = positionMs
        wanted = false
        gateMode = 1
        tapVersion++ // очередь отвода сбрасывается: звук замолкает сразу, а не доигрывает буфер
        setFlag("pause", true)
        listener?.onStateChanged()
    }

    override fun seekTo(ms: Long) {
        tapVersion++ // до перемотки звук из очереди не нужен: писатель выбросит куски старой позиции
        seekTargetMs = ms
        seekGuardUntilMs = System.currentTimeMillis() + 15000
        seekPending = true
        started = false
        lastPosMs = ms
        // Быстро выгребаем FIFO (режим 2), чтобы поток звука не держал перемотку до ~1,5 с (журнал 31);
        // звук откроется по PLAYBACK_RESTART
        if (wanted && loaded && pendingSeekMs < 0) gateMode = 2
        spectrum.reset(tapRate)
        val jumpPos = noteSeekJumpTo(ms)
        val jumped = jumpPos >= 0
        if (!loaded || pendingSeekMs >= 0) pendingSeekMs = ms
        else if (jumped) {
            // Перемотка за скачанное: seek демuxера по HTTP дочитывает файл до конца (замер в журнале 8).
            // Перезапуск файла со стартом: демuxер зондирует с нуля (уже скачано) и садится точно по Xing-таблице.
            val gen2 = ++loadGen
            loaded = false
            commands.execute {
                // Сначала первые байты прыжка: иначе demuxer встанет в нулевую дыру (Ogg умирает от неё)
                val t0 = curTrack
                if (gen2 == loadGen && t0 != null) {
                    MediaCache.awaitJumpData(t0, jumpPos) { gen2 != loadGen }
                }
                if (gen2 == loadGen) {
                    command("stop")
                    val t = curTrack
                    // Файл кэша напрямую: перемотка в нём мгновенная, докачка прыжком уже идёт туда же
                    val path = t?.let { MediaCache.partPath(it) } ?: t?.let { playable(MediaCache.localUrl(it)) }
                    if (path != null) command("loadfile", path, "replace", "-1", "start=${ms / 1000.0}")
                }
            }
        }
        else commands.execute { command("seek", (ms / 1000.0).toString(), "absolute") }
        listener?.onStateChanged() // спиннер сразу, а не по следующему тику контроллера
    }

    /** Перемотка за скачанное: докачка прыжком к месту перемотки (оценку байта даёт длительность и размер). */
    private fun noteSeekJumpTo(ms: Long): Long {
        if (!loaded) return -1L // длительность ещё от прежнего трека; для pending-перемотки вызовут на FILE_LOADED
        val t = curTrack ?: return -1L
        val dur = if (lastDurMs > 0) lastDurMs else durationMs
        val total = MediaCache.totalOf(t)
        if (dur <= 0 || total < 0) return -1L
        val bytePos = total * ms / dur
        return if (MediaCache.noteSeekJump(t, bytePos)) bytePos else -1L
    }

    override fun readSpectrum(left: FloatArray, right: FloatArray): Boolean = spectrum.read(left, right)

    override fun stop() {
        gateMode = 1
        loadedId = null
        loadGen++
        wanted = false
        ended = false
        loaded = false
        curTrack = null
        nextTrack = null
        commands.execute { command("stop") }
    }
}

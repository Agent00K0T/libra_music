package ru.libra.music.player

import kotlinx.browser.document
import org.w3c.dom.HTMLAudioElement

// ---- Web Audio: анализатор спектра для визуализатора (через JS, т. к. в kotlinx-browser нет типов Web Audio)
/** Web Audio: звук идёт в колонки напрямую и ответвляется в два анализатора спектра, левый и правый канал. */
private fun jsAudioAttach(audio: HTMLAudioElement): JsAny = js("""{
    const Ctx = window.AudioContext || window.webkitAudioContext;
    if (!window.__libraCtx) window.__libraCtx = new Ctx();
    const ctx = window.__libraCtx;
    if (!window.__libraTap) {
        // один на оба <audio>; узел приводит моно к двум каналам, иначе правая половина была бы пуста
        const tap = ctx.createGain();
        tap.channelCount = 2; tap.channelCountMode = 'explicit'; tap.channelInterpretation = 'speakers';
        const split = ctx.createChannelSplitter(2);
        tap.connect(split);
        // сглаживание делает SpectrumProcessor, анализаторам оно не нужно
        window.__libraAn = [0, 1].map(ch => {
            const an = ctx.createAnalyser();
            an.fftSize = 4096; an.smoothingTimeConstant = 0;
            split.connect(an, ch);
            return an;
        });
        window.__libraDb = new Float32Array(window.__libraAn[0].frequencyBinCount);
        window.__libraTap = tap;
    }
    const src = ctx.createMediaElementSource(audio);
    src.connect(ctx.destination);
    src.connect(window.__libraTap);
    return src;
}""")

/** Амплитуды логарифмических полос в window.__libraBands (те же полосы, что computeAnalysisBandBins у Noctalia). false — анализатора ещё нет. */
private fun jsComputeBands(count: Int): Boolean = js("""{
    const list = window.__libraAn;
    if (!list) return false;
    const db = window.__libraDb;
    if (!window.__libraBands || window.__libraBands[0].length !== count) window.__libraBands = [new Float32Array(count), new Float32Array(count)];
    const rate = window.__libraCtx.sampleRate;
    const ratio = Math.min(20000, rate / 2) / 20;
    list.forEach((an, ch) => {
        an.getFloatFrequencyData(db);
        const size = an.fftSize;
        // анализатор отдаёт децибелы амплитуды, делённой на размер БПФ; возвращаем обратно
        const mag = b => { const v = db[b]; return isFinite(v) ? Math.pow(10, v / 20) * size : 0; };
        const out = window.__libraBands[ch];
        for (let i = 0; i < count; i++) {
            const freq = 20 * Math.pow(ratio, i / Math.max(1, count - 1));
            const bin = Math.min(Math.max(freq * size / rate, 1), db.length - 1);
            const low = Math.floor(bin);
            const high = Math.min(low + 1, db.length - 1);
            out[i] = mag(low) + (mag(high) - mag(low)) * (bin - low);
        }
    });
    return true;
}""")

private fun jsBand(ch: Int, i: Int): Double = js("window.__libraBands[ch][i]")

private fun jsResume(): Unit = js("{ if (window.__libraCtx && window.__libraCtx.state === 'suspended') window.__libraCtx.resume(); }")

private fun jsSetMediaSession(title: String, artist: String, art: String): Unit = js("""{
    if ('mediaSession' in navigator) navigator.mediaSession.metadata = new MediaMetadata({ title: title, artist: artist,
        artwork: art ? [{ src: art, sizes: '800x800' }] : [] });
}""")

private fun jsSetPositionState(a: HTMLAudioElement): Unit = js("""{
    if (!('mediaSession' in navigator) || !isFinite(a.duration) || a.duration <= 0) return;
    navigator.mediaSession.setPositionState({ duration: a.duration, playbackRate: a.playbackRate,
        position: Math.min(a.currentTime, a.duration) });
}""")

private fun jsBindMediaKeys(onPlay: () -> Unit, onPause: () -> Unit, onNext: () -> Unit, onPrev: () -> Unit, onSeek: (Double) -> Unit): Unit = js("""{
    if (!('mediaSession' in navigator)) return;
    navigator.mediaSession.setActionHandler('play', () => onPlay());
    navigator.mediaSession.setActionHandler('pause', () => onPause());
    navigator.mediaSession.setActionHandler('nexttrack', () => onNext());
    navigator.mediaSession.setActionHandler('previoustrack', () => onPrev());
    // перемотка из системы (виджет, шторка); без обработчика она не доходит до плеера
    navigator.mediaSession.setActionHandler('seekto', (details) => { if (isFinite(details.seekTime)) onSeek(details.seekTime); });
}""")

/**
 * Веб-движок: два элемента <audio> — текущий и следующий (следующий подгружается заранее,
 * переход без паузы на загрузку). Спектр для визуализатора — анализаторы Web Audio.
 */
class WebEngine : AudioEngine {
    private var cur = newAudio()
    private var nxt = newAudio()
    private var nextTrack: EngineTrack? = null
    private var curTrack: EngineTrack? = null
    private val chains = HashMap<HTMLAudioElement, JsAny>()
    override var listener: EngineListener? = null

    init {
        jsBindMediaKeys({ PlayerController.play() }, { PlayerController.pause() }, { PlayerController.next() }, { PlayerController.previous() },
            { sec -> cur.currentTime = sec })
    }

    private fun newAudio(): HTMLAudioElement {
        val a = document.createElement("audio") as HTMLAudioElement
        a.preload = "auto"
        a.crossOrigin = "anonymous"
        a.addEventListener("ended", { if (a === cur) onEndedInternal() })
        a.addEventListener("playing", { listener?.onStateChanged() })
        a.addEventListener("pause", { listener?.onStateChanged() })
        a.addEventListener("error", { if (a === cur) listener?.onError("Не удалось воспроизвести трек") })
        // система показывает позицию сама и узнаёт о ней только отсюда
        listOf("durationchange", "seeked", "play", "pause", "ratechange").forEach { event ->
            a.addEventListener(event, { if (a === cur) jsSetPositionState(a) })
        }
        return a
    }

    private fun onEndedInternal() {
        val n = nextTrack
        if (n == null) { listener?.onEnded(); return }
        val old = cur
        cur = nxt; nxt = old
        jsSetPositionState(cur)
        curTrack = n; nextTrack = null
        attachAudio(cur)
        cur.play()
        jsSetMediaSession(n.title, n.artist, n.coverUrl)
        listener?.onAdvancedToNext()
    }

    override val positionMs: Long get() = (cur.currentTime * 1000).toLong()
    override val durationMs: Long get() = cur.duration.let { if (it.isNaN() || it.isInfinite()) 0L else (it * 1000).toLong() }
    override val isPlaying: Boolean get() = !cur.paused && !cur.ended
    override val wantPlay: Boolean get() = !cur.paused && !cur.ended
    override val isBuffering: Boolean get() = cur.readyState < 3 && !cur.paused
    override var volume: Float
        get() = cur.volume.toFloat()
        set(v) { cur.volume = v.toDouble().coerceIn(0.0, 1.0) }

    override fun setTracks(current: EngineTrack, next: EngineTrack?, startMs: Long, play: Boolean) {
        cur.pause()
        curTrack = current
        cur.src = current.url
        cur.currentTime = startMs / 1000.0
        attachAudio(cur)
        if (play) { jsResume(); cur.play() }
        jsSetMediaSession(current.title, current.artist, current.coverUrl)
        setNext(next)
    }

    override fun setNext(next: EngineTrack?) {
        nextTrack = next
        if (next != null && nxt.src != next.url) { nxt.src = next.url; nxt.load() }
    }

    override fun play() { jsResume(); cur.play() }
    override fun pause() = cur.pause()
    override fun seekTo(ms: Long) { cur.currentTime = ms / 1000.0 }
    override fun stop() { cur.pause(); cur.currentTime = 0.0 }

    override fun readSpectrum(left: FloatArray, right: FloatArray): Boolean {
        if (!jsComputeBands(left.size)) return false
        for (i in left.indices) { left[i] = jsBand(0, i).toFloat(); right[i] = jsBand(1, i).toFloat() }
        return true
    }

    /** Подключается один раз на элемент: повторно браузер не разрешит. */
    private fun attachAudio(a: HTMLAudioElement) {
        chains.getOrPut(a) { jsAudioAttach(a) }
    }
}

actual fun createEngine(): AudioEngine = WebEngine()

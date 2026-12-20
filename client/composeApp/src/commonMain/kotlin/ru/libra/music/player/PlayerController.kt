package ru.libra.music.player

import ru.libra.music.data.json
import ru.libra.music.LibraryCache
import kotlinx.serialization.Serializable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.libra.music.Platform
import ru.libra.music.Prefs
import ru.libra.music.data.Api
import ru.libra.music.data.ReplayGainInfo
import ru.libra.music.data.Song
import kotlin.math.pow

private const val QUEUE_FILE = "queue"
private const val QUEUE_POSITION = "queue_position"
private const val POSITION_SAVE_MS = 10_000L
private const val MAX_RETRIES = 3
private const val RETRY_DELAY_MS = 1500L
private const val SHUFFLE_QUEUE = 50
private const val SHUFFLE_STEP = 40

@Serializable
private data class SavedQueue(val ids: List<String>, val index: Int, val source: String, val title: String)

enum class RepeatMode { OFF, ALL, ONE }

/** Режим выравнивания громкости ReplayGain (по умолчанию отключён). */
enum class ReplayGainMode(val key: String) {
    OFF("off"), TRACK("track"), ALBUM("album");
    companion object {
        fun fromKey(raw: String?): ReplayGainMode = entries.firstOrNull { it.key == raw } ?: OFF
    }
}

data class SleepTimer(val endsAt: Long? = null, val endOfTrack: Boolean = false) {
    val active get() = endsAt != null || endOfTrack
}

/** У каждой копии трека в очереди свой ключ, который сохраняется при перестановке. */
data class QueueEntry(val key: Long, val song: Song)

data class PlayerState(
    val queue: List<QueueEntry> = emptyList(),
    val index: Int = -1,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val durationMs: Long = 0,
    val repeat: RepeatMode = RepeatMode.OFF,
    val shuffled: Boolean = false,
    val source: String = "",
    val sourceTitle: String = "",
    val sleep: SleepTimer = SleepTimer(),
    val error: String? = null,
) {
    val current: Song? get() = queue.getOrNull(index)?.song
    val hasNext: Boolean get() = index + 1 < queue.size || repeat == RepeatMode.ALL
}

/**
 * Очередь и управление воспроизведением (общий код для Android и веба).
 * Перемешивание делается на устройстве: список треков здесь уже есть. Для всей библиотеки очередь дополняется частями,
 * когда до конца остаётся меньше 10 треков, иначе она каждый раз сохранялась бы целиком.
 */
object PlayerController : EngineListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val engine: AudioEngine by lazy { createEngine().also { it.listener = this } }
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    var api: Api? = null
        set(value) { field = value; tracker.flush() }

    val tracker = PlayTracker(scope) { api }

    // последний фактический звук по движку: для учёта прослушивания, в отличие от
    // намерения играть в состоянии — при перемотке звук кратковременно прерывается
    private var sounding = false

    // перемешанная вся библиотека: в очереди часть, остальное добавляется по мере прослушивания
    private var shuffleRest: List<Song> = emptyList()
    private var unshuffled: List<QueueEntry>? = null
    private var nextQueueKey = 0L

    private fun newEntries(songs: List<Song>): List<QueueEntry> =
        songs.map { QueueEntry(nextQueueKey++, it) }

    /** Мобильная экономия: 0 — оригинал, иначе битрейт перекодирования Navidrome. */
    var maxBitRate: Int = Prefs.get("max_bitrate")?.toIntOrNull() ?: 0

    /** Режим выравнивания громкости (по умолчанию OFF). */
    var replayGainMode: ReplayGainMode = ReplayGainMode.fromKey(Prefs.get("replaygain_mode"))
        private set
    private val replayGainCache = mutableMapOf<String, ReplayGainInfo>()
    private val replayGainRequested = mutableSetOf<String>()
    private var sleepVolume: Float = 1f

    fun setReplayGainMode(mode: ReplayGainMode) {
        replayGainMode = mode
        Prefs.set("replaygain_mode", mode.key)
        val st = _state.value
        applyVolume()
        if (mode != ReplayGainMode.OFF) {
            fetchReplayGain(st.current, nextIndex(st)?.let { st.queue[it].song })
        }
    }

    private fun gainFactorFor(song: Song?): Float {
        if (replayGainMode == ReplayGainMode.OFF || song == null) return 1f
        val info = replayGainCache[song.id] ?: return 1f
        val (gainDb, peak) = when (replayGainMode) {
            ReplayGainMode.OFF -> return 1f
            ReplayGainMode.TRACK -> (info.trackGain ?: info.albumGain) to (info.trackPeak ?: info.albumPeak)
            ReplayGainMode.ALBUM -> (info.albumGain ?: info.trackGain) to (info.albumPeak ?: info.trackPeak)
        }
        val db = gainDb ?: return 1f
        var linear = 10.0.pow(db / 20.0).toFloat()
        if (peak != null && peak > 0.0 && linear * peak.toFloat() > 1f) {
            linear = (1.0 / peak).toFloat()
        }
        return linear.coerceIn(0.05f, 1f)
    }

    private fun applyVolume() {
        engine.volume = (sleepVolume * gainFactorFor(_state.value.current)).coerceIn(0f, 1f)
    }

    private fun fetchReplayGain(current: Song?, next: Song?) {
        if (replayGainMode == ReplayGainMode.OFF) return
        val a = api ?: return
        val missing = listOfNotNull(current?.id, next?.id)
            .distinct()
            .filter { it !in replayGainCache && replayGainRequested.add(it) }
        if (missing.isEmpty()) return
        scope.launch {
            val loaded = a.replayGain(missing)
            replayGainCache.putAll(loaded)
            if (loaded.containsKey(_state.value.current?.id)) applyVolume()
        }
    }

    private var failures = 0
    private var failed = false

    private val _position = MutableStateFlow(0L)
    /** Позиция отдельно от [state]: она меняется постоянно, а экранам с кнопками и списками до неё нет дела. */
    val position: StateFlow<Long> = _position

    /**
     * id играющего трека отдельно от [state]: строки списков следят только за ним и не пересобираются
     * при паузе, буферизации и правке очереди.
     */
    val currentId: StateFlow<String?> = _state.map { it.current?.id }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Локальные файлы скачанного «Любимого» (Android): id → file:// */
    var localFiles: (String) -> String? = { null }

    init {
        scope.launch {
            while (isActive) {
                delay(500)
                tick()
            }
        }
        // очередь пишется после паузы в смене треков: при быстром листании лишних записей нет
        scope.launch {
            _state.map { it.queue to it.index }
                .distinctUntilChanged { a, b -> a.first === b.first && a.second == b.second }
                .drop(1)
                .collectLatest { delay(1000); saveQueue() }
        }
    }

    // ------------------------------------------------------------ очередь между запусками

    private var lastPositionSave = 0L
    private var restoreDone = false

    private suspend fun saveQueue() {
        val st = _state.value
        if (st.queue.isEmpty()) return
        val saved = SavedQueue(st.queue.map { it.song.id }, st.index, st.source, st.sourceTitle)
        savePosition()
        val text = withContext(Dispatchers.Default) { json.encodeToString(SavedQueue.serializer(), saved) }
        runCatching { LibraryCache.write(QUEUE_FILE, text) }
    }

    private fun savePosition() {
        lastPositionSave = Platform.nowMs()
        Prefs.set(QUEUE_POSITION, _position.value.toString())
    }

    /**
     * Вернуть прошлую очередь на паузе (один раз, когда список треков уже есть).
     * Перемешивание всей библиотеки возвращается только загруженной частью: окно на сервере могло устареть.
     */
    suspend fun restoreQueue(library: List<Song>) {
        if (restoreDone) return
        restoreDone = true
        if (_state.value.current != null) return
        val text = runCatching { LibraryCache.read(QUEUE_FILE) }.getOrNull() ?: return
        val startMs = Prefs.get(QUEUE_POSITION)?.toLongOrNull() ?: 0
        val restored = withContext(Dispatchers.Default) {
            runCatching {
                val saved = json.decodeFromString(SavedQueue.serializer(), text)
                val byId = library.associateBy { it.id }
                val keptBefore = saved.ids.take(saved.index).count { it in byId }
                val currentKept = saved.ids.getOrNull(saved.index) in byId
                Triple(saved, saved.ids.mapNotNull { byId[it] }, if (currentKept) keptBefore else -1)
            }.getOrNull()
        } ?: return
        val (saved, queue, index) = restored
        // текущего трека больше нет в библиотеке: начать с ближайшего и с начала
        val at = if (index >= 0) index else 0
        if (queue.isEmpty() || _state.value.current != null) return
        val entries = newEntries(queue)
        _state.update { it.copy(queue = entries, index = at.coerceIn(0, queue.lastIndex), source = saved.source, sourceTitle = saved.title) }
        startCurrent(play = false, startMs = if (index >= 0) startMs else 0)
    }

    private fun tick() {
        val st = _state.value
        if (st.current == null) return
        // учёт прослушивания — по фактическому звуку, кнопка/состояние — по намерению играть:
        // при перемотке движок уходит в буферизацию, и кнопка не должна мигать play/pause
        val playing = engine.isPlaying
        if (playing != sounding) { tracker.onPlaying(playing); sounding = playing }
        _position.value = engine.positionMs
        if (playing && Platform.nowMs() - lastPositionSave >= POSITION_SAVE_MS) savePosition()
        _state.update {
            it.copy(playing = engine.wantPlay, buffering = engine.isBuffering,
                durationMs = engine.durationMs.takeIf { d -> d > 0 } ?: (it.current?.duration?.times(1000L) ?: 0))
        }
        // таймер сна: последние 10 секунд — плавное затухание
        st.sleep.endsAt?.let { end ->
            val left = end - Platform.nowMs()
            if (left <= 0) {
                pause(); sleepVolume = 1f; applyVolume()
                _state.update { it.copy(sleep = SleepTimer()) }
            } else if (left < 10_000) {
                sleepVolume = (left / 10_000f).coerceIn(0f, 1f); applyVolume()
            }
        }
        if (shuffleRest.isNotEmpty() && st.queue.size - st.index < 10) extendShuffle()
        if (playing) failures = 0
    }

    private fun trackFor(s: Song): EngineTrack {
        val a = api!!
        val url = localFiles(s.id) ?: a.streamUrl(s.id, maxBitRate, if (maxBitRate > 0) "opus" else "raw")
        return EngineTrack(s.id, url, s.title, s.artistLine, a.coverUrl(s.coverArt, 800), s.duration * 1000L)
    }

    private fun nextIndex(st: PlayerState): Int? = when {
        st.repeat == RepeatMode.ONE -> st.index
        st.index + 1 < st.queue.size -> st.index + 1
        st.repeat == RepeatMode.ALL && st.queue.isNotEmpty() && !st.shuffled -> 0
        else -> null
    }

    private fun startCurrent(play: Boolean = true, startMs: Long = 0) {
        val st = _state.value
        val cur = st.current ?: return
        failures = 0
        failed = false
        val next = nextIndex(st)?.let { st.queue[it].song }
        sleepVolume = 1f
        applyVolume()
        fetchReplayGain(cur, next)
        engine.setTracks(trackFor(cur), next?.let(::trackFor), startMs, play)
        tracker.start(cur, st.source, play)
        sounding = play
        _position.value = startMs
        _state.update { it.copy(error = null) }
    }

    // ------------------------------------------------------------ команды

    fun playList(songs: List<Song>, start: Int = 0, source: String = "", title: String = "", shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        shuffleRest = emptyList()
        val entries = newEntries(songs)
        unshuffled = if (shuffle) entries else null
        // полное случайное перемешивание, без правил
        val list = if (shuffle) entries.shuffled() else entries
        _state.update {
            it.copy(queue = list, index = if (shuffle) 0 else start.coerceIn(0, list.lastIndex), source = source,
                sourceTitle = title, shuffled = shuffle)
        }
        startCurrent()
    }

    /** Вся библиотека в случайном порядке: перестановка считается здесь, сервер не нужен. */
    fun shuffleLibrary(songs: List<Song>, title: String) {
        if (songs.isEmpty()) return
        val order = songs.shuffled()
        shuffleRest = order.drop(SHUFFLE_QUEUE)
        unshuffled = null
        val entries = newEntries(order.take(SHUFFLE_QUEUE))
        _state.update { it.copy(queue = entries, index = 0, source = "shuffle:library", sourceTitle = title, shuffled = true) }
        startCurrent()
    }

    private fun extendShuffle() {
        val part = shuffleRest.take(SHUFFLE_STEP)
        shuffleRest = shuffleRest.drop(SHUFFLE_STEP)
        val entries = newEntries(part)
        _state.update { it.copy(queue = it.queue + entries) }
        refreshNext()
    }

    /** Закрыть плеер: музыка останавливается, мини-плеер и уведомление исчезают. */
    fun closePlayer() {
        tracker.finish()
        engine.stop()
        shuffleRest = emptyList()
        unshuffled = null
        _position.value = 0
        _state.update { it.copy(queue = emptyList(), index = -1, playing = false, buffering = false, source = "", sourceTitle = "", shuffled = false, durationMs = 0) }
        Prefs.set(QUEUE_POSITION, null)
        scope.launch { runCatching { LibraryCache.delete(QUEUE_FILE) } }
    }

    fun toggle() = if (engine.wantPlay) pause() else play()

    fun play() {
        if (_state.value.current == null) return
        // после сбоя обычное «играть» ничего не сделает: файл надо загрузить заново
        if (failed) { failures = 0; reload(_position.value) } else engine.play()
        tracker.onPlaying(true)
    }

    fun pause() {
        engine.pause()
        tracker.onPlaying(false)
        _position.value = engine.positionMs
        savePosition()
    }

    fun next() {
        val st = _state.value
        val n = if (st.index + 1 < st.queue.size) st.index + 1 else if (st.repeat == RepeatMode.ALL) 0 else return
        tracker.finish()
        _state.update { it.copy(index = n) }
        startCurrent()
    }

    fun readSpectrum(left: FloatArray, right: FloatArray): Boolean = engine.readSpectrum(left, right)

    fun previous() {
        val st = _state.value
        val pos = minOf(engine.positionMs, _position.value)
        if (pos > 3000 || st.index == 0) {
            seekTo(0); return
        }
        tracker.finish()
        _state.update { it.copy(index = st.index - 1) }
        startCurrent()
    }

    fun jumpTo(i: Int) {
        if (i !in _state.value.queue.indices) return
        tracker.finish()
        _state.update { it.copy(index = i) }
        startCurrent()
    }

    fun seekTo(ms: Long) {
        engine.seekTo(ms)
        _position.value = ms
    }

    fun cycleRepeat() {
        _state.update { it.copy(repeat = RepeatMode.entries[(it.repeat.ordinal + 1) % RepeatMode.entries.size]) }
        refreshNext()
    }

    /** Перемешать текущую очередь / вернуть исходный порядок. */
    fun toggleShuffle() {
        val st = _state.value
        val current = st.queue.getOrNull(st.index) ?: return
        if (st.shuffled && shuffleRest.isEmpty()) {
            val orig = unshuffled ?: st.queue
            val index = orig.indexOfFirst { it.key == current.key }
                .takeIf { it >= 0 } ?: orig.indexOfFirst { it.song.id == current.song.id }.coerceAtLeast(0)
            _state.update { it.copy(queue = orig, index = index, shuffled = false) }
        } else if (!st.shuffled) {
            unshuffled = st.queue
            val rest = st.queue.filterIndexed { i, _ -> i != st.index }.shuffled()
            _state.update { it.copy(queue = listOf(current) + rest, index = 0, shuffled = true) }
        }
        refreshNext()
    }

    fun playNext(song: Song) = playNext(listOf(song))

    /** Несколько треков сразу за текущим, в том же порядке. */
    fun playNext(songs: List<Song>) {
        if (songs.isEmpty()) return
        val empty = _state.value.current == null
        val entries = newEntries(songs)
        _state.update { st ->
            if (empty) st.copy(queue = entries, index = 0)
            else st.copy(queue = st.queue.toMutableList().apply { addAll(st.index + 1, entries) })
        }
        if (empty) startCurrent() else refreshNext()
    }

    /** Трек удалён из библиотеки: убрать его из очереди. Если он играет, перейти к следующему. */
    fun removeSongs(ids: Set<String>) {
        val st = _state.value
        shuffleRest = shuffleRest.filter { it.id !in ids }
        if (st.queue.none { it.song.id in ids }) return
        val kept = st.queue.filter { it.song.id !in ids }
        if (kept.isEmpty()) { closePlayer(); return }
        val playingGone = st.current?.id in ids
        val index = st.queue.take(st.index).count { it.song.id !in ids }.coerceAtMost(kept.lastIndex)
        if (playingGone) tracker.finish()
        _state.update { it.copy(queue = kept, index = index) }
        if (playingGone) startCurrent(play = engine.wantPlay) else refreshNext()
    }

    fun enqueue(songs: List<Song>) {
        val empty = _state.value.current == null
        val entries = newEntries(songs)
        _state.update { it.copy(queue = it.queue + entries, index = if (empty) 0 else it.index) }
        if (empty) startCurrent() else refreshNext()
    }

    fun removeAt(i: Int) {
        val st = _state.value
        if (i == st.index || i !in st.queue.indices) return
        _state.update { it.copy(queue = it.queue.toMutableList().apply { removeAt(i) }, index = if (i < it.index) it.index - 1 else it.index) }
        refreshNext()
    }

    /** Очистить очередь: остаётся только текущий трек. */
    fun clearQueue() {
        val st = _state.value
        val current = st.queue.getOrNull(st.index) ?: return
        shuffleRest = emptyList()
        _state.update { it.copy(queue = listOf(current), index = 0, shuffled = false) }
        refreshNext()
    }

    /** Переставить трек в очереди (перетаскивание). Текущий трек тоже можно двигать. */
    fun move(from: Int, to: Int) {
        val st = _state.value
        if (from !in st.queue.indices || to !in st.queue.indices || from == to) return
        val q = st.queue.toMutableList()
        q.add(to, q.removeAt(from))
        val idx = when (st.index) {
            from -> to
            in (from + 1)..to -> st.index - 1
            in to until from -> st.index + 1
            else -> st.index
        }
        _state.update { it.copy(queue = q, index = idx) }
        refreshNext()
    }

    private fun refreshNext() {
        val st = _state.value
        engine.setNext(nextIndex(st)?.let { st.queue[it].song }?.let(::trackFor))
    }

    fun setSleep(minutes: Int?, endOfTrack: Boolean = false) {
        sleepVolume = 1f
        applyVolume()
        _state.update {
            it.copy(sleep = when {
                endOfTrack -> SleepTimer(endOfTrack = true)
                minutes != null -> SleepTimer(endsAt = Platform.nowMs() + minutes * 60_000L)
                else -> SleepTimer()
            })
        }
    }



    fun updateSong(song: Song) {
        _state.update { st -> st.copy(queue = st.queue.map { if (it.song.id == song.id) it.copy(song = song) else it }) }
    }

    // ------------------------------------------------------------ события движка

    override fun onAdvancedToNext() {
        tracker.finish()
        val st = _state.value
        if (st.sleep.endOfTrack) {
            pause(); _state.update { it.copy(sleep = SleepTimer()) }
        }
        val n = nextIndex(st) ?: return
        _position.value = 0
        _state.update { it.copy(index = n) }
        val updated = _state.value
        applyVolume()
        fetchReplayGain(updated.current, nextIndex(updated)?.let { updated.queue[it].song })
        val cur = _state.value.current ?: return
        tracker.start(cur, st.source, engine.isPlaying)
        sounding = engine.isPlaying
        refreshNext()
    }

    override fun onEnded() {
        tracker.finish()
        _state.update { it.copy(playing = false, sleep = if (it.sleep.endOfTrack) SleepTimer() else it.sleep) }
    }

    override fun onStateChanged() = tick()

    /** Сбой загрузки (обрыв сети и т. п.): трек сам запускается заново с того же места, и только потом — сообщение. */
    override fun onError(message: String) {
        val id = _state.value.current?.id ?: return
        // сети нет: пробовать незачем, с её возвратом трек продолжится сам (onNetworkBack)
        if (!ru.libra.music.ui.AppState.online) {
            failed = true
            return
        }
        if (failures >= MAX_RETRIES) {
            failed = true
            _state.update { it.copy(error = message) }
            return
        }
        failures++
        val attempt = failures
        val at = _position.value
        scope.launch {
            delay(RETRY_DELAY_MS * attempt)
            if (_state.value.current?.id == id) reload(at)
        }
    }

    /** Сеть вернулась: прерванный трек продолжается, накопленные прослушивания отправляются. */
    fun onNetworkBack() {
        tracker.flush()
        if (failed) {
            failures = 0
            reload(_position.value)
        }
    }

    private fun reload(startMs: Long) {
        val st = _state.value
        val cur = st.current ?: return
        failed = false
        engine.setTracks(trackFor(cur), nextIndex(st)?.let { st.queue[it].song }?.let(::trackFor), startMs, true)
    }

}

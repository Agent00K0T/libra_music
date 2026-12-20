package ru.libra.music.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import ru.libra.music.Platform
import ru.libra.music.Prefs
import ru.libra.music.data.Api
import ru.libra.music.data.PlayEvent
import ru.libra.music.data.Song
import ru.libra.music.data.json

/**
 * Учёт прослушивания: считает РЕАЛЬНО прозвучавшее время трека (пока идёт воспроизведение),
 * а не позицию — перемотка в конец не засчитывается. Правило «≥ 50%» применяет сервер.
 * События копятся в очереди (переживает перезапуск и отсутствие сети) и отправляются пачкой.
 */
class PlayTracker(private val scope: CoroutineScope, private val api: () -> Api?) {
    private var song: Song? = null
    private var source = ""
    private var startedAt = 0L
    private var listenedMs = 0L
    private var playingSince: Long? = null

    fun start(s: Song, src: String, playing: Boolean) {
        finish()
        song = s
        source = src
        startedAt = Platform.nowMs()
        listenedMs = 0
        playingSince = if (playing) startedAt else null
    }

    fun onPlaying(playing: Boolean) {
        val now = Platform.nowMs()
        val since = playingSince
        if (playing && since == null) playingSince = now
        if (!playing && since != null) {
            listenedMs += now - since
            playingSince = null
        }
    }

    /** Закрыть текущее прослушивание и поставить событие в очередь. */
    fun finish() {
        val s = song ?: return
        onPlaying(false)
        song = null
        if (listenedMs < 1000) return
        val ev = PlayEvent(
            id = Platform.uuid(), trackId = s.id, title = s.title, album = s.album, albumId = s.albumId,
            albumArtist = s.albumArtistName, artists = s.artistList.map { it.name }, artistIds = s.artistList.map { it.id },
            durationMs = s.duration * 1000L, listenedMs = listenedMs, startedAt = startedAt, endedAt = Platform.nowMs(),
            device = Platform.deviceName, source = source,
        )
        enqueue(ev)
        flush()
    }

    private val ser = ListSerializer(PlayEvent.serializer())

    private fun pending(): MutableList<PlayEvent> =
        Prefs.get("pending_events")?.let { runCatching { json.decodeFromString(ser, it) }.getOrNull() }?.toMutableList()
            ?: mutableListOf()

    private fun enqueue(e: PlayEvent) {
        val list = pending()
        list.add(e)
        Prefs.set("pending_events", json.encodeToString(ser, list.takeLast(5000)))
    }

    var onFlushed: (() -> Unit)? = null

    fun flush() {
        val a = api() ?: return
        scope.launch {
            // порциями: сервер принимает не больше 1000 событий за раз, остальное иначе потерялось бы
            while (true) {
                val list = pending().take(500)
                if (list.isEmpty()) break
                val result = runCatching { a.sendEvents(list) }
                if (result.isFailure) break
                // удаляем только отправленное (пока шёл запрос, могли добавиться новые)
                val sent = list.map { it.id }.toSet()
                Prefs.set("pending_events", json.encodeToString(ser, pending().filter { it.id !in sent }))
            }
            onFlushed?.invoke()
        }
    }
}

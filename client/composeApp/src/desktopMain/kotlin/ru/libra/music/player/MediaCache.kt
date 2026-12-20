package ru.libra.music.player

import ru.libra.music.tr
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import ru.libra.music.Dirs
import ru.libra.music.Prefs
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** По умолчанию — как на телефоне; меняется в настройках («Кэш музыки»). */
private fun cacheLimitBytes(): Long = (Prefs.get("media_cache_mb")?.toLongOrNull() ?: 512L) * 1024 * 1024
private const val RETRIES = 30
private const val RETRY_PAUSE_MS = 2_000L
/** Сколько ждать данные для плеера, пока трек качается (медленная сеть), прежде чем оборвать ответ. */
private const val WAIT_DATA_MS = 120_000L
/** Перемотка дальше скачанного больше чем на это — докачку прыжком сразу к месту перемотки, а не ждать очередь. */
private const val JUMP_THRESHOLD = 256L * 1024
/** Запас вокруг точки перемотки прыжком: demuxer садится по своей оценке байта, ошибка оценки гасится запасом. */
private const val JUMP_MARGIN = 128L * 1024

/**
 * Кэш треков на диске (~/.cache/libra-music/media), как кэш плеера на телефоне.
 * Плеер берёт трек не у сервера, а у маленького HTTP-сервера внутри приложения (127.0.0.1):
 * тот качает трек с сервера Libra в файл и сразу отдаёт уже скачанное. Следующий трек качается заранее,
 * пока играет текущий, — переход без паузы и на медленной сети; уже слышанные треки повторно не качаются.
 * Ключ — трек и качество (как на телефоне): данные входа в адресе меняются, а файл тот же.
 * Скачанное целиком хранится, пока кэш не превысит предел (сначала удаляются давно игравшие).
 */
object MediaCache {
    private val dir by lazy { File(Dirs.cache, "media").apply { mkdirs() } }
    private val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()
    private val downloads = Executors.newCachedThreadPool { Thread(it, "libra-cache").apply { isDaemon = true } }
    private val entries = ConcurrentHashMap<String, Entry>()
    private val server: HttpServer by lazy {
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16).apply {
            executor = Executors.newCachedThreadPool { Thread(it, "libra-cache-http").apply { isDaemon = true } }
            createContext("/m/") { ex -> runCatching { serve(ex) }.onFailure { runCatching { ex.close() } } }
            start()
        }
    }

    private class Entry(val key: String, @Volatile var url: String) {
        val name = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(dir, "$name.bin")
        val part = File(dir, "$name.part")
        val lock = Object()
        /** Скачано подряд с начала файла [0, dl0End). */
        @Volatile var dl0End = 0L
        /** Область докачки прыжком [jumpFrom, jumpEnd); -1 — прыжка нет. */
        @Volatile var jumpFrom = -1L
        @Volatile var jumpEnd = -1L
        @Volatile var currentCall: Call? = null
        @Volatile var lastServeJumpMs = 0L
        /** Идёт перемотка движком: дыру между областями можно отдавать нулями (демuxер сканирует их мгновенно). */
        @Volatile var seekJumpActive = false
        /** Размер от сервера (-1 — не сообщил: пережатый поток). */
        @Volatile var total = -1L
        @Volatile var done = false
        @Volatile var failed = false
        @Volatile var running = false
        @Volatile var cancelled = false
        @Volatile var durationMs = 0L

        init {
            if (file.isFile) { done = true; total = file.length(); dl0End = total }
        }

        fun touch() { if (done) file.setLastModified(System.currentTimeMillis()) }

        /** Конец скачанной области, содержащей позицию pos; -1 — позиция ещё не скачана. */
        fun availEndAt(pos: Long): Long = when {
            done -> total
            pos < dl0End -> dl0End
            jumpFrom >= 0 && pos >= jumpFrom && pos < jumpEnd -> jumpEnd
            else -> -1L
        }

        /** Докачку прыжком на позицию pos (перемотка на недокачанное место): обрываем текущий ответ. */
        fun requestJump(pos: Long) {
            synchronized(lock) {
                if (jumpFrom != pos) { jumpFrom = pos; jumpEnd = pos }
                lock.notifyAll()
            }
            currentCall?.cancel()
        }
    }

    /**
     * Перемотка движком на bytePos: если далеко за скачанным — докачка прыжком сразу туда
     * (mpv перемотку вперёд выполняет дочитыванием потока, сам запрос с места не шлёт).
     */
    fun noteSeekJump(t: EngineTrack, bytePos: Long): Boolean {
        if (!t.url.startsWith("http")) return false
        val e = entry(t)
        val knownEnd = maxOf(e.dl0End, e.jumpEnd)
        if (bytePos <= knownEnd + JUMP_THRESHOLD) return false
        e.seekJumpActive = true
        e.requestJump(maxOf(0L, bytePos - JUMP_MARGIN))
        return true
    }

    fun totalOf(t: EngineTrack): Long = if (t.url.startsWith("http")) entry(t).total else -1L

    /**
     * Путь недокачанного файла (.part) для перемотки прыжком: demuxer перематывает в обычном файле
     * мгновенно, а по HTTP дочитывает поток до конца (замер в журналах 8–11). Дыра между областями
     * в файле — нули: синхронизация кадров просканирует их мгновенно.
     */
    fun partPath(t: EngineTrack): String? {
        if (!t.url.startsWith("http")) return null
        val e = entry(t)
        if (e.done) return e.file.absolutePath
        synchronized(e.lock) { if (!e.part.exists()) e.part.createNewFile() }
        return e.part.absolutePath
    }

    /** Дождаться данных прыжка с запасом за bytePos (чтобы demuxer не сел в нулевую дыру и не за край файла). */
    fun awaitJumpData(t: EngineTrack, bytePos: Long, abort: () -> Boolean): Boolean {
        if (!t.url.startsWith("http")) return true
        val e = entry(t)
        val want = bytePos + JUMP_MARGIN
        waitFor(e) { e.jumpEnd > want || e.done || e.failed || e.cancelled && !e.running || abort() }
        return e.jumpEnd > want || e.done
    }

    fun clearSeekJump(t: EngineTrack?) {
        if (t != null && t.url.startsWith("http")) entry(t).seekJumpActive = false
    }

    private fun key(t: EngineTrack): String {
        val q = runCatching { URI(t.url).rawQuery }.getOrNull().orEmpty().split('&')
            .associate { it.substringBefore('=') to it.substringAfter('=', "") }
        return "${t.id}|${q["maxBitRate"].orEmpty()}|${q["format"].orEmpty()}"
    }

    private fun entry(t: EngineTrack): Entry =
        entries.getOrPut(key(t)) { Entry(key(t), t.url) }.also { it.url = t.url; if (t.durationMs > 0) it.durationMs = t.durationMs }

    /**
     * Адрес для плеера. Не http(s) (скачанный файл) — как есть. Трек уже целиком в кэше — сам файл:
     * с файла плеер перематывает точно (в потоке пережатый Ogg/Opus перематывается примерно, на секунды).
     */
    fun localUrl(t: EngineTrack): String {
        if (!t.url.startsWith("http")) return t.url
        val e = entry(t)
        e.touch()
        if (e.done && e.file.isFile) return e.file.toURI().toString()
        return "http://127.0.0.1:${server.address.port}/m/" + URLEncoder.encode(e.key, Charsets.UTF_8)
    }

    /**
     * Качать эти треки (текущий и следующий), остальные загрузки остановить: на медленном канале
     * каждая лишняя загрузка отнимает скорость у того, что играет.
     */
    fun focus(current: EngineTrack?, next: EngineTrack?) {
        val keep = listOfNotNull(current, next).filter { it.url.startsWith("http") }.map { entry(it) }
        entries.values.forEach { e -> if (e !in keep && e.running) e.cancelled = true }
        keep.forEach(::start)
    }

    private fun start(e: Entry) {
        synchronized(e.lock) {
            if (e.done || e.running) return
            e.running = true
            e.cancelled = false
            e.failed = false
        }
        downloads.execute { download(e) }
    }

    private fun isComplete(e: Entry): Boolean {
        val t = e.total
        return t >= 0 && (e.dl0End >= t || (e.jumpFrom >= 0 && e.jumpEnd >= t && e.dl0End >= e.jumpFrom))
    }

    private fun finishDownload(e: Entry) {
        e.part.renameTo(e.file)
        e.total = e.file.length()
        e.dl0End = e.total
        e.jumpFrom = -1
        e.jumpEnd = -1
        e.done = true
        e.touch()
        trim()
    }

    private fun download(e: Entry) {
        var attempt = 0
        try {
            while (!e.cancelled) {
                // Точка старта: прыжок, если запрошен и не догонен последовательной докачкой, иначе с dl0End
                val (start, jump) = synchronized(e.lock) {
                    if (e.jumpFrom >= 0 && e.jumpEnd <= e.dl0End) { e.jumpFrom = -1; e.jumpEnd = -1 }
                    if (e.jumpFrom >= 0) maxOf(e.jumpFrom, e.jumpEnd) to true else e.dl0End to false
                }
                if (isComplete(e)) { finishDownload(e); return }
                if (e.total >= 0 && start >= e.total) {
                    // Докачка прыжком дошла до конца, а начало ещё не всё: прыжок исчерпан, дальше последовательно
                    synchronized(e.lock) { e.jumpFrom = -1; e.jumpEnd = -1 }
                    continue
                }
                val req = Request.Builder().url(e.url).apply { if (start > 0) header("Range", "bytes=$start-") }.build()
                val call = http.newCall(req)
                e.currentCall = call
                var jumped = false
                val ok = runCatching {
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) throw java.io.IOException("сервер ответил ${resp.code}".tr("server returned ${resp.code}"))
                        // Subsonic сообщает об ошибке ответом 200 с XML/JSON — это не звук, в кэш не кладём
                        val type = resp.header("Content-Type").orEmpty()
                        if ("xml" in type || "json" in type) { e.failed = true; e.cancelled = true; return@use }
                        val len = resp.body.contentLength()
                        if (len >= 0) e.total = start + len
                        val resumed = start == 0L || resp.code == 206
                        if (!resumed) {
                            // Сервер не принял Range (пережатый поток): прыжок и докачка невозможны — заново с начала
                            synchronized(e.lock) { e.jumpFrom = -1; e.jumpEnd = -1; e.dl0End = 0L }
                            throw java.io.IOException("сервер не принял Range")
                        }
                        RandomAccessFile(e.part, "rw").use { out ->
                            if (start == 0L && !jump) out.setLength(0)
                            out.seek(start)
                            var pos = start
                            if (jump) e.jumpEnd = pos else e.dl0End = pos
                            val buf = ByteArray(1 shl 16)
                            resp.body.byteStream().use { input ->
                                while (true) {
                                    if (e.cancelled) return@use
                                    // Прыжок перевесили на другое место: обрываем ответ, цикл выберет новую точку
                                    if (jump && e.jumpFrom != start) { jumped = true; return@use }
                                    if (!jump && e.jumpFrom >= 0) { jumped = true; return@use }
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    pos += n
                                    if (jump) e.jumpEnd = pos else e.dl0End = pos
                                    synchronized(e.lock) { e.lock.notifyAll() }
                                }
                            }
                        }
                    }
                }
                e.currentCall = null
                if (e.cancelled) return
                // Смена точки прыжка во время ответа (в т.ч. отмена вызова) — не ошибка, без штрафа за попытку
                if (jumped || (jump && e.jumpFrom != start) || (!jump && e.jumpFrom >= 0)) continue
                ok.exceptionOrNull()?.let { System.err.println("кэш: ${e.key}: ${it.message ?: it}") }
                if (ok.isSuccess && !jump && e.total < 0) { finishDownload(e); return }
                if (isComplete(e)) { finishDownload(e); return }
                if (++attempt > RETRIES) { e.failed = true; return }
                Thread.sleep(RETRY_PAUSE_MS)
            }
        } finally {
            e.running = false
            e.currentCall = null
            synchronized(e.lock) { e.lock.notifyAll() }
        }
    }

    /** Кэш больше предела — удалить давно игравшие (кроме того, что качается или играет сейчас). */
    private fun trim() {
        val files = dir.listFiles { f -> f.name.endsWith(".bin") }?.sortedBy { it.lastModified() } ?: return
        var size = files.sumOf { it.length() }
        val busy = entries.values.filter { it.running }.map { it.file }.toSet()
        for (f in files) {
            if (size <= cacheLimitBytes()) break
            if (f in busy) continue
            size -= f.length()
            f.delete()
            entries.values.firstOrNull { it.file == f }?.let { entries.remove(it.key) }
        }
    }

    /** Ответ плееру: уже скачанное сразу, остальное — по мере загрузки. Диапазоны — когда размер известен. */
    private fun serve(ex: HttpExchange) {
        val key = URLDecoder.decode(ex.requestURI.rawPath.removePrefix("/m/"), Charsets.UTF_8)
        val e = entries[key] ?: run { ex.sendResponseHeaders(404, -1); ex.close(); return }
        if (!e.done) start(e)
        // размер неизвестен, пока сервер не ответил: подождать начала загрузки
        waitFor(e) { e.total >= 0 || e.dl0End > 0 || e.done || e.failed }
        val total = e.total
        val range = ex.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toLongOrNull()
        val from = if (total >= 0) (range ?: 0L).coerceIn(0, total) else 0L
        ex.responseHeaders.add("Content-Type", "application/octet-stream")
        if (total >= 0) {
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            if (range != null) {
                ex.responseHeaders.add("Content-Range", "bytes $from-${total - 1}/$total")
                ex.sendResponseHeaders(206, total - from)
            } else {
                ex.sendResponseHeaders(200, total)
            }
        } else {
            ex.sendResponseHeaders(200, 0)  // размер неизвестен: потоком, без перемотки
        }
        ex.responseBody.use { out ->
            var pos = from
            val buf = ByteArray(1 shl 16)
            while (true) {
                if (total in 0..pos) break
                var availEnd = e.availEndAt(pos)
                if (availEnd < 0) {
                    // Место ещё не скачано и далеко за обеими областями — докачка прыжком сюда
                    val knownEnd = maxOf(e.dl0End, e.jumpEnd)
                    // Не прыгаем, пока идёт перемотка движком (зондирование хвоста уводило загрузку, журнал 9),
                    // и не чаще раза в секунду (шаги зондирования хвоста иначе дёргают загрузку, журнал 7).
                    // Сам хвост прыгаем: без этого старт ждёт полной загрузки (зонд висит до докачки хвоста, журнал 10)
                    val nowMs = System.currentTimeMillis()
                    if (total >= 0 && !e.seekJumpActive && pos > knownEnd + JUMP_THRESHOLD && nowMs - e.lastServeJumpMs >= 1000) {
                        e.lastServeJumpMs = nowMs
                        e.requestJump(pos)
                    }
                    val ready = waitFor(e) { e.availEndAt(pos) > pos || e.done || e.failed || e.cancelled && !e.running }
                    if (!ready) break
                    availEnd = e.availEndAt(pos)
                    if (availEnd <= pos) break
                }
                val f = if (e.done) e.file else e.part
                val end = if (total >= 0) minOf(availEnd, total) else availEnd
                var left = end - pos
                if (left <= 0) break
                RandomAccessFile(f, "r").use { inp ->
                    inp.seek(pos)
                    while (left > 0) {
                        val n = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) break
                        out.write(buf, 0, n)
                        pos += n
                        left -= n
                    }
                }
                out.flush()
            }
        }
        e.touch()
    }

    /** Ждать условие по сигналам загрузки (не опрос). false — так и не дождались. */
    private fun waitFor(e: Entry, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + WAIT_DATA_MS
        synchronized(e.lock) {
            while (!cond()) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) return false
                e.lock.wait(minOf(left, 250L))
            }
        }
        return true
    }
}

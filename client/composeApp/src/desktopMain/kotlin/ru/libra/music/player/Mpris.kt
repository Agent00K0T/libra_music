package ru.libra.music.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import ru.libra.music.Dirs
import java.io.File
import java.io.Writer
import javax.swing.SwingUtilities

/**
 * MPRIS — плеер для системы: медиаклавиши, плеер в панели Noctalia, playerctl.
 * Сам D-Bus делает помощник mpris_bridge.py (GDBus из GLib, PyGObject в системе): приложение пишет ему
 * состояние строками JSON и получает команды. dbus-java не подошёл: в версии 5.2 его Properties.Get отдаёт
 * простые свойства без обёртки v, а словарь Metadata не передаёт вовсе — панель Noctalia такой плеер не видит.
 */
object Mpris {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { ignoreUnknownKeys = true }
    private var proc: Process? = null
    private var out: Writer? = null
    /** Поднять окно и выйти (main.kt). */
    var onRaise: () -> Unit = {}
    var onQuit: () -> Unit = {}
    /** Движок создаётся с первым треком: до этого громкость и позиция — по умолчанию. */
    @Volatile var engine: AudioEngine? = null

    /** Помощник лежит в приложении (ресурс): при каждом запуске — в кэш, рядом ничего ставить не нужно. */
    private val script: File by lazy {
        File(Dirs.cache, "mpris_bridge.py").also { f ->
            Mpris::class.java.getResourceAsStream("/mpris_bridge.py")?.use { input -> f.outputStream().use { input.copyTo(it) } }
        }
    }

    /** Уже открыто другое окно приложения: поднять его. true — подняли, этому запуску выходить (второе окно не нужно). */
    fun raiseRunning(): Boolean = runCatching {
        ProcessBuilder("python3", "-I", script.path, "--raise").redirectErrorStream(true).start().waitFor() == 0
    }.getOrDefault(false)

    /** При запуске приложения: плеер виден системе сразу (медиаклавиша «играть» продолжит сохранённую очередь). */
    fun start() {
        if (proc != null) return
        val p = runCatching {
            ProcessBuilder("python3", "-I", script.path).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        }.getOrElse { System.err.println("MPRIS не запущен: ${it.message}"); return }
        proc = p
        out = p.outputStream.bufferedWriter()
        Thread({
            p.inputStream.bufferedReader().forEachLine { line ->
                runCatching { json.parseToJsonElement(line) as JsonObject }.getOrNull()?.let(::command)
            }
        }, "libra-mpris").apply { isDaemon = true }.start()
        scope.launch {
            PlayerController.state.collectLatest { runCatching { sendState() }.onFailure { System.err.println("MPRIS: состояние: $it") } }
        }
    }

    /** Перемотка (движок): панель узнаёт новую позицию. */
    fun seeked(ms: Long) = send(buildJsonObject { put("seekedUs", ms * 1000) })

    private fun sendState() {
        val st = PlayerController.state.value
        val s = st.current
        send(buildJsonObject {
            putJsonObject("state") {
                put("status", if (s == null) "Stopped" else if (st.playing) "Playing" else "Paused")
                put("loop", when (st.repeat) { RepeatMode.ONE -> "Track"; RepeatMode.ALL -> "Playlist"; else -> "None" })
                put("shuffle", st.shuffled)
                put("volume", (engine?.volume ?: 1f).toDouble())
                put("has", s != null)
                put("canNext", st.hasNext)
                put("canPrev", s != null)
                put("posUs", (engine?.positionMs ?: 0L) * 1000)
                if (s == null) put("track", JsonNull)
                else putJsonObject("track") {
                    put("id", s.id)
                    put("title", s.title)
                    put("artist", s.artistLine)
                    put("album", s.album)
                    // исполнитель альбома: по нему (с названием) Spun узнаёт альбом, даже если у трека своя обложка
                    s.albumArtists.joinToString(", ") { it.name }.ifEmpty { s.artist }.takeIf { it.isNotEmpty() }?.let { put("albumArtist", it) }
                    put("lengthUs", st.durationMs * 1000)
                    s.coverArt.takeIf { it.isNotEmpty() }?.let { PlayerController.api?.coverUrl(it, 512) }?.let { put("art", it) }
                }
            }
        })
    }

    @Synchronized
    private fun send(msg: JsonObject) {
        val w = out ?: return
        runCatching {
            w.write(msg.toString())
            w.write("\n")
            w.flush()
        }
    }

    private fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)

    private fun command(msg: JsonObject) = ui {
        runCatching { runCommand(msg) }.onFailure { System.err.println("MPRIS: команда: $it") }
    }

    private fun runCommand(msg: JsonObject) {
        val pc = PlayerController
        when (msg["cmd"]?.jsonPrimitive?.content) {
            "Raise" -> onRaise()
            "Quit" -> onQuit()
            "Next" -> pc.next()
            "Previous" -> pc.previous()
            "Pause", "Stop" -> pc.pause()
            "Play" -> pc.play()
            "PlayPause" -> pc.toggle()
            "Seek" -> msg["offsetUs"]?.jsonPrimitive?.longOrNull?.let { off ->
                pc.seekTo(((engine?.positionMs ?: 0L) + off / 1000).coerceAtLeast(0))
            }
            "SetPosition" -> msg["posUs"]?.jsonPrimitive?.longOrNull?.let { pc.seekTo(it / 1000) }
            "Set" -> {
                val v = msg["value"]?.jsonPrimitive
                when (msg["prop"]?.jsonPrimitive?.content) {
                    "Volume" -> v?.doubleOrNull?.let { engine?.volume = it.toFloat().coerceIn(0f, 1f); sendState() }
                    "Shuffle" -> v?.booleanOrNull?.let { if (pc.state.value.shuffled != it) pc.toggleShuffle() }
                    "LoopStatus" -> {
                        // повтор переключается по кругу (нет → всё → один): дойти до нужного
                        val want = when (v?.content) { "Track" -> RepeatMode.ONE; "Playlist" -> RepeatMode.ALL; else -> RepeatMode.OFF }
                        repeat(3) { if (pc.state.value.repeat != want) pc.cycleRepeat() }
                    }
                }
            }
        }
    }
}

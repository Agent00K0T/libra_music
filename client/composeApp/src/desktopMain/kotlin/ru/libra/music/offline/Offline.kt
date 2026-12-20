package ru.libra.music.offline

import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.libra.music.Dirs
import ru.libra.music.Prefs
import ru.libra.music.data.Api
import ru.libra.music.data.Session
import ru.libra.music.player.PlayerController
import java.io.File

/**
 * «Любимое» целиком на ПК (~/.local/share/libra-music/offline): файлы в серверном качестве, как на телефоне.
 * На ПК по умолчанию выключено (на телефоне — включено): по мобильному интернету это гигабайты.
 * Синхронизация запускается событиями (вход, ★/☆ трека, включение настройки), не по таймеру.
 */
object Offline {
    private val dir: File get() = File(Dirs.data, "offline").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    var enabled: Boolean
        get() = Prefs.get("offline_favorites") == "true"
        set(v) {
            Prefs.set("offline_favorites", v.toString())
            if (v) sync() else clear()
        }

    @Volatile private var index: Map<String, File>? = null

    private fun files(): Map<String, File> = index ?: synchronized(this) {
        index ?: (dir.listFiles()?.filter { !it.name.endsWith(".part") }?.associateBy { it.nameWithoutExtension } ?: emptyMap())
            .also { index = it }
    }

    private fun changed() { index = null }

    fun fileFor(id: String): File? = files()[id]

    fun install() {
        PlayerController.localFiles = { id -> if (enabled) fileFor(id)?.toURI()?.toString() else null }
        if (enabled) sync()
    }

    /** Синхронизировать (прошлая ещё идёт — начать заново: список «Любимого» мог измениться). */
    @Synchronized
    fun sync() {
        if (!enabled) return
        job?.cancel()
        job = scope.launch {
            val session = Session.load() ?: return@launch
            val api = Api(session)
            val songs = runCatching { api.starred().song }.getOrElse { return@launch }
            val keep = songs.map { it.id }.toSet()
            // убрать снятые с «Любимого»
            dir.listFiles()?.forEach { if (it.nameWithoutExtension.removeSuffix(".part").substringBefore('.') !in keep) it.delete() }
            changed()
            for (s in songs) {
                if (!isActive) return@launch
                if (fileFor(s.id) != null) continue
                val ext = s.suffix.ifEmpty { "audio" }
                val part = File(dir, "${s.id}.$ext.part")
                val ok = runCatching {
                    api.http.prepareGet(api.streamUrl(s.id)).execute { resp ->
                        val ch = resp.bodyAsChannel()
                        part.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (isActive) {
                                val n = ch.readAvailable(buf, 0, buf.size)
                                if (n == -1) break
                                if (n > 0) out.write(buf, 0, n)
                            }
                        }
                    }
                }.isSuccess
                if (ok && isActive && part.length() > 0) part.renameTo(File(dir, "${s.id}.$ext")) else part.delete()
                changed()
            }
        }
    }

    fun clear() {
        job?.cancel()
        dir.listFiles()?.forEach { it.delete() }
        changed()
    }

    fun usedBytes(): Long = files().values.sumOf { it.length() }

    fun count(): Int = files().size
}

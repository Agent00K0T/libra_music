package ru.libra.music.offline

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import ru.libra.music.AppContext
import ru.libra.music.Prefs
import ru.libra.music.data.Api
import ru.libra.music.data.Session
import ru.libra.music.player.PlayerController
import java.io.File

/**
 * «Любимое» целиком на телефоне: файлы в серверном качестве (тот же файл, без перекодирования).
 * Синхронизация запускается событиями (вход, ★/☆ трека, включение настройки), не по таймеру.
 */
object Offline {
    private val dir: File get() = File(AppContext.context.filesDir, "offline").apply { mkdirs() }

    var enabled: Boolean
        get() = Prefs.get("offline_favorites") == "true"
        set(v) {
            Prefs.set("offline_favorites", v.toString())
            if (v) sync() else clear()
        }

    /**
     * Скачанные файлы по id трека. Папку (1,5 тыс. файлов) читаем один раз, дальше список меняется вместе с файлами:
     * раньше она перечитывалась при каждой смене трека на главном потоке и на каждый трек синхронизации.
     */
    @Volatile private var index: Map<String, File>? = null

    private fun files(): Map<String, File> = index ?: synchronized(this) {
        index ?: (dir.listFiles()?.filter { !it.name.endsWith(".part") }?.associateBy { it.nameWithoutExtension } ?: emptyMap())
            .also { index = it }
    }

    private fun changed() { index = null }

    fun fileFor(id: String): File? = files()[id]

    fun install() {
        PlayerController.localFiles = { id -> if (enabled) fileFor(id)?.let { Uri.fromFile(it).toString() } else null }
        // один раз после обновления: перекачать старые копии со вшитой обложкой (см. hasBigTags)
        if (enabled && Prefs.get(REPAIR_KEY) != REPAIR_VERSION) sync()
    }

    fun sync() {
        if (!enabled) return
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(AppContext.context).enqueueUniqueWork("offline-favorites", ExistingWorkPolicy.REPLACE, req)
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
        changed()
    }

    fun usedBytes(): Long = files().values.sumOf { it.length() }

    fun count(): Int = files().size

    private const val REPAIR_KEY = "offline_repair"
    private const val REPAIR_VERSION = "2"
    private const val BIG_TAGS = 64 * 1024

    /**
     * В файле большие теги (почти всегда — вшитая обложка). Такие копии скачаны до 9 ноября, когда обложки ещё
     * хранились в файлах. Плеер при каждом запуске трека читает их целиком (Ogg — ещё и копируя буфер на каждой странице):
     * десятки МБ мусора и сборка мусора, которая тормозила интерфейс при смене трека.
     * Проверяется устройство файла, а не имя тега: имена у разных программ разные.
     */
    private fun hasBigTags(f: File): Boolean = runCatching {
        java.io.RandomAccessFile(f, "r").use { r ->
            val head = ByteArray(10)
            r.readFully(head)
            when {
                // MP3: ID3v2 — размер в 4 байтах по 7 бит
                head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte() -> {
                    val size = (head[6].toInt() and 0x7f shl 21) or (head[7].toInt() and 0x7f shl 14) or
                        (head[8].toInt() and 0x7f shl 7) or (head[9].toInt() and 0x7f)
                    size > BIG_TAGS
                }
                // Ogg: вторая страница — теги; последний сегмент 255 — пакет тегов не уместился в страницу
                head[0] == 'O'.code.toByte() && head[1] == 'g'.code.toByte() && head[2] == 'g'.code.toByte() -> {
                    fun pageEnd(at: Long): Pair<Long, Int> {
                        r.seek(at + 26)
                        val n = r.readUnsignedByte()
                        val segs = ByteArray(n).also { r.readFully(it) }
                        return (at + 27 + n + segs.sumOf { it.toInt() and 0xff }) to (segs.lastOrNull()?.toInt()?.and(0xff) ?: 0)
                    }
                    val (second, _) = pageEnd(0)
                    pageEnd(second).second == 255
                }
                // FLAC: блоки метаданных; тип 6 — картинка
                head[0] == 'f'.code.toByte() && head[1] == 'L'.code.toByte() && head[2] == 'a'.code.toByte() -> {
                    var at = 4L
                    var big = false
                    while (true) {
                        r.seek(at)
                        val h = r.readInt()
                        val type = (h ushr 24) and 0x7f
                        val len = h and 0xffffff
                        if (type == 6 && len > BIG_TAGS) { big = true; break }
                        if ((h ushr 31) == 1) break
                        at += 4 + len
                    }
                    big
                }
                else -> false
            }
        }
    }.getOrDefault(false)

    private fun isMetered(ctx: Context): Boolean =
        (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).isActiveNetworkMetered

    class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
        override suspend fun doWork(): Result {
            val session = Session.load() ?: return Result.success()
            val api = Api(session)
            val songs = runCatching { api.starred().song }.getOrElse { return Result.retry() }
            val keep = songs.map { it.id }.toSet()
            // убрать снятые с «Любимого»
            dir.listFiles()?.forEach { if (it.nameWithoutExtension.removeSuffix(".part") !in keep) it.delete() }
            changed()
            // старые копии со вшитой обложкой — перекачать (только по безлимитной сети); старый файл играет, пока не готов новый
            val repair = Prefs.get(REPAIR_KEY) != REPAIR_VERSION && !isMetered(applicationContext)
            var repaired = true
            for (s in songs) {
                if (isStopped) return Result.retry()
                val have = fileFor(s.id)
                if (have != null && !(repair && hasBigTags(have))) continue
                val ext = s.suffix.ifEmpty { "audio" }
                val part = File(dir, "${s.id}.$ext.part")
                val ok = runCatching {
                    api.http.prepareGet(api.streamUrl(s.id)).execute { resp ->
                        val ch = resp.bodyAsChannel()
                        part.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = ch.readAvailable(buf, 0, buf.size)
                                if (n == -1) break
                                if (n > 0) out.write(buf, 0, n)
                            }
                        }
                    }
                }.isSuccess
                if (ok && part.length() > 0) {
                    val dest = File(dir, "${s.id}.$ext")
                    if (have != null && have != dest) have.delete()
                    part.renameTo(dest)
                } else {
                    part.delete()
                    if (have != null) repaired = false
                }
                changed()
            }
            if (repair && repaired) Prefs.set(REPAIR_KEY, REPAIR_VERSION)
            return Result.success()
        }
    }
}

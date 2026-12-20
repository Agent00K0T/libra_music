package ru.libra.music

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath
import java.io.File
import java.net.InetAddress
import java.util.Properties
import java.util.UUID

/** Папки приложения по XDG: настройки и кэш библиотеки — в данных, обложки — в кэше. */
object Dirs {
    private fun xdg(env: String, fallback: String) =
        File(System.getenv(env)?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + fallback))
    val data: File by lazy { File(xdg("XDG_DATA_HOME", "/.local/share"), "libra-music").apply { mkdirs() } }
    val cache: File by lazy { File(xdg("XDG_CACHE_HOME", "/.cache"), "libra-music").apply { mkdirs() } }
}

actual object Platform {
    actual val name: String = "desktop"
    actual val deviceName: String by lazy {
        "ПК " + runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("Linux")
    }
    actual fun httpClient(): HttpClient = HttpClient(OkHttp) {
        engine { config { readTimeout(90, java.util.concurrent.TimeUnit.SECONDS) } }
    }
    actual fun nowMs(): Long = System.currentTimeMillis()
    actual fun uuid(): String = UUID.randomUUID().toString()
    actual fun openUrl(url: String) {
        runCatching { ProcessBuilder("xdg-open", url).start() }
    }
}

/**
 * Сеть — по событиям NetworkManager: `nmcli monitor` пишет строку при каждой смене состояния, тогда
 * состояние перечитывается (`nmcli -t -f STATE general`). Опроса нет. Без NetworkManager — сеть есть всегда.
 */
actual fun watchNetwork(onChange: (Boolean) -> Unit) {
    if (System.getenv("LIBRA_FORCE_OFFLINE") == "1") {
        ru.libra.music.ui.AppState.forceOffline = true
        onChange(false)
        return
    }
    fun online(): Boolean? = runCatching {
        val p = ProcessBuilder("nmcli", "-t", "-f", "STATE", "general").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        out.startsWith("connected")
    }.getOrNull()
    val ui = { v: Boolean -> javax.swing.SwingUtilities.invokeLater { onChange(v) } }
    val first = online()
    onChange(first ?: true)
    if (first == null) return
    Thread({
        var last = first
        runCatching {
            val mon = ProcessBuilder("nmcli", "monitor").redirectErrorStream(true).start()
            mon.inputStream.bufferedReader().forEachLine {
                val now = online() ?: return@forEachLine
                if (now != last) { last = now; ui(now) }
            }
        }
    }, "libra-network").apply { isDaemon = true }.start()
}

/** Окно свёрнуто или развёрнуто: сообщает main.kt. */
object WindowVisibility {
    var onChange: ((Boolean) -> Unit)? = null
}

actual fun watchPageVisibility(onChange: (Boolean) -> Unit) { WindowVisibility.onChange = onChange }

actual object Prefs {
    private val file by lazy { File(Dirs.data, "prefs.properties") }
    private val props by lazy { Properties().apply { if (file.isFile) file.inputStream().use { load(it) } } }

    actual fun get(key: String): String? = synchronized(props) { props.getProperty(key) }
    actual fun set(key: String, value: String?) = synchronized(props) {
        if (value == null) props.remove(key) else props.setProperty(key, value)
        // через временный файл: при падении посреди записи старые настройки не теряются
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { props.store(it, null) }
        tmp.renameTo(file)
        Unit
    }
}

actual object LibraryCache {
    private val dir get() = File(Dirs.data, "library").apply { mkdirs() }
    actual suspend fun read(name: String): String? = withContext(Dispatchers.IO) { File(dir, name).takeIf { it.exists() }?.readText() }
    actual suspend fun write(name: String, text: String) = withContext(Dispatchers.IO) { File(dir, name).writeText(text) }
    actual suspend fun delete(name: String) = withContext(Dispatchers.IO) { File(dir, name).delete(); Unit }
    actual suspend fun clear() = withContext(Dispatchers.IO) { dir.listFiles()?.forEach { it.delete() }; Unit }
}

private const val COVER_CACHE_BYTES = 4L shl 30

actual fun coverDiskCache(context: coil3.PlatformContext): coil3.disk.DiskCache? =
    coil3.disk.DiskCache.Builder()
        .directory(File(Dirs.cache, "covers").toOkioPath())
        .maxSizeBytes(COVER_CACHE_BYTES)
        .build()

actual fun readBundledLocale(code: String): String? {
    val cl = Language::class.java.classLoader
    val stream = cl.getResourceAsStream("composeResources/libramusic.composeapp.generated.resources/files/i18n/$code.json")
        ?: cl.getResourceAsStream("files/i18n/$code.json")
        ?: return null
    return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
}

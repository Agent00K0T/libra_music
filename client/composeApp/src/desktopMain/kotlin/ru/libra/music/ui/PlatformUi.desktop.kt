package ru.libra.music.ui

import ru.libra.music.tr
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import ru.libra.music.data.Api
import ru.libra.music.data.ApiException
import ru.libra.music.data.Song
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** «Назад» на ПК — Esc, Alt+← и боковая кнопка мыши (main.kt). */
@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {}

@Composable
actual fun SyncSystemBars(dark: Boolean) {}

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

actual fun seedFromCoilImage(image: coil3.Image): androidx.compose.ui.graphics.Color? =
    runCatching { seedFromImage(Image.makeFromBitmap(image.toBitmap()).toComposeImageBitmap()) }.getOrNull()

actual suspend fun shareSong(api: Api, song: Song) {
    downloadUrl(api.trackFileUrl(song.id), "${song.artistLine} - ${song.title}.${song.suffix}")
}

actual suspend fun shareFile(api: Api, url: String, fileName: String) = downloadUrl(url, fileName)

/** Настоящего «Поделиться» на ПК нет: только «Скачать». */
actual val canShareFiles: Boolean = false

private fun run(vararg cmd: String): String? = runCatching {
    val p = ProcessBuilder(*cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    val out = p.inputStream.readBytes().decodeToString()
    if (p.waitFor() == 0) out.trimEnd('\n') else null
}.getOrNull()

private fun notify(title: String, text: String) {
    runCatching { ProcessBuilder("notify-send", "-a", "Libra Music", title, text).start() }
}

private val downloadsDir: File by lazy {
    File(run("xdg-user-dir", "DOWNLOAD")?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + "/Downloads"))
}

/** Скачать в «Загрузки» в фоне; по окончании — уведомление. */
actual fun startUploadBackground() {}
actual fun stopUploadBackground() {}

actual fun downloadUrl(url: String, fileName: String) {
    val safe = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    io.launch {
        runCatching {
            downloadsDir.mkdirs()
            var target = File(downloadsDir, safe)
            var i = 1
            while (target.exists()) target = File(downloadsDir, safe.substringBeforeLast('.') + " ($i)" + safe.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }).also { i++ }
            val part = File(target.path + ".part")
            val conn = URI(url).toURL().openConnection() as HttpURLConnection
            try {
                if (conn.responseCode !in 200..299) throw ApiException("сервер ответил ${conn.responseCode}".tr("server returned ${conn.responseCode}"))
                conn.inputStream.use { from -> part.outputStream().use { from.copyTo(it, 1 shl 16) } }
            } finally {
                conn.disconnect()
            }
            part.renameTo(target)
            target
        }.onSuccess { notify("Скачано".tr("Downloaded"), it.name) }
            .onFailure { notify("Не скачалось".tr("Download failed"), "$safe: ${it.message}") }
    }
}

actual object OfflineFavorites {
    actual val supported = true
    actual var enabled: Boolean
        get() = ru.libra.music.offline.Offline.enabled
        set(v) { ru.libra.music.offline.Offline.enabled = v }
    actual fun sync() = ru.libra.music.offline.Offline.sync()
    actual fun summary(): String =
        "${ru.libra.music.offline.Offline.count()} треков · ${ru.libra.music.offline.Offline.usedBytes() / (1024 * 1024)} МБ".tr("${ru.libra.music.offline.Offline.count()} tracks · ${ru.libra.music.offline.Offline.usedBytes() / (1024 * 1024)} MB")
    actual fun savedCount(): Int = ru.libra.music.offline.Offline.count()
}

actual val hasHover: Boolean = true

actual suspend fun readClipboard(): ClipboardContent? = withContext(Dispatchers.IO) {
    val types = run("wl-paste", "--list-types")?.lines().orEmpty()
    val image = types.firstOrNull { it.startsWith("image/") }
    if (image != null) {
        val bytes = runCatching {
            val p = ProcessBuilder("wl-paste", "--type", image).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            p.inputStream.readBytes().also { p.waitFor() }
        }.getOrNull()
        if (bytes != null && bytes.isNotEmpty()) return@withContext ClipboardContent.Image(PickedImage(bytes, image))
    }
    run("wl-paste", "--no-newline")?.takeIf { it.isNotBlank() }?.let { ClipboardContent.Text(it) }
}

/** Выбор файлов — окно zenity (стоит в системе). */
private fun zenity(title: String, multiple: Boolean, vararg filters: String): List<File> {
    val cmd = mutableListOf("zenity", "--file-selection", "--title=$title")
    if (multiple) cmd += listOf("--multiple", "--separator=\n")
    filters.forEach { cmd += "--file-filter=$it" }
    return run(*cmd.toTypedArray())?.lines()?.filter { it.isNotBlank() }?.map(::File)?.filter { it.isFile }.orEmpty()
}

actual suspend fun pickImage(): PickedImage? = withContext(Dispatchers.IO) {
    val f = zenity("Картинка".tr("Image"), false, "Картинки | *.jpg *.jpeg *.png *.webp *.gif *.JPG *.JPEG *.PNG".tr("Images | *.jpg *.jpeg *.png *.webp *.gif *.JPG *.JPEG *.PNG")).firstOrNull() ?: return@withContext null
    val mime = when (f.extension.lowercase()) { "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"; else -> "image/jpeg" }
    PickedImage(f.readBytes(), mime)
}

actual class PickedFile(val file: File, actual val name: String, actual val size: Long)

actual suspend fun pickFiles(): List<PickedFile> = withContext(Dispatchers.IO) {
    zenity("Музыка для загрузки".tr("Music to upload"), true,
        "Музыка и архивы | *.mp3 *.flac *.m4a *.ogg *.opus *.wav *.aac *.alac *.ape *.wv *.zip *.rar *.7z".tr("Music and archives | *.mp3 *.flac *.m4a *.ogg *.opus *.wav *.aac *.alac *.ape *.wv *.zip *.rar *.7z"),
        "Все файлы | *".tr("All files | *")).map { PickedFile(it, it.name, it.length()) }
}

actual suspend fun sendFile(file: PickedFile, url: String, token: String, onProgress: (Long) -> Unit) = withContext(Dispatchers.IO) {
    val conn = URI(url).toURL().openConnection() as HttpURLConnection
    try {
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        conn.setFixedLengthStreamingMode(file.size)
        file.file.inputStream().use { from ->
            conn.outputStream.use { to ->
                val buf = ByteArray(1 shl 16)
                var sent = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = from.read(buf)
                    if (n < 0) break
                    to.write(buf, 0, n)
                    sent += n
                    onProgress(sent)
                }
            }
        }
        val code = conn.responseCode
        if (code !in 200..299) throw ApiException("Файл ${file.name} не передан (ошибка $code)".tr("File ${file.name} was not uploaded (error $code)"))
    } finally {
        conn.disconnect()
    }
}

/** Шрифты с японскими и китайскими символами на ПК есть в системе (fontconfig). */
@Composable
actual fun PlatformFonts() {}

actual val desktopContextMenus: Boolean = true

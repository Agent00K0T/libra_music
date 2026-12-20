package ru.libra.music.ui

import ru.libra.music.tr
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.toBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.ktor.client.request.get
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import io.ktor.client.statement.readRawBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.libra.music.AppContext
import ru.libra.music.data.Api
import ru.libra.music.data.Song
import ru.libra.music.offline.Offline
import java.io.File

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

@Composable
actual fun SyncSystemBars(dark: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    if (view.isInEditMode) return
    androidx.compose.runtime.SideEffect {
        var ctx = view.context
        while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) ctx = ctx.baseContext
        val window = (ctx as? android.app.Activity)?.window ?: return@SideEffect
        val controller = androidx.core.view.WindowInsetsControllerCompat(window, view)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }
}

@OptIn(UnstableApi::class)
@Composable
actual fun AnimatedCoverView(videoUrl: String, playing: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    val player = remember(videoUrl) {
        ExoPlayer.Builder(ctx).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            setMediaItem(MediaItem.fromUri(videoUrl))
            prepare()
        }
    }
    LaunchedEffect(player, playing) { player.playWhenReady = playing }
    // До первого кадра видео PlayerView не показываем вовсе: её SurfaceView до кадра
    // рисует чёрное и закрывает статичную обложку под ней. Видимой она становится
    // с первым отрисованным кадром, до того видна статичная обложка (первый кадр по смыслу).
    var firstFrame by remember(videoUrl) { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { firstFrame = true }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release() }
    }
    AndroidView(
        modifier = modifier,
        factory = {
            PlayerView(it).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                this.player = player
            }
        },
        update = { it.player = player; it.visibility = if (firstFrame) View.VISIBLE else View.INVISIBLE },
    )
}

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()

actual fun seedFromCoilImage(image: coil3.Image): androidx.compose.ui.graphics.Color? {
    val bmp = image.toBitmap()
    // цвету достаточно маленькой копии: полная обложка на 1000px для подсчёта не нужна
    val scaled = if (maxOf(bmp.width, bmp.height) > 128) android.graphics.Bitmap.createScaledBitmap(bmp, 128, 128, true) else bmp
    return seedFromImage(scaled.asImageBitmap())
}

actual suspend fun shareSong(api: Api, song: Song) {
    val ctx = AppContext.context
    val dir = File(ctx.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    val name = buildString {
        append(song.artistLine.ifEmpty { "Unknown" }); append(" - "); append(song.title.ifEmpty { song.id })
        append("."); append(song.suffix.ifEmpty { "mp3" })
    }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    val file = File(dir, name)
    val local = Offline.fileFor(song.id)
    withContext(Dispatchers.IO) {
        if (local != null) local.copyTo(file, overwrite = true)
        else file.writeBytes(api.http.get(api.trackFileUrl(song.id)).readRawBytes())
    }
    val uri = FileProvider.getUriForFile(ctx, "ru.libra.music.files", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "audio/*"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(send, "Отправить трек".tr("Share track")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Архив пишется в файл по частям: альбом может не поместиться в память. */
actual suspend fun shareFile(api: Api, url: String, fileName: String) {
    val ctx = AppContext.context
    val dir = File(ctx.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    val file = File(dir, fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
    withContext(Dispatchers.IO) {
        api.http.prepareGet(url).execute { resp ->
            if (!resp.status.isSuccess()) throw ru.libra.music.data.ApiException("сервер ответил ${resp.status.value}".tr("server returned ${resp.status.value}"))
            val ch = resp.bodyAsChannel()
            file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ch.readAvailable(buf, 0, buf.size)
                    if (n == -1) break
                    if (n > 0) out.write(buf, 0, n)
                }
            }
        }
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(ctx, "ru.libra.music.files", file))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(send, "Отправить архив".tr("Share archive")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

actual fun downloadUrl(url: String, fileName: String) {
    val ctx = AppContext.context
    val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    dm.enqueue(
        DownloadManager.Request(Uri.parse(url))
            .setTitle(fileName)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Libra/$fileName"),
    )
}

actual object OfflineFavorites {
    actual val supported = true
    actual var enabled: Boolean
        get() = Offline.enabled
        set(v) { Offline.enabled = v }
    actual fun sync() = Offline.sync()
    actual fun summary(): String = "${Offline.count()} треков · ${Offline.usedBytes() / (1024 * 1024)} МБ".tr("${Offline.count()} tracks · ${Offline.usedBytes() / (1024 * 1024)} MB")
    actual fun savedCount(): Int = Offline.count()
}

actual val hasHover: Boolean = false

actual val canShareFiles: Boolean = true

/** Выбор картинки: MainActivity регистрирует системный выбор файла и отдаёт результат сюда. */
object ImagePicker {
    var launch: (() -> Unit)? = null
    var pending: kotlinx.coroutines.CompletableDeferred<android.net.Uri?>? = null
}

actual class PickedFile(val uri: android.net.Uri, actual val name: String, actual val size: Long)

actual fun startUploadBackground() {
    val context = AppContext.context
    context.startForegroundService(android.content.Intent(context, UploadService::class.java))
}

actual fun stopUploadBackground() {
    val context = AppContext.context
    context.stopService(android.content.Intent(context, UploadService::class.java))
}

/** Выбор файлов: MainActivity регистрирует системный выбор и отдаёт результат сюда. */
object FilesPicker {
    var launch: (() -> Unit)? = null
    var pending: kotlinx.coroutines.CompletableDeferred<List<android.net.Uri>>? = null
}

actual suspend fun pickFiles(): List<PickedFile> {
    val d = kotlinx.coroutines.CompletableDeferred<List<android.net.Uri>>()
    FilesPicker.pending = d
    FilesPicker.launch?.invoke() ?: return emptyList()
    val cr = AppContext.context.contentResolver
    val uris = d.await()
    return withContext(Dispatchers.IO) {
        uris.map { uri ->
            cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null).use { c ->
                val hasRow = c?.moveToFirst() == true
                val name = if (hasRow) c!!.getString(0) else null
                val size = if (hasRow && !c!!.isNull(1)) c.getLong(1) else 0L
                PickedFile(uri, name ?: uri.lastPathSegment ?: "file", size)
            }
        }
    }
}

/** Файл идёт потоком прямо из системы: большой архив не читается в память. */
actual suspend fun sendFile(file: PickedFile, url: String, token: String, onProgress: (Long) -> Unit) = withContext(Dispatchers.IO) {
    val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
    try {
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        if (file.size > 0) conn.setFixedLengthStreamingMode(file.size) else conn.setChunkedStreamingMode(1 shl 16)
        val input = AppContext.context.contentResolver.openInputStream(file.uri) ?: throw ru.libra.music.data.ApiException("Файл ${file.name} не открывается".tr("Could not open file ${file.name}"))
        input.use { from ->
            conn.outputStream.use { to ->
                val buf = ByteArray(1 shl 16)
                var sent = 0L
                while (true) {
                    kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
                    val n = from.read(buf)
                    if (n < 0) break
                    to.write(buf, 0, n)
                    sent += n
                    onProgress(sent)
                }
            }
        }
        val code = conn.responseCode
        if (code !in 200..299) throw ru.libra.music.data.ApiException("Файл ${file.name} не передан (ошибка $code)".tr("File ${file.name} was not uploaded (error $code)"))
    } finally {
        conn.disconnect()
    }
}

actual suspend fun pickImage(): PickedImage? {
    val d = kotlinx.coroutines.CompletableDeferred<android.net.Uri?>()
    ImagePicker.pending = d
    ImagePicker.launch?.invoke() ?: return null
    val uri = d.await() ?: return null
    val cr = AppContext.context.contentResolver
    return withContext(Dispatchers.IO) {
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext null
        PickedImage(bytes, cr.getType(uri) ?: "image/jpeg")
    }
}

/** Буфер обмена: картинка приходит ссылкой content:// (её читаем), текст — как есть. */
actual suspend fun readClipboard(): ClipboardContent? {
    val ctx = AppContext.context
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    val item = clip.getItemAt(0)
    val cr = ctx.contentResolver
    item.uri?.let { uri ->
        val mime = cr.getType(uri) ?: clip.description.getMimeType(0)
        if (mime != null && mime.startsWith("image/")) {
            val bytes = withContext(Dispatchers.IO) { runCatching { cr.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() }
            if (bytes != null) return ClipboardContent.Image(PickedImage(bytes, mime))
        }
    }
    return item.coerceToText(ctx)?.toString()?.takeIf { it.isNotBlank() }?.let { ClipboardContent.Text(it) }
}

@Composable
actual fun PlatformFonts() {}  // в Android запасные шрифты системы уже есть

actual val desktopContextMenus: Boolean = false

package ru.libra.music.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import kotlinx.browser.document
import io.ktor.client.statement.readRawBytes
import io.ktor.client.request.get
import org.jetbrains.skia.Image
import org.w3c.dom.HTMLVideoElement
import ru.libra.music.data.Api
import ru.libra.music.data.Song

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {}

@Composable
actual fun SyncSystemBars(dark: Boolean) {}

private fun jsBodyAppend(el: HTMLVideoElement): Unit = js("{ document.body.appendChild(el); }")

/**
 * Compose в браузере рисует на <canvas>, видео туда не встроить. Поэтому <video> лежит ПОД холстом,
 * а в холсте на его месте прорезано прозрачное окно: всё, что Compose рисует сверху (кнопки, диалоги,
 * большой плеер, скругления, градиенты), закрывает видео само. Окно появляется, только когда есть
 * первый кадр, а до этого видна обычная обложка.
 */
@Composable
actual fun AnimatedCoverView(videoUrl: String, playing: Boolean, modifier: Modifier) {
    var ready by remember(videoUrl) { mutableStateOf(false) }
    val video = remember(videoUrl) {
        (document.createElement("video") as HTMLVideoElement).apply {
            src = videoUrl
            muted = true
            loop = true
            setAttribute("playsinline", "")
            setAttribute("style", "position:fixed;object-fit:cover;pointer-events:none;z-index:-1;")
            addEventListener("loadeddata", { ready = true })
            jsBodyAppend(this)
        }
    }
    val density = LocalDensity.current.density
    LaunchedEffect(video, playing) { if (playing) video.play() else video.pause() }
    DisposableEffect(video) { onDispose { video.pause(); video.remove() } }
    Box(modifier.drawBehind { if (ready) drawRect(Color.Black, blendMode = BlendMode.Clear) }.onGloballyPositioned { c ->
        val p = c.positionInWindow()
        val s = c.size
        val st = video.style
        st.left = "${p.x / density}px"; st.top = "${p.y / density}px"
        st.width = "${s.width / density}px"; st.height = "${s.height / density}px"
    })
}

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

actual fun seedFromCoilImage(image: coil3.Image): androidx.compose.ui.graphics.Color? = null

actual suspend fun shareSong(api: Api, song: Song) {
    // браузер: скачать оригинальный файл (дальше — перетащить в Telegram)
    downloadUrl(api.trackFileUrl(song.id), "${song.artistLine} - ${song.title}.${song.suffix}")
}

actual suspend fun shareFile(api: Api, url: String, fileName: String) = downloadUrl(url, fileName)

private fun jsDownload(url: String, name: String): Unit =
    js("{ const a = document.createElement('a'); a.href = url; a.download = name; document.body.appendChild(a); a.click(); a.remove(); }")

actual fun startUploadBackground() {}
actual fun stopUploadBackground() {}

actual fun downloadUrl(url: String, fileName: String) = jsDownload(url, fileName)

actual object OfflineFavorites {
    actual val supported = false
    actual var enabled: Boolean = false
    actual fun sync() {}
    actual fun summary(): String = ""
    actual fun savedCount(): Int = 0
}

private fun jsCanHover(): Boolean = js("window.matchMedia('(hover: hover)').matches")

/** Мышь есть (ПК); в браузере на телефоне — нет: там подсказки и наведение не нужны. */
actual val hasHover: Boolean = jsCanHover()

actual val canShareFiles: Boolean = false

private fun jsPickImage(onResult: (String, String) -> Unit): Unit = js("""{
    const input = document.createElement('input');
    input.type = 'file'; input.accept = 'image/*';
    input.onchange = () => {
        const f = input.files && input.files[0];
        if (!f) { onResult('', ''); return; }
        const r = new FileReader();
        r.onload = () => { const s = String(r.result); onResult(f.type || 'image/jpeg', s.substring(s.indexOf(',') + 1)); };
        r.readAsDataURL(f);
    };
    input.oncancel = () => onResult('', '');
    input.click();
}""")

actual class PickedFile(val file: JsAny, actual val name: String, actual val size: Long)

private fun jsPickFiles(onResult: (JsAny) -> Unit): Unit = js("""{
    const input = document.createElement('input');
    input.type = 'file'; input.multiple = true;
    input.accept = 'audio/*,.mp3,.m4a,.mp4,.aac,.opus,.ogg,.oga,.flac,.zip,.7z,.rar,.tar,.gz,.tgz,.bz2,.tbz2,.xz,.txz';
    input.onchange = () => onResult(Array.from(input.files || []));
    input.oncancel = () => onResult([]);
    input.click();
}""")
private fun jsLength(list: JsAny): Int = js("list.length")
private fun jsAt(list: JsAny, i: Int): JsAny = js("list[i]")
private fun jsName(file: JsAny): String = js("file.name")
private fun jsSize(file: JsAny): Double = js("file.size")

private fun jsSendFile(file: JsAny, url: String, token: String, onProgress: (Double) -> Unit, onEnd: (Int) -> Unit): JsAny = js("""{
    const x = new XMLHttpRequest();
    x.open('POST', url);
    x.setRequestHeader('Authorization', 'Bearer ' + token);
    x.setRequestHeader('Content-Type', 'application/octet-stream');
    x.upload.onprogress = (e) => onProgress(e.loaded);
    x.onload = () => onEnd(x.status);
    x.onerror = () => onEnd(0);
    x.send(file);
    return x;
}""")
private fun jsAbort(xhr: JsAny): Unit = js("xhr.abort()")

actual suspend fun pickFiles(): List<PickedFile> = kotlin.coroutines.suspendCoroutine { cont ->
    jsPickFiles { list ->
        cont.resumeWith(Result.success(List(jsLength(list)) { i ->
            val f = jsAt(list, i)
            PickedFile(f, jsName(f), jsSize(f).toLong())
        }))
    }
}

/** XMLHttpRequest, а не fetch: только он сообщает, сколько уже отправлено. Браузер читает файл сам, память приложения не занимается. */
actual suspend fun sendFile(file: PickedFile, url: String, token: String, onProgress: (Long) -> Unit) {
    kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
        val xhr = jsSendFile(file.file, url, token, { onProgress(it.toLong()) }) { status ->
            if (!cont.isActive) return@jsSendFile
            if (status in 200..299) cont.resumeWith(Result.success(Unit))
            else cont.resumeWith(Result.failure(ru.libra.music.data.ApiException("Файл ${file.name} не передан" + if (status > 0) " (ошибка $status)" else "")))
        }
        cont.invokeOnCancellation { jsAbort(xhr) }
    }
}

/**
 * Буфер обмена: сначала картинка (скопированная в браузере или снимок экрана), иначе текст.
 * Firefox спрашивает разрешение маленькой кнопкой «Вставить» рядом с курсором.
 * Ответ: kind ('image' | 'text' | '' — пусто или отказ), mime и данные (base64 для картинки).
 */
private fun jsReadClipboard(onResult: (String, String, String) -> Unit): Unit = js("""{
    const text = () => navigator.clipboard.readText().then(t => onResult(t ? 'text' : '', '', t || '')).catch(() => onResult('', '', ''));
    if (!navigator.clipboard) { onResult('', '', ''); return; }
    if (!navigator.clipboard.read) { text(); return; }
    navigator.clipboard.read().then(async items => {
        for (const item of items) {
            const type = item.types.find(t => t.startsWith('image/'));
            if (type) {
                const blob = await item.getType(type);
                const r = new FileReader();
                r.onload = () => { const s = String(r.result); onResult('image', type, s.substring(s.indexOf(',') + 1)); };
                r.onerror = () => onResult('', '', '');
                r.readAsDataURL(blob);
                return;
            }
        }
        for (const item of items) {
            if (item.types.includes('text/plain')) { onResult('text', '', await (await item.getType('text/plain')).text()); return; }
        }
        onResult('', '', '');
    }).catch(() => text());
}""")

@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
actual suspend fun readClipboard(): ClipboardContent? = kotlin.coroutines.suspendCoroutine { cont ->
    jsReadClipboard { kind, mime, data ->
        cont.resumeWith(Result.success(when (kind) {
            "image" -> ClipboardContent.Image(PickedImage(kotlin.io.encoding.Base64.decode(data), mime))
            "text" -> ClipboardContent.Text(data)
            else -> null
        }))
    }
}

@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
actual suspend fun pickImage(): PickedImage? = kotlin.coroutines.suspendCoroutine { cont ->
    jsPickImage { mime, b64 ->
        cont.resumeWith(Result.success(if (b64.isEmpty()) null else PickedImage(kotlin.io.encoding.Base64.decode(b64), mime)))
    }
}

/**
 * Compose в браузере рисует текст своими шрифтами — без иероглифов и каны (вместо них «□»).
 * Подгружаем Droid Sans Fallback (CJK + хангыль, лицензия Apache 2.0) и регистрируем как запасной.
 */
@Composable
actual fun PlatformFonts() {
    val resolver = androidx.compose.ui.platform.LocalFontFamilyResolver.current
    androidx.compose.runtime.LaunchedEffect(Unit) {
        runCatching {
            val bytes = ru.libra.music.Platform.httpClient().use { http ->
                http.get(ru.libra.music.siteOrigin() + "/fonts/DroidSansFallbackFull.ttf").readRawBytes()
            }
            resolver.preload(androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.platform.Font("libra-cjk-fallback", bytes)))
        }
    }
}

actual val desktopContextMenus: Boolean = false

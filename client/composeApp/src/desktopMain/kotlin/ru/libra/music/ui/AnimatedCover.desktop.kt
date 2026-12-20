package ru.libra.music.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.freedesktop.gstreamer.Bus
import org.freedesktop.gstreamer.FlowReturn
import org.freedesktop.gstreamer.Format
import org.freedesktop.gstreamer.Gst
import org.freedesktop.gstreamer.State
import org.freedesktop.gstreamer.Version
import org.freedesktop.gstreamer.elements.AppSink
import org.freedesktop.gstreamer.elements.PlayBin
import org.freedesktop.gstreamer.event.SeekFlags
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.net.URI
import java.util.EnumSet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities
import kotlin.math.max

/** Только видео; загрузка на диск (download): повторы цикла идут из временного файла, а не с сервера. */
private const val VIDEO_FLAGS = 1 or (1 shl 7)
/** Кадры уменьшаются до этого размера: обложка на экране не больше, а копировать кадр 1080p 30 раз в секунду незачем. */
private const val VIDEO_SINK = "videoconvert ! videoscale ! " +
    "video/x-raw,format=BGRA,width=[16,640],height=[16,640],pixel-aspect-ratio=1/1 ! " +
    "appsink name=frames emit-signals=true sync=true max-buffers=1 drop=true"
private val counter = AtomicInteger()
/** Отладочный журнал видеопетли (LIBRA_ANIM_DEBUG=1): кадры, пауза/игра, ошибки шины — только метаданные, без адреса с токеном. */
private val animDebug = System.getenv("LIBRA_ANIM_DEBUG") == "1" || java.io.File("/tmp/libra_anim_debug_on").exists()
private fun animLog(msg: String) { if (animDebug) System.err.println("[anim] $msg") }
private val control = Executors.newSingleThreadExecutor { Thread(it, "libra-video").apply { isDaemon = true } }

/**
 * Зацикленное видео без звука через свой GStreamer playbin. Кадр приходит в потоке GStreamer и пишется
 * в запасной из двух растров, затем поток интерфейса меняет их местами (рисуемый никогда не пишется).
 */
private class VideoLoop(url: String, private val onFrame: (ImageBitmap) -> Unit) {
    companion object {
        // GStreamer инициализируется отдельным объектом класса — ДО создания PlayBin ниже:
        // раньше Gst.init успевал вызвать звуковой движок на GStreamer, после его замены
        // на libmpv первым пользователем GStreamer оказалась эта петля, и PlayBin создавался
        // в неинициализированной библиотеке (gst_is_initialized failed) — видео не играло вовсе.
        init {
            Gst.init(Version.of(1, 16), "libra-music")
        }
    }

    private val pb = PlayBin("libra-video-${counter.incrementAndGet()}")
    private val bitmaps = arrayOf(Bitmap(), Bitmap())
    @Volatile private var back = 0
    @Volatile private var closed = false
    @Volatile private var wantPlaying = false

    private val frameCount = AtomicInteger()

    init {
        animLog("loop created for ${url.substringBefore('?')}")
        pb.set("flags", VIDEO_FLAGS)
        val sinkBin = Gst.parseBinFromDescription(VIDEO_SINK, true)
        (sinkBin.getElementByName("frames") as AppSink).connect(AppSink.NEW_SAMPLE { sink -> frame(sink) })
        pb.set("video-sink", sinkBin)
        pb.setURI(URI(url))
        // цикл: в конце — снова в начало (если HTTP-поток не поддерживает перемотку — перезапуск)
        pb.bus.connect(Bus.EOS { _ ->
            control.execute {
                if (closed) return@execute
                val sought = runCatching {
                    pb.seekSimple(Format.TIME, EnumSet.of(SeekFlags.FLUSH, SeekFlags.KEY_UNIT), 0)
                }.getOrDefault(false)
                if (!sought) {
                    animLog("EOS seek failed, restarting loop")
                    pb.setState(State.READY)
                    if (wantPlaying) pb.setState(State.PLAYING)
                } else if (wantPlaying) {
                    pb.setState(State.PLAYING)
                }
            }
        })
        pb.bus.connect(Bus.ERROR { _, _, msg -> System.err.println("[anim] bus error: $msg") })
    }

    private fun frame(sink: AppSink): FlowReturn {
        val sample = sink.pullSample() ?: return FlowReturn.OK
        try {
            if (closed) return FlowReturn.OK
            val st = sample.caps.getStructure(0)
            val w = st.getInteger("width")
            val h = st.getInteger("height")
            val buf = sample.buffer
            val data = buf.map(false)
            try {
                val bytes = ByteArray(w * h * 4)
                data.get(bytes, 0, minOf(bytes.size, data.remaining()))
                val i = back
                val bmp = bitmaps[i]
                if (bmp.width != w || bmp.height != h) bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
                bmp.installPixels(bytes)
                bmp.notifyPixelsChanged()
                val image = bmp.asComposeImageBitmap()
                val n = frameCount.incrementAndGet()
                if (animDebug && (n == 1 || n % 60 == 0)) animLog("frame #$n ${w}x$h")
                SwingUtilities.invokeLater {
                    if (!closed) {
                        back = 1 - i  // следующий кадр — во второй растр, этот теперь рисуется
                        onFrame(image)
                        if (animDebug && (n == 1 || n % 60 == 0)) animLog("delivered #$n to compose")
                    }
                }
            } finally {
                buf.unmap()
            }
        } finally {
            sample.dispose()
        }
        return FlowReturn.OK
    }

    fun setPlaying(playing: Boolean) {
        wantPlaying = playing
        animLog("setPlaying($playing), state=${runCatching { pb.state }.getOrNull()}")
        control.execute { if (!closed) pb.setState(if (playing) State.PLAYING else State.PAUSED) }
    }

    fun close() {
        closed = true
        control.execute {
            pb.setState(State.NULL)
            pb.dispose()
        }
    }
}

/** Один общий видеоцикл на адрес: уходящая и входящая страницы перехода треков одного
 *  альбома смотрят его одновременно, поза animation одна — при перелистывании внутри
 *  альбома анимация продолжается с той же секунды, а не начинается заново. Цикл живёт,
 *  пока есть хоть один слушатель; играется, пока хоть один слушатель хочет играть. */
private object AnimatedCoverRegistry {
    class Entry(val loop: VideoLoop) {
        val listeners = mutableMapOf<Any, (ImageBitmap) -> Unit>()
        val playWants = mutableSetOf<Any>()
        var latest: ImageBitmap? = null
        var refs = 0
    }

    private val entries = mutableMapOf<String, Entry>()

    @Synchronized
    fun acquire(url: String, id: Any, onFrame: (ImageBitmap) -> Unit): Entry {
        val entry = entries[url] ?: run {
            var created: Entry? = null
            val loop = VideoLoop(url) { frame ->
                val targets = synchronized(this@AnimatedCoverRegistry) {
                    created?.latest = frame
                    created?.listeners?.values?.toList().orEmpty()
                }
                targets.forEach { it(frame) }
            }
            val e = Entry(loop)
            created = e
            entries[url] = e
            e
        }
        entry.refs++
        entry.listeners[id] = onFrame
        return entry
    }

    @Synchronized
    fun latest(url: String): ImageBitmap? = entries[url]?.latest

    @Synchronized
    fun setPlaying(url: String, id: Any, playing: Boolean) {
        val entry = entries[url] ?: return
        if (playing) entry.playWants += id else entry.playWants -= id
        entry.loop.setPlaying(entry.playWants.isNotEmpty())
    }

    fun release(url: String, id: Any) {
        var toClose: VideoLoop? = null
        synchronized(this) {
            val entry = entries[url] ?: return
            entry.listeners.remove(id)
            entry.playWants.remove(id)
            if (--entry.refs <= 0) {
                entries.remove(url)
                toClose = entry.loop
            }
        }
        toClose?.close()
    }
}

/** Анимированная обложка на ПК: пока нет первого кадра, видна обычная обложка под ней. */
@Composable
actual fun AnimatedCoverView(videoUrl: String, playing: Boolean, modifier: Modifier) {
    val listenerId = remember { Any() }
    val frameState = remember(videoUrl) { mutableStateOf<ImageBitmap?>(null) }
    val entry = remember(videoUrl, listenerId) {
        runCatching { AnimatedCoverRegistry.acquire(videoUrl, listenerId) { f -> frameState.value = f } }
            .onFailure { animLog("loop create failed: $it") }.getOrNull()
    }
    LaunchedEffect(videoUrl) { frameState.value = entry?.let { AnimatedCoverRegistry.latest(videoUrl) } }
    LaunchedEffect(entry, playing) { if (entry != null) AnimatedCoverRegistry.setPlaying(videoUrl, listenerId, playing) }
    DisposableEffect(videoUrl, listenerId) { onDispose { AnimatedCoverRegistry.release(videoUrl, listenerId) } }
    Canvas(modifier) {
        val img = frameState.value ?: return@Canvas
        // как object-fit: cover — заполнить и обрезать лишнее по центру
        val scale = max(size.width / img.width, size.height / img.height)
        val sw = (size.width / scale).toInt().coerceAtMost(img.width)
        val sh = (size.height / scale).toInt().coerceAtMost(img.height)
        drawImage(img, srcOffset = IntOffset((img.width - sw) / 2, (img.height - sh) / 2), srcSize = IntSize(sw, sh),
            dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }
}

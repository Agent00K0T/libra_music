package ru.libra.music.player

import ru.libra.music.tr
import ru.libra.music.Prefs
import java.io.File
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.flac.FlacExtractor
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.common.audio.AudioProcessor
import android.content.ComponentName
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import ru.libra.music.AppContext


private fun mediaCacheMb(): Long = Prefs.get("media_cache_mb")?.toLongOrNull() ?: 512

/** Общий ExoPlayer: им же пользуется PlaybackService (уведомление, гарнитура, Bluetooth-кнопки). */
@OptIn(UnstableApi::class)
object ExoHolder {
    val spectrum = SpectrumTap()

    /** Кэш воспроизведения: повтор и перемотка назад не качают заново, старое вытесняется при заполнении. */
    private val cache by lazy {
        val ctx = AppContext.context
        val db = StandaloneDatabaseProvider(ctx)
        // старый кэш («media») хранил копии треков, скачанные до 9 ноября, — со вшитыми обложками (адрес трека тот же,
        // поэтому он их и отдавал). Плеер разбирает эти большие теги при каждом запуске трека: десятки МБ мусора
        // и рывки при смене трека. Новый каталог, старый удаляется один раз
        File(ctx.cacheDir, "media").takeIf { it.exists() }?.let { runCatching { SimpleCache.delete(it, db) } }
        SimpleCache(File(ctx.cacheDir, "media2"), LeastRecentlyUsedCacheEvictor(mediaCacheMb() * 1024L * 1024L), db)
    }

    val player: ExoPlayer by lazy {
        val ctx = AppContext.context
        val renderers = object : DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf<AudioProcessor>(TeeAudioProcessor(spectrum))).build()
        }
        // небольшой стартовый буфер: трек начинает играть почти сразу
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 120_000, 700, 2_000).build()
        // DefaultDataSource сам отдаёт file:// мимо кэша: скачанное «Любимое» не копируется второй раз
        val upstream = CacheDataSource.Factory().setCache(cache)
            .setUpstreamDataSourceFactory(DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // теги файла плееру не нужны (название, исполнители и обложка — из библиотеки). В MP3/FLAC их не разбираем:
        // в скачанных до 9 ноября копиях «Любимого» вшиты большие обложки, и разбор при каждой смене трека
        // давал мегабайты мусора и сборку мусора, которая тормозила интерфейс
        val extractors = DefaultExtractorsFactory()
            .setMp3ExtractorFlags(Mp3Extractor.FLAG_DISABLE_ID3_METADATA)
            .setFlacExtractorFlags(FlacExtractor.FLAG_DISABLE_ID3_METADATA)
        ExoPlayer.Builder(ctx, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, upstream), extractors))
            .setLoadControl(load)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
    }
}

@OptIn(UnstableApi::class)
class AndroidEngine : AudioEngine {
    private val p get() = ExoHolder.player
    override var listener: EngineListener? = null
    private var controller: ListenableFuture<MediaController>? = null

    init {
        p.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    // убрать доигравший трек, чтобы в плеере всегда было [текущий, следующий]
                    if (p.currentMediaItemIndex > 0) p.removeMediaItems(0, p.currentMediaItemIndex)
                    listener?.onAdvancedToNext()
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) listener?.onEnded()
                listener?.onStateChanged()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) = listener?.onStateChanged() ?: Unit

            override fun onPlayerError(error: PlaybackException) {
                listener?.onError("Не удалось воспроизвести: ${error.errorCodeName}".tr("Playback failed: ${error.errorCodeName}"))
            }
        })
    }

    /** В адресе есть меняющиеся данные входа: ключ из трека и качества, иначе кэш не находил бы файл. */
    private fun cacheKey(t: EngineTrack): String {
        val uri = Uri.parse(t.url)
        return if (uri.isHierarchical) "${t.id}|${uri.getQueryParameter("maxBitRate").orEmpty()}|${uri.getQueryParameter("format").orEmpty()}" else t.id
    }

    private fun item(t: EngineTrack) = MediaItem.Builder()
        .setMediaId(t.id)
        .setUri(Uri.parse(t.url))
        .setCustomCacheKey(cacheKey(t))
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist)
                .setArtworkUri(t.coverUrl.takeIf { it.isNotEmpty() }?.let(Uri::parse)).build(),
        )
        .build()

    override val positionMs get() = p.currentPosition
    override val durationMs get() = p.duration.takeIf { it != C.TIME_UNSET } ?: 0
    override val isPlaying get() = p.isPlaying
    // намерение играть: при перемотке движок уходит в буферизацию и isPlaying коротко false,
    // а playWhenReady остаётся true; в конце трека без продолжения не считаем это игрой
    override val wantPlay get() = p.playWhenReady && p.playbackState != Player.STATE_ENDED
    override val isBuffering get() = p.playbackState == Player.STATE_BUFFERING
    override var volume: Float
        get() = p.volume
        set(v) { p.volume = v }

    /**
     * Службу запускает подключение к ней, как в документации Media3: дальше она сама переходит на передний план,
     * пока играет музыка. Прямой startForegroundService ронял приложение: Android ждёт уведомление 5 секунд и более.
     */
    private fun ensureService() {
        if (controller != null) return
        val ctx = AppContext.context
        controller = MediaController.Builder(ctx, SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))).buildAsync()
    }

    override fun setTracks(current: EngineTrack, next: EngineTrack?, startMs: Long, play: Boolean) {
        p.setMediaItems(listOfNotNull(item(current), next?.let(::item)), 0, startMs)
        p.prepare()
        p.playWhenReady = play
        if (play) ensureService()
    }

    override fun readSpectrum(left: FloatArray, right: FloatArray): Boolean = p.isPlaying && ExoHolder.spectrum.read(left, right)

    override fun setNext(next: EngineTrack?) {
        val cur = p.currentMediaItemIndex
        if (p.mediaItemCount > cur + 1) p.removeMediaItems(cur + 1, p.mediaItemCount)
        next?.let { p.addMediaItem(item(it)) }
    }

    override fun play() { p.play(); ensureService() }
    override fun pause() = p.pause()
    override fun seekTo(ms: Long) {
        // Перемотка ровно в начало обычным seek глушит первые ~0,5 с звука (замер 1.4: позиция ещё
        // 400 мс стоит на нуле, а начало уже не слышно — сброс декодера/вывода съедает первые сэмплы).
        // Перезапуск того же элемента с нуля идёт тем же путём, что обычная смена трека, где старт целый.
        if (ms == 0L && p.mediaItemCount > 0) {
            val index = p.currentMediaItemIndex
            val items = List(p.mediaItemCount) { p.getMediaItemAt(it) }
            val play = p.playWhenReady
            p.setMediaItems(items, index, 0)
            p.prepare()
            p.playWhenReady = play
            return
        }
        p.seekTo(ms)
    }
    override fun stop() {
        p.stop()
        // без этого уведомление остаётся на экране
        p.clearMediaItems()
    }
}

actual fun createEngine(): AudioEngine = AndroidEngine()

package ru.libra.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import ru.libra.music.data.Api
import ru.libra.music.data.Song

/** Системная кнопка «Назад» (Android); в вебе — ничего. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

/** Цвет значков строки состояния и навигации Android под текущую тему приложения. */
@Composable
expect fun SyncSystemBars(dark: Boolean)

/**
 * Анимированная обложка (зацикленное видео без звука). [playing] = false — видео на паузе
 * (как в Apple Music: трек на паузе — обложка замирает).
 */
@Composable
expect fun AnimatedCoverView(videoUrl: String, playing: Boolean, modifier: Modifier)

/** Раскодировать картинку (для цвета темы из обложки). */
expect fun decodeImage(bytes: ByteArray): ImageBitmap?

/** Цвет из уже загруженной картинки Coil — без сети и ожидания серверного ресайза. null — не вышло. */
expect fun seedFromCoilImage(image: coil3.Image): androidx.compose.ui.graphics.Color?

/** «Поделиться» треком как файлом (Telegram и т. п.). */
expect suspend fun shareSong(api: Api, song: Song)

/** «Поделиться» файлом по ссылке (архив альбома). В браузере — обычное скачивание. */
expect suspend fun shareFile(api: Api, url: String, fileName: String)

/** Есть настоящее «Поделиться» (Android). В браузере оно только скачивало бы, как «Скачать», — пункт не показывается. */
expect val canShareFiles: Boolean

/** Скачать по ссылке (zip-архив, файл трека). */
expect fun downloadUrl(url: String, fileName: String)

/** Офлайн-«Любимое» (только Android). */
expect object OfflineFavorites {
    val supported: Boolean
    var enabled: Boolean
    fun sync()
    fun summary(): String
    fun savedCount(): Int
}

/** Есть курсор мыши (ПК) — тогда анимация в сетке по наведению. */
expect val hasHover: Boolean

class PickedImage(val bytes: ByteArray, val mime: String)

/** Что взято из буфера обмена: сама картинка или текст (обычно ссылка на неё). */
sealed class ClipboardContent {
    class Image(val image: PickedImage) : ClipboardContent()
    class Text(val text: String) : ClipboardContent()
}

/** Прочитать буфер обмена. null — пусто или браузер не дал доступа. */
expect suspend fun readClipboard(): ClipboardContent?

/** Выбрать картинку с устройства (обложка). null — отменили. */
expect suspend fun pickImage(): PickedImage?

/** Файл с устройства для загрузки на сервер: читается при передаче, целиком в память не попадает. */
expect class PickedFile {
    val name: String
    val size: Long
}

/** Выбрать аудиофайлы и архивы. Пустой список — отменили. */
expect suspend fun pickFiles(): List<PickedFile>

expect fun startUploadBackground()
expect fun stopUploadBackground()

/** Передать файл POST-запросом, [onProgress] получает число уже отправленных байт. Отмена корутины обрывает передачу. */
expect suspend fun sendFile(file: PickedFile, url: String, token: String, onProgress: (Long) -> Unit)

/** Веб: догрузить шрифт с японскими/китайскими/корейскими символами (в браузерной сборке Compose их нет). */
@Composable
expect fun PlatformFonts()

/** Контекстные меню по правой кнопке доступны только в настольном приложении. */
expect val desktopContextMenus: Boolean

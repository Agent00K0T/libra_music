package ru.libra.music.ui

import ru.libra.music.t
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.material.icons.rounded.Person
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ru.libra.music.data.Album
import ru.libra.music.data.MediaInfo
import ru.libra.music.data.AppleAlbum
import ru.libra.music.data.Artist
import ru.libra.music.data.Song
import ru.libra.music.data.Api
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Link


/** Куда ставить обложку: альбом (во все треки) или один трек. */
class CoverTarget(val albumId: String? = null, val songId: String? = null, val albumArtist: String = "", val album: String = "")

internal fun isAnimatedBytes(bytes: ByteArray, mime: String): Boolean {
    if (mime.startsWith("video/", ignoreCase = true) || mime.equals("image/gif", ignoreCase = true)) return true
    if (bytes.size >= 6 &&
        bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() &&
        bytes[3] == '8'.code.toByte() && (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
        bytes[5] == 'a'.code.toByte()
    ) return true
    if (bytes.size >= 16 &&
        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() && bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
    ) {
        val end = minOf(bytes.size, 64)
        for (i in 12..end - 4) {
            if (bytes[i] == 'A'.code.toByte() && bytes[i + 1] == 'N'.code.toByte() &&
                bytes[i + 2] == 'I'.code.toByte() && bytes[i + 3] == 'M'.code.toByte()
            ) return true
        }
    }
    return false
}

internal fun isAnimatedUrl(url: String): Boolean {
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    return path.endsWith(".gif") || path.endsWith(".mp4") || path.endsWith(".webm") ||
        path.endsWith(".mov") || path.endsWith(".m4v")
}

/** Обложка в редакторе: по нажатию на саму обложку открывается меню загрузки (файл, буфер, ссылка). Анимация определяется автоматически. */
@Composable
internal fun CoverEditor(
    coverArt: String,
    target: CoverTarget,
    note: String,
    onAskAlbumOnly: (((Boolean) -> Unit) -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var linking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var savedAnimated by remember { mutableStateOf(false) }
    val animOwner = if (target.albumId != null) "album" else "track"
    val animKey = if (target.albumId != null) AppState.albumKey(target.albumArtist, target.album) else target.songId!!
    val hasAnim = AppState.extendedDecorActive && (
        if (target.albumId != null) animKey in AppState.animatedAlbums else animKey in AppState.animatedTracks
    )
    fun runUploadImage(a: Api, img: PickedImage, albumOnly: Boolean) = AppState.launch { _ ->
        busy = true
        try {
            if (AppState.extendedDecorActive && isAnimatedBytes(img.bytes, img.mime)) {
                a.uploadMedia(animOwner, "animated", animKey, img.bytes, img.mime)
                if (target.albumId != null) AppState.animatedAlbums = AppState.animatedAlbums + animKey
                else AppState.animatedTracks = AppState.animatedTracks + animKey
                savedAnimated = true
            } else {
                a.uploadCover(img.bytes, img.mime, albumId = target.albumId, songId = target.songId, albumOnly = albumOnly)
                runCatching { a.deleteMedia(animOwner, "animated", animKey) }
                if (target.albumId != null) AppState.animatedAlbums = AppState.animatedAlbums - animKey
                else AppState.animatedTracks = AppState.animatedTracks - animKey
                savedAnimated = false
            }
            AppState.say(if (savedAnimated) t("animated_cover_saved") else t("cover_saved"))
            TagEditorState.saved()
        } finally { busy = false }
    }
    fun runUploadUrl(a: Api, url: String, albumOnly: Boolean) = AppState.launch { _ ->
        busy = true
        try {
            if (AppState.extendedDecorActive && isAnimatedUrl(url)) {
                a.setMediaUrl(animOwner, "animated", animKey, url)
                if (target.albumId != null) AppState.animatedAlbums = AppState.animatedAlbums + animKey
                else AppState.animatedTracks = AppState.animatedTracks + animKey
                savedAnimated = true
            } else {
                if (target.albumId != null) a.setAlbumCoverUrl(target.albumId, url, albumOnly = albumOnly) else a.setTrackCoverUrl(target.songId!!, url)
                runCatching { a.deleteMedia(animOwner, "animated", animKey) }
                if (target.albumId != null) AppState.animatedAlbums = AppState.animatedAlbums - animKey
                else AppState.animatedTracks = AppState.animatedTracks - animKey
                savedAnimated = false
            }
            AppState.say(if (savedAnimated) t("animated_cover_saved") else t("cover_saved"))
            TagEditorState.saved()
        } finally { busy = false }
    }
    val sink = ImageSink(
        image = { a, img ->
            if (target.albumId != null && AppState.extendedDecorActive && onAskAlbumOnly != null && !isAnimatedBytes(img.bytes, img.mime)) {
                onAskAlbumOnly { albumOnly -> runUploadImage(a, img, albumOnly) }
            } else {
                runUploadImage(a, img, false)
            }
        },
        url = { a, url ->
            if (target.albumId != null && AppState.extendedDecorActive && onAskAlbumOnly != null && !isAnimatedUrl(url)) {
                onAskAlbumOnly { albumOnly -> runUploadUrl(a, url, albumOnly) }
            } else {
                runUploadUrl(a, url, false)
            }
        },
        done = {},
        busy = {},
    )
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Box(
                Modifier.size(104.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .clickable(enabled = !busy) { menuOpen = true }
            ) {
                Cover(
                    coverArt,
                    Modifier.fillMaxSize(),
                    size = 300,
                    shape = MaterialTheme.shapes.medium,
                    animatedKey = if (target.albumId != null) animKey else null,
                    animatedTrackId = target.songId,
                )
                if (hasAnim) AppState.api?.let { api ->
                    AnimatedCoverView(
                        api.mediaUrl(animOwner, "animated", animKey) + "&v=${ru.libra.music.data.coverVersion}",
                        playing = true,
                        modifier = Modifier.fillMaxSize().clip(MaterialTheme.shapes.medium),
                    )
                }
                if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(t("file")) },
                    leadingIcon = { Icon(Icons.Rounded.Image, null) },
                    onClick = { menuOpen = false; sink.fromFile() },
                )
                DropdownMenuItem(
                    text = { Text(t("paste")) },
                    leadingIcon = { Icon(Icons.Rounded.ContentPaste, null) },
                    onClick = { menuOpen = false; sink.fromClipboard() },
                )
                DropdownMenuItem(
                    text = { Text(t("link")) },
                    leadingIcon = { Icon(Icons.Rounded.Link, null) },
                    onClick = { menuOpen = false; linking = true },
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(t("cover"), style = MaterialTheme.typography.titleSmall)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(t("tap_cover_to_change"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
    if (linking) ImageUrlDialog({ linking = false }) { sink.fromUrl(it) }
}

/** Применяет обложку из найденного варианта (анимированная Apple Music приоритетна). */
internal fun applyCandidateCover(c: ru.libra.music.data.TagSearchCandidate, target: CoverTarget, albumOnly: Boolean = false) {
    if (c.coverUrl.isBlank() && c.appleUrl.isBlank() && c.animatedUrl.isBlank()) {
        AppState.say(t("tags_applied"))
        return
    }
    AppState.launch { a ->
        var gotAnim = false
        if (target.albumId != null) {
            if (c.coverUrl.isNotBlank()) runCatching { a.setAlbumCoverUrl(target.albumId, c.coverUrl, albumOnly = albumOnly) }
            if (c.appleUrl.isNotBlank()) {
                runCatching {
                    a.appleImport("album", c.appleUrl, albumArtist = target.albumArtist, album = target.album, kinds = listOf("animated"))
                }.onSuccess {
                    AppState.animatedAlbums = AppState.animatedAlbums + AppState.albumKey(target.albumArtist, target.album)
                    gotAnim = true
                }
            } else if (c.animatedUrl.isNotBlank()) {
                val key = AppState.albumKey(target.albumArtist, target.album)
                runCatching { a.setMediaUrl("album", "animated", key, c.animatedUrl) }
                    .onSuccess { AppState.animatedAlbums = AppState.animatedAlbums + key; gotAnim = true }
            }
        } else {
            val songId = target.songId ?: return@launch
            if (c.coverUrl.isNotBlank()) runCatching { a.setTrackCoverUrl(songId, c.coverUrl) }
            if (c.appleUrl.isNotBlank()) {
                runCatching {
                    a.appleImport("track", c.appleUrl, ownerKey = songId, kinds = listOf("animated"))
                }.onSuccess {
                    AppState.animatedTracks = AppState.animatedTracks + songId
                    gotAnim = true
                }
            } else if (c.animatedUrl.isNotBlank()) {
                runCatching { a.setMediaUrl("track", "animated", songId, c.animatedUrl) }
                    .onSuccess { AppState.animatedTracks = AppState.animatedTracks + songId; gotAnim = true }
            }
        }
        AppState.say(if (gotAnim) t("cover_and_animation_saved") else t("tags_cover_applied"))
        TagEditorState.saved()
    }
}

/** Кнопка «Найти по тегам» и раскрывающийся блок с пролистыванием найденных вариантов (по одному за раз). */
@Composable
internal fun TagAutoSearchBlock(
    kind: String,
    artist: String,
    title: String,
    album: String,
    onApply: (ru.libra.music.data.TagSearchCandidate) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<ru.libra.music.data.TagSearchCandidate>?>(null) }
    var idx by remember { mutableIntStateOf(0) }

    fun runSearch() {
        open = true
        busy = true
        idx = 0
        AppState.launch { a ->
            try {
                results = a.searchTags(kind, artist = artist, title = title, album = album)
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        OutlinedButton(
            onClick = { runSearch() },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Rounded.Search, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (busy) t("searching_tags") else t("find_by_tags"))
        }
        if (open) {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = MaterialTheme.shapes.medium,
                tonalElevation = 3.dp,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                when {
                    busy -> Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                    }
                    results.isNullOrEmpty() -> Text(
                        t("no_tag_matches"),
                        Modifier.padding(14.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> {
                        val list = results!!
                        val cur = list[idx.coerceIn(0, list.lastIndex)]
                        val isAlbum = kind == "album"
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (list.size > 1) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    IconButton(onClick = { if (idx > 0) idx-- else idx = list.lastIndex }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Rounded.ChevronLeft, t("previous_match"))
                                    }
                                    Text("${idx + 1} / ${list.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    IconButton(onClick = { if (idx < list.lastIndex) idx++ else idx = 0 }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Rounded.ChevronRight, t("next_match"))
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                Box(Modifier.size(72.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainer)) {
                                    val imgUrl = cur.coverSmall.ifBlank { cur.coverUrl }
                                    if (imgUrl.isNotBlank()) AsyncImage(imgUrl, null, Modifier.fillMaxSize())
                                    if (cur.animatedUrl.isNotBlank()) {
                                        AnimatedCoverView(cur.animatedUrl, playing = true, modifier = Modifier.fillMaxSize())
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    if (cur.title.isNotBlank() && !isAlbum) Text(cur.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (cur.album.isNotBlank()) Text(
                                        if (isAlbum) cur.album else "${t("album")}: ${cur.album}",
                                        style = if (isAlbum) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    if (cur.artists.isNotEmpty()) Text(cur.artists.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val meta = buildList {
                                        if (cur.year > 0) add(cur.year.toString())
                                        if (cur.genre.isNotBlank()) add(cur.genre)
                                        if (!isAlbum && cur.track > 0) add("№ ${cur.track}")
                                        if (!isAlbum && cur.disc > 0) add("${t("disc")} ${cur.disc}")
                                    }.joinToString(" · ")
                                    if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (cur.sources.isNotEmpty()) {
                                        val srcText = cur.sources.joinToString(" · ") { s ->
                                            when (s) {
                                                "apple" -> t("source_apple")
                                                "deezer" -> t("source_deezer")
                                                "musicbrainz" -> t("source_musicbrainz")
                                                else -> s
                                            }
                                        }
                                        Text(srcText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                    }
                                }
                            }
                            FilledTonalButton(
                                onClick = { onApply(cur); open = false },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.Check, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(t("apply_tags"))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Куда отправить картинку и что сделать после: общая часть для обложки, фото и логотипа.
 * Картинку можно взять файлом, из буфера обмена (там может быть и ссылка) или по ссылке.
 */
class ImageSink(
    val image: suspend (Api, PickedImage) -> Unit,
    val url: suspend (Api, String) -> Unit,
    val done: () -> Unit,
    val busy: (Boolean) -> Unit = {},
) {
    private fun run(block: suspend (Api) -> Unit) = AppState.launch { a ->
        busy(true)
        try { block(a); done() } finally { busy(false) }
    }

    fun fromFile() = AppState.launch { a ->
        val img = pickImage() ?: return@launch
        busy(true)
        try { image(a, img); done() } finally { busy(false) }
    }

    fun fromUrl(link: String) = run { a -> url(a, link.trim()) }

    fun fromClipboard() = AppState.launch { a ->
        when (val c = readClipboard()) {
            is ClipboardContent.Image -> run { image(a, c.image) }
            is ClipboardContent.Text -> {
                val t = c.text.trim()
                if (t.startsWith("http://") || t.startsWith("https://")) run { url(a, t) }
                else AppState.say(t("clipboard_contains_no_image_or_link"))
            }
            null -> AppState.say(t("clipboard_is_empty_or_unavailable"))
        }
    }
}

/** Ссылка на картинку. Подойдёт и ссылка на страницу: сервер возьмёт её главную картинку. */
@Composable
fun ImageUrlDialog(onClose: () -> Unit, onConfirm: (String) -> Unit) {
    var url by remember { mutableStateOf("") }
    val ok = url.trim().let { it.startsWith("http://") || it.startsWith("https://") }
    val confirm = { if (ok) { onConfirm(url.trim()); onClose() } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("image_from_a_link")) },
        text = {
            Column {
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("https://…") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { confirm() }))
                Text(t("link_to_the_image_or_its_page"), Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = confirm) { Text(t("upload")) } },
        dismissButton = { TextButton(onClick = onClose) { Text(t("cancel")) } },
    )
}

/** Меню над фото или логотипом: файл, буфер обмена, ссылка. */
@Composable
internal fun ImageSourceMenu(sink: ImageSink, expanded: Boolean, onDismiss: () -> Unit) {
    var linking by remember { mutableStateOf(false) }
    androidx.compose.material3.DropdownMenu(expanded, onDismiss, shape = MaterialTheme.shapes.medium) {
        androidx.compose.material3.DropdownMenuItem({ Text(t("file")) }, { onDismiss(); sink.fromFile() },
            leadingIcon = { Icon(Icons.Rounded.Image, null) })
        androidx.compose.material3.DropdownMenuItem({ Text(t("paste_from_clipboard")) }, { onDismiss(); sink.fromClipboard() },
            leadingIcon = { Icon(Icons.Rounded.ContentPaste, null) })
        androidx.compose.material3.DropdownMenuItem({ Text(t("from_link")) }, { onDismiss(); linking = true },
            leadingIcon = { Icon(Icons.Rounded.Link, null) })
    }
    if (linking) ImageUrlDialog({ linking = false }) { sink.fromUrl(it) }
}


@Composable
internal fun MediaPreview(label: String, url: String?, square: Boolean, extra: String? = null, onClick: (() -> Unit)? = null, onRemove: (() -> Unit)? = null,
                         menu: @Composable () -> Unit = {}) {
    Column(Modifier.width(if (square) 120.dp else 200.dp)) {
        Box(Modifier.size(if (square) 120.dp else 200.dp, 120.dp).clip(MaterialTheme.shapes.medium)
            .background(if (square) MaterialTheme.colorScheme.surfaceContainerHighest else Color(0xFF15171A))
            .then(if (onClick != null) Modifier.handCursor().clickable(onClick = onClick) else Modifier), contentAlignment = Alignment.Center) {
            if (url != null) AsyncImage(url, label, Modifier.fillMaxSize().padding(if (square) 0.dp else 12.dp),
                contentScale = if (square) ContentScale.Crop else ContentScale.Fit)
            else if (onClick != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.Image, null, tint = Color.Gray)
                Text(t("upload"), style = MaterialTheme.typography.labelMedium, color = Color.Gray)
            }
            else Text(t("none"), style = MaterialTheme.typography.labelMedium, color = Color.Gray)
            if (onRemove != null) Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                OnPhotoButton(t("remove"), Icons.Rounded.Close, Modifier.size(26.dp), Modifier.size(16.dp), onRemove)
            }
            menu()
        }
        Text(label + (extra?.let { " $it" } ?: ""), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun CheckLine(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Checkbox(checked, onChange)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

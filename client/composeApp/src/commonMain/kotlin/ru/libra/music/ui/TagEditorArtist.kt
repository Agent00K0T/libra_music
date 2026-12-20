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


@Composable
internal fun ArtistEditor(artist: Artist, onClose: () -> Unit) {
    var name by remember { mutableStateOf(artist.name) }
    var media by remember(artist.id) { mutableStateOf(AppState.artistMediaPages[artist.id] ?: MediaInfo()) }
    var results by remember { mutableStateOf<List<ru.libra.music.data.AppleArtist>?>(null) }
    var picked by remember { mutableStateOf<ru.libra.music.data.AppleArtist?>(null) }
    var page by remember { mutableStateOf<ru.libra.music.data.ApplePage?>(null) }
    // страницы найденных исполнителей: из них берём аватары, и при выборе второй раз идти к Apple не нужно
    val pages = remember { androidx.compose.runtime.mutableStateMapOf<String, ru.libra.music.data.ApplePage>() }
    var busy by remember { mutableStateOf(false) }
    var cropping by remember { mutableStateOf(false) }
    val api = AppState.api
    fun cacheArtistMedia(info: MediaInfo) {
        media = info
        AppState.putPage(AppState.artistMediaPages, artist.id, info)
        AppState.artistMediaVersions[artist.id] = TagEditorState.version
    }
    fun reloadMedia() = AppState.launch { a -> cacheArtistMedia(a.artistMedia(artist.name)) }
    val photo = media.media["photo"]
    if (cropping && api != null && photo != null) {
        PhotoCropDialog(api.mediaUrl("artist", "photo", media.key) + "&v=${photo.updatedAt}", onFailed = { cropping = false }) { crop ->
            cropping = false
            AppState.launch { a ->
                a.setMediaCrop("artist", "photo", media.key, crop)
                cacheArtistMedia(a.artistMedia(artist.name))
                TagEditorState.savedMedia()
            }
        }
    }
    LaunchedEffect(artist.id) { reloadMedia() }
    EditorDialog(
        onDismissRequest = onClose,
        title = { Text(t("artist")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Field(t("name"), name, { name = it })
                Text(t("renaming_changes_tags_on_all_tracks_by_this_arti"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                // ---- фото и анимированная шапка: поиск в Apple Music по кнопке, с предпросмотром
                val extended = AppState.extendedDecorActive
                Spacer(Modifier.height(16.dp))
                Text(if (extended) t("photo_and_logo") else t("artist_photo"), style = MaterialTheme.typography.titleSmall)
                // нажатие на фото или логотип загружает файл; новое фото сразу идёт на выбор кадра
                val key = media.key.ifEmpty { artist.name.lowercase() }
                val photoSink = ImageSink(
                    image = { a, img -> a.uploadMedia("artist", "photo", key, img.bytes, img.mime) },
                    url = { a, url -> a.setMediaUrl("artist", "photo", key, url) },
                    done = { AppState.launch { a -> cacheArtistMedia(a.artistMedia(artist.name)); TagEditorState.savedMedia(); cropping = true } },
                )
                val logoSink = ImageSink(
                    image = { a, img -> a.uploadMedia("artist", "logo", key, img.bytes, img.mime) },
                    url = { a, url -> a.setMediaUrl("artist", "logo", key, url) },
                    done = { reloadMedia(); TagEditorState.savedMedia(); AppState.say(t("logo_saved")) },
                )
                var photoMenu by remember { mutableStateOf(false) }
                var logoMenu by remember { mutableStateOf(false) }
                if (api != null) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MediaPreview(t("photo"), if ("photo" in media.media) api.mediaUrl("artist", "photo", media.key) + "&v=${media.media["photo"]?.updatedAt}" else null,
                        square = true, extra = if (extended && "header" in media.media) t("animated_header") else null,
                        onClick = { photoMenu = true }, menu = { ImageSourceMenu(photoSink, photoMenu) { photoMenu = false } },
                        onRemove = if ("photo" in media.media) ({
                            AppState.launch { a -> a.deleteMedia("artist", "photo", media.key); reloadMedia(); TagEditorState.savedMedia() }
                        }) else null)
                    if (extended) MediaPreview(t("logo"), if ("logo" in media.media) api.mediaUrl("artist", "logo", media.key) + "&v=${media.media["logo"]?.updatedAt}" else null,
                        square = false,
                        onClick = { logoMenu = true }, menu = { ImageSourceMenu(logoSink, logoMenu) { logoMenu = false } },
                        onRemove = if ("logo" in media.media) ({
                            AppState.launch { a -> a.deleteMedia("artist", "logo", media.key); reloadMedia(); TagEditorState.savedMedia() }
                        }) else null)
                }
                Text(
                    if (extended) t("choose_a_photo_or_logo_from_a_file_clipboard_or")
                    else t("choose_a_photo_from_a_file_clipboard_or_link"),
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (AppState.applePluginActive) TextButton(enabled = !busy, onClick = {
                    busy = true; picked = null; page = null
                    AppState.launch { a -> try { results = a.appleArtists(name.ifBlank { artist.name }) } finally { busy = false } }
                }) { Icon(Icons.Rounded.Search, null); Spacer(Modifier.width(6.dp)); Text(t("search_apple_music")) }
                if (busy) CircularProgressIndicator(Modifier.padding(8.dp).size(28.dp))
                val p = page
                if (picked != null && p != null) {
                    var takePhoto by remember(p) { mutableStateOf(p.photo.isNotEmpty()) }
                    var takeLogo by remember(p) { mutableStateOf(p.logo.isNotEmpty()) }
                    var takeHeader by remember(p) { mutableStateOf(p.videos.isNotEmpty()) }
                    Text(t("found_x", picked!!.artist), style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MediaPreview(t("photo"), p.photo.ifEmpty { null }?.replace("1200x1200cc", "400x400cc"), square = true)
                        MediaPreview(t("logo"), p.logo.ifEmpty { null }, square = false)
                    }
                    if (p.photo.isNotEmpty()) CheckLine(t("photo"), takePhoto) { takePhoto = it }
                    if (p.logo.isNotEmpty()) CheckLine(t("logo"), takeLogo) { takeLogo = it }
                    if (p.videos.isNotEmpty()) CheckLine(t("animated_header_2"), takeHeader) { takeHeader = it }
                    if (p.photo.isEmpty() && p.logo.isEmpty() && p.videos.isEmpty()) Text(t("no_photo_or_logo_found_on_this_page"),
                        style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(enabled = !busy && (takePhoto || takeLogo || takeHeader), onClick = {
                            busy = true
                            AppState.launch { a ->
                                try {
                                    a.appleImport("artist", picked!!.url, artist = artist.name,
                                        kinds = listOfNotNull("photo".takeIf { takePhoto }, "logo".takeIf { takeLogo }, "header".takeIf { takeHeader }))
                                    AppState.say(t("saved")); cacheArtistMedia(a.artistMedia(artist.name)); TagEditorState.savedMedia(); picked = null; page = null; results = null
                                    // новое фото — сразу выбрать кадр для шапки
                                    if (takePhoto) cropping = true
                                } finally { busy = false }
                            }
                        }) { Text(t("save_selected")) }
                        TextButton(onClick = { picked = null; page = null }) { Text(t("choose_another")) }
                    }
                } else results?.let { list ->
                    if (list.isEmpty()) Text(t("no_results_found"), style = MaterialTheme.typography.bodySmall)
                    list.take(8).forEach { r ->
                        // только что нажат поиск: страницы подгружаем для показанных результатов
                        LaunchedEffect(r.url) {
                            if (r.url !in pages) api?.let { a -> runCatching { pages[r.url] = a.applePage(r.url) } }
                        }
                        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).handCursor().clickable {
                            picked = r
                            val known = pages[r.url]
                            if (known != null) page = known
                            else {
                                busy = true
                                AppState.launch { a -> try { page = a.applePage(r.url) } finally { busy = false } }
                            }
                        }.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Person, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                pages[r.url]?.photo?.takeIf { it.isNotEmpty() }?.let { photoUrl ->
                                    AsyncImage(photoUrl.replace("1200x1200cc", "132x132cc"), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(r.artist, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && name != artist.name, onClick = {
                AppState.launch { a ->
                    a.renameArtist(artist.id, name.trim())
                    AppState.say(t("artist_renamed"))
                    TagEditorState.saved()
                    AppState.refreshSoon()
                    onClose()
                }
            }) { Text(t("rename")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("close")) } },
    )
}


/** На ПК — обычное окно поверх; на телефоне — на весь экран (заголовок и «Сохранить» сверху). */

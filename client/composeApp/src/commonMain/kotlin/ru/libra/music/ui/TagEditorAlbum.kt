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
internal fun AlbumEditor(album: Album, onClose: () -> Unit) {
    var name by remember { mutableStateOf(album.name) }
    var artist by remember { mutableStateOf(album.artist) }
    var year by remember { mutableStateOf(album.year.takeIf { it > 0 }?.toString() ?: "") }
    var genre by remember { mutableStateOf(album.genre) }
    var pendingCoverAction by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val api = AppState.api
    var media by remember(album.id) { mutableStateOf(AppState.albumMediaPages[album.id] ?: MediaInfo()) }
    var busy by remember { mutableStateOf(false) }
    val reloadMedia: () -> Unit = {
        if (api != null) AppState.launch { a ->
            val fresh = runCatching { a.albumMedia(album.artist, album.name) }.getOrDefault(MediaInfo())
            media = fresh
            AppState.putPage(AppState.albumMediaPages, album.id, fresh)
            AppState.albumMediaVersions[album.id] = TagEditorState.version
        }
    }
    LaunchedEffect(album.id, TagEditorState.version) { reloadMedia() }
    EditorDialog(
        onDismissRequest = onClose,
        title = { Text(t("album")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(t("changes_apply_to_all_tracks_in_the_album"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                CoverEditor(
                    album.coverArt,
                    CoverTarget(albumId = album.id, albumArtist = album.artist, album = album.name),
                    t("for_all_tracks_in_the_album"),
                    onAskAlbumOnly = { action -> pendingCoverAction = action },
                )
                if (api != null && AppState.extendedDecorActive) {
                    var bgMenu by remember { mutableStateOf(false) }
                    var bannerMenu by remember { mutableStateOf(false) }
                    val mediaKey = media.key.ifEmpty { AppState.albumKey(album.artist, album.name) }
                    val bgSink = ImageSink(
                        image = { a, img -> a.uploadMedia("album", "background", mediaKey, img.bytes, img.mime) },
                        url = { a, url -> a.setMediaUrl("album", "background", mediaKey, url) },
                        done = { reloadMedia(); TagEditorState.savedMedia() },
                        busy = { busy = it },
                    )
                    val bannerSink = ImageSink(
                        image = { a, img -> a.uploadMedia("album", "banner", mediaKey, img.bytes, img.mime) },
                        url = { a, url -> a.setMediaUrl("album", "banner", mediaKey, url) },
                        done = { reloadMedia(); TagEditorState.savedMedia() },
                        busy = { busy = it },
                    )
                    Row(Modifier.padding(top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MediaPreview(
                            t("background"),
                            if ("background" in media.media) api.mediaUrl("album", "background", media.key) + "&v=${media.media["background"]?.updatedAt}" else null,
                            square = false,
                            onClick = { bgMenu = true },
                            menu = { ImageSourceMenu(bgSink, bgMenu) { bgMenu = false } },
                            onRemove = if ("background" in media.media) ({
                                AppState.launch { a -> a.deleteMedia("album", "background", media.key); reloadMedia(); TagEditorState.savedMedia() }
                            }) else null,
                        )
                        MediaPreview(
                            t("banner"),
                            if ("banner" in media.media) api.mediaUrl("album", "banner", media.key) + "&v=${media.media["banner"]?.updatedAt}" else null,
                            square = false,
                            onClick = { bannerMenu = true },
                            menu = { ImageSourceMenu(bannerSink, bannerMenu) { bannerMenu = false } },
                            onRemove = if ("banner" in media.media) ({
                                AppState.launch { a -> a.deleteMedia("album", "banner", media.key); reloadMedia(); TagEditorState.savedMedia() }
                            }) else null,
                        )
                    }
                    Text(
                        t("tap_background_or_banner_file_clipboard_or_link"),
                        Modifier.padding(bottom = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (busy) CircularProgressIndicator(Modifier.padding(bottom = 8.dp).size(24.dp))
                }
                if (AppState.extendedDecorActive) {
                    TagAutoSearchBlock(
                        kind = "album",
                        artist = artist,
                        album = name,
                        title = "",
                        onApply = { c ->
                            if (c.album.isNotBlank()) name = c.album
                            if (c.albumArtist.isNotBlank()) artist = c.albumArtist
                            else if (c.artists.isNotEmpty()) artist = c.artists.first()
                            if (c.year > 0) year = c.year.toString()
                            if (c.genre.isNotBlank()) genre = c.genre
                            if (AppState.extendedDecorActive && (c.coverUrl.isNotBlank() || c.appleUrl.isNotBlank())) {
                                val target = CoverTarget(albumId = album.id, albumArtist = artist, album = name)
                                pendingCoverAction = { only -> applyCandidateCover(c, target, albumOnly = only) }
                            } else {
                                applyCandidateCover(c, CoverTarget(albumId = album.id, albumArtist = artist, album = name), albumOnly = false)
                            }
                        },
                    )
                }
                Field(t("album"), name, { name = it })
                Field(t("album_artist"), artist, { artist = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(t("year"), year, { year = it.filter(Char::isDigit) }, true, Modifier.weight(1f))
                    Field(t("genre"), genre, { genre = it }, modifier = Modifier.weight(2f))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                AppState.launch { a ->
                    a.editAlbum(album.id, buildJsonObject {
                        put("album", name.trim()); put("album_artist", artist.trim()); put("genre", genre.trim()); put("year", year.toIntOrNull() ?: 0)
                    })
                    AppState.say(t("album_updated"))
                    TagEditorState.saved()
                    onClose()
                }
            }) { Text(t("save")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("cancel")) } },
    )
    pendingCoverAction?.let { applyChoice ->
        AlertDialog(
            onDismissRequest = { pendingCoverAction = null },
            title = { Text(t("cover_apply_scope_title")) },
            text = { Text(t("cover_apply_scope_text")) },
            confirmButton = {
                TextButton(onClick = { pendingCoverAction = null; applyChoice(false) }) { Text(t("cover_for_all_tracks")) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { pendingCoverAction = null; applyChoice(true) }) { Text(t("cover_album_only")) }
                    TextButton(onClick = { pendingCoverAction = null }) { Text(t("cancel")) }
                }
            },
        )
    }
}

/** Поиск обложки в Apple Music — только по нажатию: выбор результата → обложка (и анимированная, если есть). */

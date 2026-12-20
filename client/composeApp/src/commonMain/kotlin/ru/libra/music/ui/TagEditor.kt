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


/** Какой редактор открыт: трек, альбом или исполнитель. После сохранения version++ — экраны перечитывают данные. */
object TagEditorState {
    var track by mutableStateOf<Song?>(null)
    var album by mutableStateOf<Album?>(null)
    var artist by mutableStateOf<Artist?>(null)
    var version by mutableIntStateOf(0)

    fun openTrack(s: Song) { track = s }
    fun openAlbum(a: Album) { album = a }
    fun openArtist(a: Artist) { artist = a }
    fun saved() { version++; ru.libra.music.data.coverVersion++; AppState.refreshAll() }
    /** Сменилось только медиа исполнителя: страницу обновить, а весь список треков заново не качать. */
    fun savedMedia() { version++; ru.libra.music.data.coverVersion++ }
}

@Composable
fun TagEditors() {
    TagEditorState.track?.let { TrackEditor(it) { TagEditorState.track = null } }
    TagEditorState.album?.let { AlbumEditor(it) { TagEditorState.album = null } }
    TagEditorState.artist?.let { ArtistEditor(it) { TagEditorState.artist = null } }
}

@Composable
internal fun Field(label: String, value: String, onChange: (String) -> Unit, number: Boolean = false, modifier: Modifier = Modifier.fillMaxWidth()) {
    OutlinedTextField(value, onChange, modifier.padding(vertical = 4.dp), label = { Text(label) }, singleLine = true,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default)
}

@Composable
internal fun TrackEditor(song: Song, onClose: () -> Unit) {
    var loaded by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf(song.title) }
    val artists = remember { mutableStateListOf<String>().apply { addAll(song.artistList.map { it.name }) } }
    var album by remember { mutableStateOf(song.album) }
    var albumArtist by remember { mutableStateOf(song.albumArtistName) }
    var track by remember { mutableStateOf(song.track.takeIf { it > 0 }?.toString() ?: "") }
    var disc by remember { mutableStateOf(song.discNumber.takeIf { it > 0 }?.toString() ?: "") }
    var year by remember { mutableStateOf(song.year.takeIf { it > 0 }?.toString() ?: "") }
    var genre by remember { mutableStateOf(song.genre) }
    var path by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(song.id) {
        AppState.launch { a ->
            val t = a.trackTags(song.id)
            path = t.path
            title = t.tags.title; artists.clear(); artists.addAll(t.tags.artists.ifEmpty { listOf("") }); album = t.tags.album
            albumArtist = t.tags.albumArtist; track = t.tags.track.takeIf { it > 0 }?.toString() ?: ""
            disc = t.tags.disc.takeIf { it > 0 }?.toString() ?: ""; year = t.tags.year.takeIf { it > 0 }?.toString() ?: ""
            genre = t.tags.genre; loaded = true
        }
    }
    EditorDialog(
        onDismissRequest = onClose,
        title = { Text(t("track_tags")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (path.isNotEmpty()) Text(path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                CoverEditor(song.coverArt, CoverTarget(songId = song.id), t("for_this_track_only"))
                if (AppState.extendedDecorActive) {
                    TagAutoSearchBlock(
                        kind = "track",
                        artist = artists.firstOrNull { it.isNotBlank() } ?: albumArtist,
                        title = title,
                        album = album,
                        onApply = { c ->
                            if (c.title.isNotBlank()) title = c.title
                            if (c.artists.isNotEmpty()) { artists.clear(); artists.addAll(c.artists) }
                            if (c.album.isNotBlank()) album = c.album
                            if (c.albumArtist.isNotBlank()) albumArtist = c.albumArtist
                            if (c.year > 0) year = c.year.toString()
                            if (c.genre.isNotBlank()) genre = c.genre
                            if (c.track > 0) track = c.track.toString()
                            if (c.disc > 0) disc = c.disc.toString()
                            applyCandidateCover(c, CoverTarget(songId = song.id))
                        },
                    )
                }
                Field(t("title"), title, { title = it })
                // несколько полей исполнителя — каждый исполнитель отдельно (мульти-тег ARTISTS)
                artists.forEachIndexed { i, a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Field(if (i == 0) t("artist") else t("artist_x_2", i + 1), a, { artists[i] = it }, modifier = Modifier.weight(1f))
                        if (artists.size > 1) IconButton(onClick = { artists.removeAt(i) }) { Icon(Icons.Rounded.Close, t("remove")) }
                    }
                }
                TextButton(onClick = { artists.add("") }) { Icon(Icons.Rounded.Add, null); Text(t("add_artist")) }
                Field(t("album"), album, { album = it })
                Field(t("album_artist"), albumArtist, { albumArtist = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field("№", track, { track = it.filter(Char::isDigit) }, true, Modifier.weight(1f))
                    Field(t("disc"), disc, { disc = it.filter(Char::isDigit) }, true, Modifier.weight(1f))
                    Field(t("year"), year, { year = it.filter(Char::isDigit) }, true, Modifier.weight(1f))
                }
                Field(t("genre"), genre, { genre = it })
                if (!loaded) Text(t("reading_file"), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = loaded && !saving, onClick = {
                saving = true
                AppState.launch { a ->
                    a.editTrack(song.id, buildJsonObject {
                        put("title", title.trim())
                        put("artists", JsonArray(artists.map { it.trim() }.filter { it.isNotEmpty() }.map(::JsonPrimitive)))
                        put("album", album.trim()); put("album_artist", albumArtist.trim()); put("genre", genre.trim())
                        put("track", track.toIntOrNull() ?: 0); put("disc", disc.toIntOrNull() ?: 0); put("year", year.toIntOrNull() ?: 0)
                    })
                    AppState.say(t("tags_saved"))
                    TagEditorState.saved()
                    onClose()
                }
            }) { Text(t("save")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("cancel")) } },
    )
}


@Composable
fun EditorDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    if (!AppState.narrow) {
        AlertDialog(onDismissRequest = onDismissRequest, confirmButton = confirmButton, dismissButton = dismissButton, title = title, text = text)
        return
    }
    Dialog(onDismissRequest, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismissRequest) { Icon(Icons.Rounded.Close, t("close")) }
                    Box(Modifier.weight(1f)) { ProvideTextStyle(MaterialTheme.typography.titleLarge) { title() } }
                    confirmButton()
                }
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp)) { text() }
            }
        }
    }
}

/**
 * Фото квадратом, логотип на тёмной подложке (он обычно белый с прозрачностью).
 * С [onClick] плитка загружает файл, с [onRemove] в углу есть крестик.
 */

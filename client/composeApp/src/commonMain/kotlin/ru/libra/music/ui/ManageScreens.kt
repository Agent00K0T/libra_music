package ru.libra.music.ui

import ru.libra.music.t
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.UploadFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import ru.libra.music.data.LocalUploadInfo
import ru.libra.music.data.UploadItem
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import ru.libra.music.Platform
import ru.libra.music.data.DiskInfo
import ru.libra.music.data.DownloadJob
import ru.libra.music.data.DownloadsState
import ru.libra.music.data.Song
import ru.libra.music.data.Subscription
import ru.libra.music.data.TrashGroup

private const val DAY_MS = 86_400_000L
private const val MONTHS = 24
private const val DAYS_IN_WEEK = 7
private const val RECONNECT_MS = 5000L

fun fmtBytes(bytes: Long): String {
    val gb = bytes / 1_073_741_824.0
    return when {
        gb >= 100 -> t("x_gb", gb.toInt())
        gb >= 1 -> t("x_gb", (gb * 10).toInt() / 10.0)
        else -> t("x_mb", bytes / 1_048_576)
    }
}

/** Подтверждение удаления: файлы не исчезают сразу, поэтому и текст об этом. */
@Composable
fun DeleteDialog(what: String, onClose: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("delete_x", what)) },
        text = { Text(t("files_will_move_to_trash_and_stay_there_for_a_we")) },
        confirmButton = { TextButton(onClick = { onClose(); onConfirm() }) { Text(t("delete"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onClose) { Text(t("cancel")) } },
    )
}

@Composable
fun TrashScreen() {
    val actions = AppState.collections
    val items = if (!actions.trashLoaded) null else if (actions.clearing) emptyList() else actions.trash.visible
    var clearAll by remember { mutableStateOf(false) }
    LaunchedEffect(actions) { actions.loadTrash() }
    if (clearAll) AlertDialog(
        onDismissRequest = { clearAll = false },
        title = { Text(t("empty_trash")) },
        text = { Text(t("all_files_here_will_be_permanently_deleted_and_c")) },
        confirmButton = {
            TextButton(onClick = { clearAll = false; actions.clearTrash() }) {
                Text(t("delete_all"), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { clearAll = false }) { Text(t("cancel")) } },
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
        item {
            TopBar(t("trash"), back = true) {
                if (!items.isNullOrEmpty()) TipIconButton(t("clear_all"), { clearAll = true }, enabled = !actions.trash.editing) { Icon(Icons.Rounded.DeleteForever, t("clear_all")) }
            }
            Text(t("items_in_trash_are_permanently_deleted_after_a_w"), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val list = items
        if (list == null) { item { EmptyState(t("loading")) }; return@LazyColumn }
        if (list.isEmpty()) { item { EmptyState(t("nothing_here"), Icons.Rounded.Delete) }; return@LazyColumn }
        items(list, key = { it.id }) { g ->
            val days = ((g.expiresAt - Platform.nowMs()) / DAY_MS + 1).toInt().coerceAtLeast(1)
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(g.cover, Modifier.size(52.dp), size = 150, shape = MaterialTheme.shapes.small)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(g.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(g.artist.takeIf { it.isNotEmpty() }, if (g.kind == "album") tracksCount(g.tracks) else null,
                        t("days_remaining", plural(days, "день", "дня", "дней"))).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
                TipIconButton(t("restore"), {
                    actions.removeTrash(g, restore = true)
                }) { Icon(Icons.Rounded.Restore, t("restore")) }
                TipIconButton(t("delete_permanently"), { actions.removeTrash(g, restore = false) }) {
                    Icon(Icons.Rounded.DeleteForever, t("delete_permanently"), tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun LinkField(label: String, hint: String, action: String, onSubmit: (String, () -> Unit) -> Unit) {
    var url by remember { mutableStateOf("") }
    val send = { if (url.isNotBlank()) onSubmit(url.trim()) { url = "" } }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text(label) }, placeholder = { Text(hint, maxLines = 1) }, singleLine = true,
            shape = MaterialTheme.shapes.medium, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { send() }))
        Spacer(Modifier.height(8.dp))
        Button(onClick = send, Modifier.fillMaxWidth().height(48.dp).handCursor(), enabled = url.isNotBlank(), shape = MaterialTheme.shapes.medium) { Text(action) }
    }
}

/** Передача файлов на сервер: живёт в AppState, поэтому не прерывается при уходе с экрана. */
private const val PROGRESS_STEP_MS = 100L

internal object LocalUpload {
    class Entry(val name: String, val size: Long)

    var files by mutableStateOf<List<Entry>>(emptyList())
    var current by mutableStateOf(0)
    var sent by mutableStateOf(0L)
    var id by mutableStateOf("")
    private var job: Job? = null

    val active get() = files.isNotEmpty()

    fun start() = AppState.launch { _ ->
        val picked = pickFiles()
        if (picked.isNotEmpty()) startFiles(picked)
    }

    fun startFiles(picked: List<PickedFile>) = AppState.launch { api ->
        if (picked.isEmpty()) return@launch
        job = currentCoroutineContext()[Job]
        var created = ""
        try {
            startUploadBackground()
            created = api.createUpload().id
            id = created
            files = picked.map { Entry(it.name, it.size) }
            picked.forEachIndexed { i, f ->
                current = i
                sent = 0
                // передача сообщает о каждых 64 КБ (сотни раз в секунду) — экрану хватает 10 обновлений в секунду
                var shownAt = 0L
                sendFile(f, api.uploadFileUrl(created, f.name), api.uploadToken) { n ->
                    val now = ru.libra.music.Platform.nowMs()
                    if (now - shownAt >= PROGRESS_STEP_MS || n >= f.size) { shownAt = now; sent = n }
                }
            }
            files = emptyList()
            api.scanUpload(created)
        } catch (e: Exception) {
            files = emptyList()
            // оборванная передача не должна оставлять файлы на сервере
            if (created.isNotEmpty()) withContext(NonCancellable) { runCatching { api.cancelUpload(created) } }
            if (e !is CancellationException) AppState.say(e.message ?: t("no_files_uploaded"))
        } finally {
            stopUploadBackground()
        }
    }

    fun cancel() { job?.cancel() }
}

@Composable
private fun TransferCard() {
    val files = LocalUpload.files
    val total = files.sumOf { it.size }.coerceAtLeast(1)
    val before = files.take(LocalUpload.current).sumOf { it.size }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("transfer_file_x_of_x_x_of_x", LocalUpload.current + 1, files.size, fmtBytes(before + LocalUpload.sent), fmtBytes(total)),
                Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TipIconButton(t("cancel_2"), { LocalUpload.cancel() }) { Icon(Icons.Rounded.Close, t("cancel_2")) }
        }
        LinearProgressIndicator({ ((before + LocalUpload.sent).toFloat() / total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
        files.forEachIndexed { i, f ->
            val part = when {
                i < LocalUpload.current -> 1f
                i == LocalUpload.current && f.size > 0 -> (LocalUpload.sent.toFloat() / f.size).coerceIn(0f, 1f)
                else -> 0f
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(8.dp))
                Text("${(part * 100).toInt()} %", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Предварительный список: в библиотеку файлы попадут только после подтверждения. */
private fun LazyListScope.uploadPreview(u: LocalUploadInfo, items: List<UploadItem>, compress: Boolean, onCompress: (Boolean) -> Unit) {
    item(key = "preview-${u.id}") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(t("review_the_list_x", tracksCount(u.total)), style = MaterialTheme.typography.titleMedium)
            val notes = buildList {
                if (u.other > 0) add(t("non_audio_files_to_skip_x", u.other))
            }
            if (notes.isNotEmpty()) Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (u.error.isNotEmpty()) Text(u.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth().clickable { onCompress(!compress) }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(compress, onCompress)
                Text(t("convert_flac_and_high_bitrate_audio_to_opus_160"), style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { AppState.launch { it.commitUpload(u.id, compress) } }, Modifier.handCursor()) { Text(t("add_to_library")) }
                OutlinedButton(onClick = { AppState.launch { it.cancelUpload(u.id) } }, Modifier.handCursor()) { Text(t("cancel")) }
            }
        }
    }
    items(items, key = { "${u.id}/${it.file}" }) { x ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (x.track > 0) x.track.toString() else "–", Modifier.width(32.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(x.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(x.artist.ifEmpty { t("artist_not_specified") }, x.album).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (x.error.isNotEmpty()) Text(x.error, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun UploadRow(u: LocalUploadInfo) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val title = when (u.status) {
                    "receiving" -> t("transfer_interrupted_2")
                    "scanning" -> t("processing_files")
                    "importing" -> t("added_x_of_x", u.done, u.total)
                    "done" -> t("uploaded_x", tracksCount(u.done)) + if (u.failed > 0) t("failed_x", u.failed) else ""
                    else -> t("upload_failed")
                }
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (u.current.isNotEmpty()) Text(u.current, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (u.error.isNotEmpty()) Text(u.error, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.error)
            }
            if (u.status == "receiving") TipIconButton(t("remove"), { AppState.launch { it.cancelUpload(u.id) } }) { Icon(Icons.Rounded.Delete, t("remove")) }
        }
        when (u.status) {
            "scanning" -> LinearProgressIndicator(Modifier.fillMaxWidth())
            "importing" -> LinearProgressIndicator({ if (u.total > 0) (u.done + u.failed).toFloat() / u.total else 0f }, Modifier.fillMaxWidth())
        }
    }
}

/** Подписка из экрана скачивания и из меню автора. [onDelete] — только если подписка уже есть. */
@Composable
fun SubscriptionDialog(title: String, initialUrl: String, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null, onSave: (String, Boolean) -> Unit) {
    var url by remember { mutableStateOf(initialUrl) }
    var backfill by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text(t("artist_link")) }, singleLine = true,
                    placeholder = { Text(t("channel_or_artist_page"), maxLines = 1) }, shape = MaterialTheme.shapes.medium)
                BackfillCheck(backfill) { backfill = it }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(url.trim(), backfill) }, enabled = url.isNotBlank()) { Text(t("save")) } },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text(t("unsubscribe")) }
                TextButton(onClick = onDismiss) { Text(t("cancel")) }
            }
        },
    )
}

@Composable
private fun BackfillCheck(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange)
        Text(t("download_all_missing_items"), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Экран следит за сервером долгим запросом: ответ приходит, когда что-то изменилось. */
@Composable
fun DownloadsScreen() {
    val actions = AppState.collections
    var state by remember { mutableStateOf(DownloadsState()) }
    // пока нет первого ответа, пустой экран нельзя показывать как пустой список: сервер под нагрузкой отвечает долго
    var loaded by remember { mutableStateOf(false) }
    var unreachable by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val api = AppState.api ?: return@LaunchedEffect
        var since: Int? = null
        var finished: Int? = null
        while (isActive) {
            val stamp = actions.subscriptions.revision
            val r = runCatching { api.downloads(since) }.getOrNull()
            if (r == null) { unreachable = true; delay(RECONNECT_MS); continue }
            unreachable = false
            loaded = true
            state = r
            actions.linkDownloadsAvailable = r.linkDownloads
            actions.receiveSubscriptions(stamp, r.subscriptions)
            since = if (stamp == actions.subscriptions.revision) r.version else null
            val doneNow = (r.jobCounts["done"] ?: 0) + r.uploads.count { it.status == "done" }
            // скачалось новое: библиотека на сервере уже обновляется, список на устройстве догонит её
            if (finished != null && doneNow > finished) AppState.refreshSoon()
            finished = doneNow
        }
    }
    // предварительный список большой, поэтому он запрашивается отдельно и только для готовой загрузки
    val ready = state.uploads.firstOrNull { it.status == "ready" }
    var items by remember { mutableStateOf<List<UploadItem>>(emptyList()) }
    var compress by remember(ready?.id) { mutableStateOf(false) }
    LaunchedEffect(ready?.id) {
        items = emptyList()
        if (ready != null) AppState.launch { items = it.uploadDetail(ready.id).items }
    }
    var subUrl by remember { mutableStateOf("") }
    var backfill by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Subscription?>(null) }
    val artistIds by produceState(emptyMap<String, String>(), AppState.songs) {
        val songs = AppState.songs
        value = withContext(Dispatchers.Default) { songs.flatMap { it.artistList }.associate { it.name.lowercase() to it.id } }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
        item {
            TopBar(t("upload_music"), back = true)
            if (loaded && state.linkDownloads && AppState.downloadsPluginActive) {
                LinkField(t("track_or_album_link"), t("paste_a_track_or_album_link"), t("upload_to_library")) { url, clear ->
                    AppState.launch { a -> a.addDownload(url); clear() }
                }
            }
            SectionTitle(t("your_files"))
            OutlinedButton(onClick = { LocalUpload.start() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(48.dp).handCursor(),
                enabled = !LocalUpload.active, shape = MaterialTheme.shapes.medium) {
                Icon(Icons.Rounded.UploadFile, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(t("upload_audio_and_archives"))
            }
        }
        if (!loaded) item(key = "loading") {
            Text(if (unreachable) t("server_did_not_respond_retrying") else t("loading_jobs_and_subscriptions"),
                Modifier.padding(horizontal = 16.dp, vertical = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (LocalUpload.active) item(key = "transfer") { TransferCard() }
        // пока идёт передача с этого устройства, о ней говорит карточка выше
        items(state.uploads.filter { it.status != "ready" && !(LocalUpload.active && it.id == LocalUpload.id) }, key = { "up-${it.id}" }) { UploadRow(it) }
        if (ready != null) uploadPreview(ready, items, compress) { compress = it }
        val active = state.jobs
        val clearable = (state.jobCounts["done"] ?: 0) + (state.jobCounts["failed"] ?: 0) > 0 || state.uploads.any { it.status == "done" || it.status == "failed" }
        if (active.isNotEmpty() || clearable) item {
            SectionTitle(t("downloads"), action = {
                if (clearable) TextButton(onClick = { AppState.launch { it.clearDownloads() } }) { Text(t("clear_completed")) }
            })
        }
        items(active, key = { it.id }) { JobRow(it) }
        val moreJobs = state.jobCounts.values.sum() - active.size
        if (moreJobs > 0) item(key = "more-jobs") {
            Text(t("x_more", moreJobs), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (loaded && state.linkDownloads && AppState.downloadsPluginActive) item {
            SectionTitle(t("artist_subscriptions"), action = {
                if (actions.subscriptions.visible.isNotEmpty()) TipIconButton(t("check_now"), { AppState.launch { it.pollSubscriptions() } }) { Icon(Icons.Rounded.Refresh, t("check_now")) }
            })
            Text(t("every_friday_at_4_00_the_server_uploads_new_rele"),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                OutlinedTextField(subUrl, { subUrl = it }, Modifier.fillMaxWidth(), label = { Text(t("artist_link")) },
                    placeholder = { Text(t("channel_or_artist_page"), maxLines = 1) }, singleLine = true, shape = MaterialTheme.shapes.medium)
                BackfillCheck(backfill) { backfill = it }
                Button(onClick = {
                    val url = subUrl.trim(); val all = backfill
                    actions.saveSubscription(null, url, all) {
                        if (subUrl.trim() == url && backfill == all) { subUrl = ""; backfill = false }
                    }
                }, Modifier.fillMaxWidth().height(48.dp).handCursor(), enabled = subUrl.isNotBlank(), shape = MaterialTheme.shapes.medium) { Text(t("subscribe")) }
            }
        }
        if (loaded && state.linkDownloads && AppState.downloadsPluginActive) {
            items(actions.subscriptions.visible, key = { it.id }) { s ->
                SubscriptionRow(s, s.artistId.ifEmpty { artistIds[s.title.lowercase()].orEmpty() }) { editing = s }
            }
        }
    }
    editing?.let { s ->
        SubscriptionDialog(t("edit_link"), s.url, { editing = null }) { url, all ->
            editing = null
            actions.saveSubscription(s, url, all)
        }
    }
}

@Composable
private fun JobRow(job: DownloadJob) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            when (job.status) {
                "done" -> Icon(Icons.Rounded.CheckCircle, t("done"), tint = MaterialTheme.colorScheme.primary)
                "failed" -> Icon(Icons.Rounded.ErrorOutline, t("error"), tint = MaterialTheme.colorScheme.error)
                "running", "importing" -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                else -> Icon(Icons.Rounded.HourglassTop, t("queued"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(job.title.ifEmpty { job.url }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = when (job.status) {
                "done" -> (if (job.error.isNotEmpty()) t("x_x_of_x", job.error, job.done, job.total) else t("in_library_x", tracksCount(job.done))) +
                    if (job.skipped > 0) t("already_present_x", job.skipped) else ""
                "failed" -> job.error.ifEmpty { t("upload_failed_2") }
                "running" -> if (job.total > 0) t("uploaded_x_of_x", job.done, job.total) else t("uploading")
                "importing" -> t("adding_to_library")
                else -> t("queued")
            }
            Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis,
                color = if (job.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SubscriptionRow(s: Subscription, artistId: String, onEdit: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        // фото только из библиотеки; нет фото или автора — значок
        ArtistCover(artistId.ifEmpty { null }, Modifier.size(44.dp), size = 100)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.title.ifEmpty { s.url }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = when {
                s.error.isNotEmpty() -> s.error
                !s.ready -> if (s.backfill) t("checking_and_downloading") else t("checking_for_the_first_time")
                else -> t("known_releases_x_queued_x", s.known, s.newTotal)
            }
            Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (s.error.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TipIconButton(t("edit_link"), onEdit, enabled = !AppState.collections.subscriptions.busy(s.id)) { Icon(Icons.Rounded.Edit, t("edit_link")) }
        TipIconButton(t("unsubscribe"), { AppState.collections.unsubscribe(s) }, enabled = !AppState.collections.subscriptions.busy(s.id)) { Icon(Icons.Rounded.Delete, t("unsubscribe")) }
    }
}

private data class MonthBar(val month: String, val bytes: Long)

private data class LibrarySummary(
    val tracks: Int, val albums: Int, val artists: Int, val bytes: Long, val seconds: Long,
    val lastWeek: Long, val lastMonth: Long, val addedWeek: Int, val addedMonth: Int, val months: List<MonthBar>,
)

/** Рост считается по дате файла, а не по дате попадания на сервер. */
@OptIn(ExperimentalTime::class)
private fun summarize(songs: List<Song>, albums: Int): LibrarySummary {
    val today = Instant.fromEpochMilliseconds(Platform.nowMs()).toLocalDateTime(TimeZone.currentSystemDefault()).date
    val weekAgo = today.minus(DatePeriod(days = DAYS_IN_WEEK - 1)).toString()
    val monthAgo = today.minus(DatePeriod(days = 29)).toString()
    val monthStart = LocalDate(today.year, today.monthNumber, 1)
    val months = List(MONTHS) { monthStart.minus(DatePeriod(months = MONTHS - 1 - it)).toString().take(7) }
    val byMonth = HashMap<String, Long>()
    var lastWeek = 0L; var lastMonth = 0L; var addedWeek = 0; var addedMonth = 0
    val artists = HashSet<String>()
    for (s in songs) {
        s.artistList.forEach { artists += it.name }
        val day = s.fileDate
        if (day.isEmpty()) continue
        if (day >= weekAgo) { lastWeek += s.size; addedWeek++ }
        if (day >= monthAgo) { lastMonth += s.size; addedMonth++ }
        byMonth[day.take(7)] = (byMonth[day.take(7)] ?: 0) + s.size
    }
    val bars = months.map { MonthBar(it, byMonth[it] ?: 0) }
    return LibrarySummary(songs.size, albums, artists.size, songs.sumOf { it.size }, songs.sumOf { it.duration.toLong() },
        lastWeek, lastMonth, addedWeek, addedMonth, bars)
}

/** Вес и рост библиотеки: всё считается из списка на устройстве, с сервера нужно только место на диске. */
@Composable
fun LibraryStatsScreen() {
    val songs = AppState.songs
    val albums = AppState.albums.size
    val summary by produceState<LibrarySummary?>(null, songs, albums) {
        value = withContext(Dispatchers.Default) { if (songs.isEmpty()) null else summarize(songs, albums) }
    }
    var disk by remember { mutableStateOf<DiskInfo?>(null) }
    LaunchedEffect(Unit) { AppState.launch { disk = it.disk() } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Box(Modifier.padding(start = 0.dp)) { TopBar(t("library"), back = true) } }
        val s = summary
        if (s == null) { item { EmptyState(t("loading")) }; return@LazyColumn }
        item {
            StatCard {
                Text(t("library_size"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(fmtBytes(s.bytes), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
                Text("${tracksCount(s.tracks)} · ${plural(s.albums, "альбом", "альбома", "альбомов")} · ${plural(s.artists, "исполнитель", "исполнителя", "исполнителей")}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(t("continuous_playback_days", plural((s.seconds / 86400).toInt(), "день", "дня", "дней")),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            StatCard {
                Text(t("growth"), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("+${fmtBytes(s.lastWeek)}", style = MaterialTheme.typography.headlineSmall)
                        Text(t("this_week_x", tracksCount(s.addedWeek)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("+${fmtBytes(s.lastMonth)}", style = MaterialTheme.typography.headlineSmall)
                        Text(t("last_30_days_x", tracksCount(s.addedMonth)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(16.dp))
                MonthBars(s.months)
                Text(t("by_month_over_x_years_based_on_file_date", MONTHS / 12), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        disk?.let { d ->
            item {
                StatCard {
                    Text(t("disk_space"), style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    Text(t("x_free_of_x", fmtBytes(d.free), fmtBytes(d.total)), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun StatCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surfaceContainer).padding(18.dp), content = content)
}

@Composable
private fun MonthBars(months: List<MonthBar>) {
    val max = months.maxOf { it.bytes }.coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(96.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        months.forEach { w ->
            Box(Modifier.weight(1f).fillMaxHeight((w.bytes.toFloat() / max).coerceIn(0.02f, 1f)).clip(RoundedCornerShape(4.dp))
                .background(if (w.bytes > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest))
        }
    }
}

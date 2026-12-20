package ru.libra.music.ui

import ru.libra.music.t
import androidx.compose.runtime.*
import ru.libra.music.data.Api
import ru.libra.music.data.Playlist
import ru.libra.music.data.Subscription
import ru.libra.music.data.TrashGroup

/** Серверные строки и видимые до ответа изменения. Ошибка снимает только свою правку. */
internal class EditableList<T : Any>(private val id: (T) -> String) {
    var confirmed by mutableStateOf<List<T>>(emptyList())
        private set
    private val pending = mutableStateMapOf<String, T?>()
    var revision = 0L
        private set
    val visible by derivedStateOf {
        val saved = confirmed.mapTo(HashSet(), id)
        pending.filterKeys { it !in saved }.values.filterNotNull() +
            confirmed.mapNotNull { if (id(it) in pending) pending[id(it)] else it }
    }
    fun busy(key: String) = key in pending
    val editing get() = pending.isNotEmpty()

    fun receive(stamp: Long, rows: List<T>) {
        if (stamp == revision && pending.isEmpty()) confirmed = rows
    }

    fun clearConfirmed() {
        confirmed = emptyList()
        revision++
    }

    suspend fun change(key: String, preview: T?, save: suspend () -> T?) {
        if (busy(key)) return
        pending[key] = preview
        revision++
        try {
            val result = save()
            val index = confirmed.indexOfFirst { id(it) == key }
            val rest = confirmed.filter { id(it) != key && (result == null || id(it) != id(result)) }.toMutableList()
            if (result != null) rest.add(index.coerceIn(0, rest.size), result)
            confirmed = rest
        } finally {
            pending.remove(key)
            revision++
        }
    }
}

internal class CollectionActions {
    val playlists = EditableList(Playlist::id)
    val subscriptions = EditableList(Subscription::id)
    val trash = EditableList(TrashGroup::id)
    val pages = mutableStateMapOf<String, Playlist>()
    private var serial = 0L
    var clearing by mutableStateOf(false)
        private set
    var trashLoaded by mutableStateOf(false)
        private set
    var subscriptionsLoaded by mutableStateOf(false)
        private set
    var linkDownloadsAvailable by mutableStateOf(true)

    suspend fun loadPlaylists(api: Api) {
        val stamp = playlists.revision
        playlists.receive(stamp, api.playlists())
    }

    fun loadPage(id: String) = AppState.launch { api ->
        val before = pages[id]
        val stamp = playlists.revision
        val fresh = api.playlist(id)
        if (pages[id] === before && !playlists.busy(id) && (stamp == playlists.revision || before == null)) {
            AppState.rememberPage(pages)
            pages[id] = fresh
        }
    }

    fun create(name: String, ids: List<String>) = AppState.launch { api ->
        val preview = Playlist("local-${++serial}", name, ids.size, entry = ids.mapNotNull(AppState.songById::get))
        AppState.say(t("creating_x", name))
        playlists.change(preview.id, preview) {
            val created = api.createPlaylist(name, ids)
            pages[created.id] = created
            created
        }
        cachePlaylists()
    }

    private suspend fun cachePlaylists() {
        if (this === AppState.collections) runCatching { AppState.writePlaylists() }
    }

    private fun edit(p: Playlist, change: (Playlist) -> Playlist?, send: suspend (Api) -> Unit) = AppState.launch { api ->
        if (playlists.busy(p.id)) return@launch
        val oldPage = pages[p.id]
        val summary = playlists.visible.firstOrNull { it.id == p.id } ?: p
        val preview = change(summary)
        if (oldPage != null) change(oldPage)?.let { pages[p.id] = it }
        try {
            playlists.change(p.id, preview) {
                send(api)
                if (preview == null) pages.remove(p.id)
                AppState.playlistCovers.remove(p.id)
                preview
            }
        } catch (e: Exception) {
            if (oldPage != null) pages[p.id] = oldPage
            throw e
        }
        cachePlaylists()
    }

    fun rename(p: Playlist, name: String) = edit(p, { it.copy(name = name) }) { it.renamePlaylist(p.id, name) }
    fun delete(p: Playlist) = edit(p, { null }) {
        it.deletePlaylist(p.id)
        if (AppState.screen == Screen.PlaylistPage(p.id)) AppState.back()
    }
    fun add(p: Playlist, ids: List<String>) {
        val songs = ids.mapNotNull(AppState.songById::get)
        AppState.say(t("adding_to_x", p.name))
        edit(p, { it.copy(songCount = it.songCount + ids.size, entry = it.entry + songs) }) { it.addToPlaylist(p.id, ids) }
    }

    fun receiveSubscriptions(stamp: Long, rows: List<Subscription>) {
        subscriptions.receive(stamp, rows)
        subscriptionsLoaded = true
    }

    fun saveSubscription(old: Subscription?, url: String, backfill: Boolean, artist: String = "", title: String = "", onSaved: () -> Unit = {}) = AppState.launch { api ->
        if (old == null && subscriptions.visible.any { subscriptions.busy(it.id) && it.url == url }) return@launch
        val item = (old ?: Subscription("local-${++serial}", artistId = artist, title = title)).let {
            it.copy(url = url, title = if (it.artistId.isEmpty()) url else it.title, backfill = backfill, ready = false, error = "")
        }
        subscriptions.change(item.id, item) {
            if (old == null) api.addSubscription(url, backfill, artist, title)
            else api.editSubscription(old.id, url, backfill)
        }
        onSaved()
    }

    fun unsubscribe(s: Subscription) = AppState.launch { api ->
        subscriptions.change(s.id, null) { api.deleteSubscription(s.id); null }
    }

    fun loadTrash() = AppState.launch { api ->
        val stamp = trash.revision
        trash.receive(stamp, api.trash())
        trashLoaded = true
    }

    fun removeTrash(group: TrashGroup, restore: Boolean) = AppState.launch { api ->
        if (clearing) return@launch
        trash.change(group.id, null) {
            if (restore) {
                api.restoreTrash(group.id)
                AppState.restored(group.id)
                AppState.refreshSoon()
            } else api.eraseTrash(group.id)
            null
        }
    }

    fun clearTrash() = AppState.launch { api ->
        if (clearing || trash.editing) return@launch
        clearing = true
        try {
            api.eraseTrash(null)
            trash.clearConfirmed()
        } finally {
            clearing = false
            loadTrash()
        }
    }
}

package ru.libra.music.data

import ru.libra.music.t
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpHeaders
import io.ktor.http.Headers
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.forms.formData
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonPrimitive
import ru.libra.music.Platform
import ru.libra.music.Prefs

class ApiException(message: String) : Exception(message)

/** Известные ответы сервера; неизвестные подробности сохраняются без изменений. */
internal fun translatedServerError(message: String): String = when (message) {
    "нужен вход" -> t("sign_in_required")
    "сессия истекла, войдите снова" -> t("your_session_expired_please_sign_in_again")
    "неверный логин или пароль" -> t("incorrect_username_or_password")
    "нет треков" -> t("no_tracks_found")
    "нет обложки" -> t("cover_not_found")
    "нет медиа" -> t("media_not_found")
    "кадр выходит за картинку" -> t("the_crop_extends_outside_the_image")
    "на странице не нашлось подходящих картинок/видео" -> t("no_suitable_images_or_videos_found_on_the_page")
    "такой версии списка уже нет" -> t("this_version_of_the_library_list_is_no_longer_av")
    "в альбоме нет треков" -> t("the_album_has_no_tracks")
    "уже удалено совсем" -> t("already_permanently_deleted")
    "Скачивание по ссылкам не настроено на сервере" -> t("link_downloads_are_not_configured_on_the_server")
    "неверный токен задания" -> t("invalid_job_token")
    "подписка не найдена" -> t("subscription_not_found")
    "загрузка не найдена" -> t("upload_not_found")
    "передача оборвалась" -> t("transfer_interrupted")
    "это не картинка" -> t("this_is_not_an_image")
    "не удалось прочитать картинку" -> t("could_not_read_the_image")
    "нужна ссылка http(s)://…" -> t("an_http_or_https_link_is_required")
    "нужна ссылка https://music.apple.com/…" -> t("an_apple_music_link_is_required")
    "сайт не найден" -> t("website_not_found")
    "ссылки на домашнюю сеть и сам сервер не принимаются" -> t("links_to_the_local_network_or_this_server_are_no")
    "картинка больше 25 МБ" -> t("the_image_exceeds_25_mb")
    "слишком много перенаправлений" -> t("too_many_redirects")
    "по ссылке страница без картинки — нужна ссылка на саму картинку" -> t("this_page_has_no_image_provide_a_direct_image_li")
    "не удалось скачать картинку" -> t("could_not_download_the_image")
    "картинка должна быть JPEG, PNG или WebP" -> t("the_image_must_be_jpeg_png_or_webp")
    "неподдерживаемый формат картинки" -> t("unsupported_image_format")
    "пустое имя" -> t("name_cannot_be_empty")
    "исполнитель не найден" -> t("artist_not_found")
    "Не найдены треки с этим исполнителем в тегах" -> t("no_tracks_have_this_artist_in_their_tags")
    "файлы этой загрузки уже приняты" -> t("files_for_this_upload_have_already_been_received")
    "пустое имя файла" -> t("file_name_cannot_be_empty")
    "загрузка не готова" -> t("the_upload_is_not_ready")
    "сейчас загрузку нельзя отменить" -> t("the_upload_cannot_be_canceled_right_now")
    else -> {
        val prefixes = listOf(
            "Navidrome недоступен: " to "navidrome_unavailable_prefix",
            "Apple недоступен: " to "apple_unavailable_prefix",
            "не удалось разобрать звук: " to "could_not_analyze_audio_prefix",
            "нет обложки: " to "cover_not_found_prefix",
            "файл трека не найден: " to "track_file_not_found_prefix",
            "не аудиофайл: " to "not_an_audio_file_prefix",
            "сайт ответил ошибкой " to "website_returned_error_prefix",
        )
        val prefix = prefixes.firstOrNull { message.startsWith(it.first) }
        if (prefix == null) message else t(prefix.second) + message.removePrefix(prefix.first)
    }
}

val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

/** Сохранённый вход: адрес сервера + токен libra-core + учётка Subsonic (без пароля). */
data class Session(val server: String, val token: String, val username: String, val subsonic: SubsonicCreds) {
    companion object {
        fun load(): Session? {
            val raw = Prefs.get("session") ?: return null
            return runCatching {
                val o = json.decodeFromString(JsonObject.serializer(), raw)
                Session(
                    o["server"].str(), o["token"].str(), o["username"].str(),
                    json.decodeFromJsonElement(SubsonicCreds.serializer(), o["subsonic"]!!),
                )
            }.getOrNull()
        }

        private fun JsonElement?.str() = this?.toString()?.trim('"') ?: ""
    }

    fun save() {
        Prefs.set("session", buildJsonObject {
            put("server", server); put("token", token); put("username", username)
            put("subsonic", json.encodeToJsonElement(SubsonicCreds.serializer(), subsonic))
        }.toString())
    }
}

/** Растёт после смены обложки — ссылки меняются, и картинки не берутся из старого кэша (только старые id). */
var coverVersion = 1

/** Ступени размеров обложек на сервере: просим ровно их, чтобы одна картинка не качалась под разными адресами. */
private val ART_SIZES = intArrayOf(96, 192, 320, 512, 768, 1024, 1536, 2048)

fun artStep(size: Int): Int = ART_SIZES.firstOrNull { it >= size } ?: ART_SIZES.last()

/** Отпечаток картинки (32 шестнадцатеричных знака) — новый вид id обложки. */
fun isArtId(id: String): Boolean = id.length == 32 && id.all { it in '0'..'9' || it in 'a'..'f' }

/** Старые id Navidrome (mf-…, al-…) → отпечаток из списка библиотеки на устройстве. null — не знаем. */
var coverAlias: (String) -> String? = { null }

class Api(val session: Session) {
    val http: HttpClient = Platform.httpClient().config {
        install(ContentNegotiation) { json(json) }
        expectSuccess = false
    }
    private val base = session.server.trimEnd('/')

    suspend fun ping(): Boolean = runCatching { http.get("$base/api/health").status.isSuccess() }.getOrDefault(false)

    // ------------------------------------------------------------ Subsonic

    private fun HttpRequestBuilder.sub() {
        parameter("u", session.subsonic.u); parameter("s", session.subsonic.s); parameter("t", session.subsonic.t)
        parameter("v", "1.16.1"); parameter("c", "libra-${Platform.name}"); parameter("f", "json")
    }

    private fun subQuery(): String = with(session.subsonic) {
        "u=${u.encodeURLParameter()}&s=$s&t=$t&v=1.16.1&c=libra-${Platform.name}"
    }

    suspend fun subsonic(method: String, vararg params: Pair<String, Any?>): SubsonicBody {
        val r = http.get("$base/rest/$method") {
            sub()
            params.forEach { (k, v) ->
                when (v) {
                    null -> {}
                    is List<*> -> v.forEach { parameter(k, it) }
                    else -> parameter(k, v)
                }
            }
        }
        if (!r.status.isSuccess()) throw ApiException("Navidrome: HTTP ${r.status.value}")
        val body = json.decodeFromString(SubsonicEnvelope.serializer(), r.bodyAsText()).response
        if (body.status != "ok") throw ApiException(body.error?.message ?: t("navidrome_error"))
        return body.withRegistryCovers()
    }

    fun streamUrl(id: String, maxBitRate: Int = 0, format: String = "raw"): String =
        "$base/rest/stream?id=$id&${subQuery()}" + if (maxBitRate > 0) "&maxBitRate=$maxBitRate&format=$format" else ""

    /**
     * Обложка по отпечатку: адрес без входа и без версии, содержимое по нему не меняется —
     * устройство хранит картинку бессрочно. Старые id Navidrome — через список библиотеки, иначе по-старому.
     */
    fun coverUrl(id: String, size: Int = 600): String {
        if (id.isEmpty()) return ""
        val art = if (isArtId(id)) id else coverAlias(id)
        if (art != null) return "$base/api/art/$art/${artStep(size)}"
        return "$base/api/covers/$id?size=$size&token=${session.token}&v=$coverVersion"
    }

    suspend fun albums(type: String = "alphabeticalByName", size: Int = 500, offset: Int = 0) =
        subsonic("getAlbumList2", "type" to type, "size" to size, "offset" to offset).albumList2?.album.orEmpty()

    suspend fun album(id: String) = subsonic("getAlbum", "id" to id).album!!
    suspend fun artists() = subsonic("getArtists").artists?.index.orEmpty().flatMap { it.artist }
    suspend fun artist(id: String) = subsonic("getArtist", "id" to id).artist!!
    suspend fun song(id: String) = subsonic("getSong", "id" to id).song!!
    suspend fun starred() = subsonic("getStarred2").starred2 ?: Starred()
    suspend fun playlists() = subsonic("getPlaylists").playlists?.playlist.orEmpty()
    suspend fun playlist(id: String) = subsonic("getPlaylist", "id" to id).playlist!!

    /** Новый плейлист из треков (сохранить очередь). */
    suspend fun createPlaylist(name: String, songIds: List<String>) = subsonic("createPlaylist", "name" to name, "songId" to songIds).playlist
        ?: throw ApiException(t("server_did_not_return_new_playlist"))

    suspend fun addToPlaylist(playlistId: String, songIds: List<String>) {
        subsonic("updatePlaylist", "playlistId" to playlistId, "songIdToAdd" to songIds)
    }
    suspend fun renamePlaylist(playlistId: String, name: String) { subsonic("updatePlaylist", "playlistId" to playlistId, "name" to name) }
    suspend fun deletePlaylist(playlistId: String) { subsonic("deletePlaylist", "id" to playlistId) }
    /** Убрать трек по его месту в плейлисте: один трек может стоять дважды. */
    suspend fun removeFromPlaylist(playlistId: String, index: Int) {
        subsonic("updatePlaylist", "playlistId" to playlistId, "songIndexToRemove" to index)
    }

    /** Полностью перезаписать порядок и состав треков плейлиста (спецификация Subsonic createPlaylist с playlistId). */
    suspend fun replacePlaylistSongs(playlistId: String, name: String, songIds: List<String>) {
        subsonic("createPlaylist", "playlistId" to playlistId, "name" to name, "songId" to songIds)
    }

    suspend fun search(q: String, songs: Int = 50) =
        subsonic("search3", "query" to q, "songCount" to songs, "albumCount" to 500, "artistCount" to 200).searchResult3
            ?: SearchResult()

    suspend fun star(ids: List<String>) { subsonic("star", "id" to ids) }
    suspend fun unstar(ids: List<String>) { subsonic("unstar", "id" to ids) }

    /** Треки, где артист указан исполнителем самого трека: из его альбомов и найденные поиском (фиты). */
    suspend fun artistSongs(a: Artist): List<Song> {
        val fromAlbums = a.album.flatMap { album(it.id).song }
        val found = search(a.name, 500).song
        return (fromAlbums + found).filter { s -> s.artistList.any { it.id == a.id } }.distinctBy { it.id }
    }

    // ------------------------------------------------------------ libra-core

    private fun HttpRequestBuilder.core() {
        bearerAuth(session.token)
        ServerConnectionConfig.extraHeaders().forEach { (k, v) -> header(k, v) }
    }

    private suspend inline fun <reified T> ok(r: io.ktor.client.statement.HttpResponse): T {
        if (!r.status.isSuccess()) {
            val detail = runCatching { json.parseToJsonElement(r.bodyAsText()).let { (it as JsonObject)["detail"].toString().trim('"') } }
                .getOrNull()
            throw ApiException(detail?.let(::translatedServerError) ?: t("error_x", r.status.value))
        }
        return r.body()
    }

    suspend fun sendEvents(events: List<PlayEvent>): Int {
        val r = http.post("$base/api/events") { core(); contentType(ContentType.Application.Json); setBody(events) }
        return ok<JsonObject>(r)["added"].toString().toIntOrNull() ?: 0
    }

    suspend fun stats(period: String): Stats = ok(http.get("$base/api/stats") { core(); parameter("period", period) })
    suspend fun widgetStats(): Map<String, WidgetPeriod> = ok(http.get("$base/api/stats/widget") { core() })
    suspend fun history(limit: Int = 200): List<HistoryItem> =
        ok(http.get("$base/api/history") { core(); parameter("limit", limit) })

    suspend fun trackTags(id: String): TrackTagsResponse = ok(http.get("$base/api/tracks/$id/tags") { core() })

    suspend fun editTrack(id: String, body: JsonObject): TrackTagsResponse =
        ok(http.patch("$base/api/tracks/$id/tags") { core(); contentType(ContentType.Application.Json); setBody(body) })

    suspend fun editAlbum(id: String, body: JsonObject) {
        ok<JsonObject>(http.patch("$base/api/albums/$id/tags") { core(); contentType(ContentType.Application.Json); setBody(body) })
    }

    suspend fun renameArtist(id: String, name: String) {
        ok<JsonObject>(http.patch("$base/api/artists/$id") {
            core(); contentType(ContentType.Application.Json); setBody(buildJsonObject { put("name", name) })
        })
    }

    suspend fun appleAlbums(q: String): List<AppleAlbum> =
        ok(http.get("$base/api/apple/search/albums") { core(); parameter("q", q) })

    suspend fun appleArtists(q: String): List<AppleArtist> =
        ok(http.get("$base/api/apple/search/artists") { core(); parameter("q", q) })

    /** Что есть на странице Apple Music: картинка и анимированные видео. */
    suspend fun applePage(url: String): ApplePage =
        ok(http.post("$base/api/apple/page") { core(); contentType(ContentType.Application.Json); setBody(buildJsonObject { put("url", url) }) })

    /** Загрузить файл медиа (логотип/фото исполнителя, анимированную обложку). */
    suspend fun uploadMedia(ownerType: String, kind: String, key: String, bytes: ByteArray, mime: String) {
        val r = http.submitFormWithBinaryData("$base/api/media/$ownerType/$kind?key=${key.encodeURLParameter()}", formData {
            append("file", bytes, Headers.build {
                append(HttpHeaders.ContentType, mime)
                append(HttpHeaders.ContentDisposition, "filename=\"$kind\"")
            })
        }) { method = HttpMethod.Put; core() }
        ok<JsonObject>(r)
    }

    /** Фото или логотип исполнителя по ссылке: картинку скачивает сервер. */
    suspend fun setMediaUrl(ownerType: String, kind: String, key: String, url: String) {
        ok<JsonObject>(http.put("$base/api/media/$ownerType/$kind/url?key=${key.encodeURLParameter()}") {
            core(); contentType(ContentType.Application.Json); setBody(buildJsonObject { put("url", url) })
        })
    }

    suspend fun setMediaCrop(ownerType: String, kind: String, key: String, crop: MediaCrop) {
        ok<JsonObject>(http.put("$base/api/media/$ownerType/$kind/crop?key=${key.encodeURLParameter()}") {
            core(); contentType(ContentType.Application.Json); setBody(crop)
        })
    }

    suspend fun deleteMedia(ownerType: String, kind: String, key: String) {
        http.delete("$base/api/media/$ownerType/$kind?key=${key.encodeURLParameter()}") { core() }
    }

    suspend fun setAlbumCoverUrl(albumId: String, url: String, albumOnly: Boolean = false) {
        ok<JsonObject>(http.put("$base/api/albums/$albumId/cover/url") {
            core(); contentType(ContentType.Application.Json); setBody(buildJsonObject {
                put("url", url)
                if (albumOnly) put("album_only", true)
            })
        })
    }

    suspend fun setTrackCoverUrl(songId: String, url: String) {
        ok<JsonObject>(http.put("$base/api/tracks/$songId/cover/url") {
            core(); contentType(ContentType.Application.Json); setBody(buildJsonObject { put("url", url) })
        })
    }

    /** Загрузить обложку файлом: альбом — во все его треки (или только для альбома при albumOnly=true), иначе — в один трек. */
    suspend fun uploadCover(bytes: ByteArray, mime: String, albumId: String? = null, songId: String? = null, albumOnly: Boolean = false) {
        val url = when {
            albumId != null && albumOnly -> "$base/api/albums/$albumId/cover?album_only=true"
            albumId != null -> "$base/api/albums/$albumId/cover"
            else -> "$base/api/tracks/$songId/cover"
        }
        val r = http.submitFormWithBinaryData(url, formData {
            append("file", bytes, Headers.build {
                append(HttpHeaders.ContentType, mime)
                append(HttpHeaders.ContentDisposition, "filename=\"cover.${if (mime == "image/png") "png" else "jpg"}\"")
            })
        }) { method = HttpMethod.Put; core() }
        ok<JsonObject>(r)
    }

    suspend fun appleImport(ownerType: String, url: String, albumArtist: String = "", album: String = "",
                            artist: String = "", kinds: List<String> = emptyList(), ownerKey: String? = null) {
        ok<JsonObject>(http.post("$base/api/apple/import") {
            core(); contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("owner_type", ownerType); put("url", url); put("album_artist", albumArtist); put("album", album)
                put("artist", artist)
                if (!ownerKey.isNullOrEmpty()) put("key", ownerKey)
                put("kinds", json.parseToJsonElement(kinds.joinToString(",", "[", "]") { "\"$it\"" }))
            })
        })
    }

    suspend fun albumMedia(albumArtist: String, album: String): MediaInfo =
        ok(http.get("$base/api/media/album") { core(); parameter("album_artist", albumArtist); parameter("album", album) })

    suspend fun artistMedia(name: String): MediaInfo =
        ok(http.get("$base/api/media/artist") { core(); parameter("artist", name) })

    suspend fun animatedAlbumKeys(): Set<String> =
        ok<List<String>>(http.get("$base/api/media/album/keys") { core(); parameter("kind", "animated") }).toSet()

    suspend fun animatedTrackKeys(): Set<String> =
        ok<List<String>>(http.get("$base/api/media/track/keys") { core(); parameter("kind", "animated") }).toSet()

    suspend fun libraryVersion(): LibraryMeta = ok(http.get("$base/api/library/version") { core() })

    /** Часть готового списка с сервера: текст сразу идёт в кэш устройства. */
    private suspend fun libraryPart(version: String, name: String): String {
        val r = http.get("$base/api/library/snapshot/$version/$name") { core() }
        if (!r.status.isSuccess()) throw ApiException(t("library_list_error_x", r.status.value))
        return r.bodyAsText()
    }

    suspend fun librarySongs(version: String, chunk: Int): List<Song> =
        json.decodeFromString(ListSerializer(Song.serializer()), libraryPart(version, "songs-$chunk.json.gz"))

    suspend fun libraryAlbums(version: String): List<Album> =
        json.decodeFromString(ListSerializer(Album.serializer()), libraryPart(version, "albums.json.gz"))

    suspend fun disk(): DiskInfo = ok(http.get("$base/api/library/disk") { core() })

    suspend fun frequentAlbums(limit: Int = 24): List<FrequentAlbum> =
        ok(http.get("$base/api/stats/frequent") { core(); parameter("limit", limit) })

    suspend fun deleteTrack(id: String) = ok<JsonObject>(http.delete("$base/api/tracks/$id") { core() }).getValue("id").jsonPrimitive.content
    suspend fun deleteAlbum(id: String) = ok<JsonObject>(http.delete("$base/api/albums/$id") { core() }).getValue("id").jsonPrimitive.content
    suspend fun trash(): List<TrashGroup> = ok(http.get("$base/api/trash") { core() })
    suspend fun restoreTrash(id: String) { ok<JsonObject>(http.post("$base/api/trash/$id/restore") { core() }) }
    suspend fun eraseTrash(id: String?) {
        ok<JsonObject>(http.delete(if (id == null) "$base/api/trash" else "$base/api/trash/$id") { core() })
    }

    /** С [since] запрос ждёт изменений на сервере: экрану не нужно опрашивать его по таймеру. */
    suspend fun downloads(since: Int? = null): DownloadsState =
        ok(http.get("$base/api/downloads") { core(); if (since != null) parameter("since", since) })

    suspend fun addDownload(url: String) {
        ok<JsonObject>(http.post("$base/api/downloads") { core(); contentType(ContentType.Application.Json); setBody(buildJsonObject { put("url", url) }) })
    }
    suspend fun clearDownloads() { ok<JsonObject>(http.delete("$base/api/downloads/finished") { core() }) }
    suspend fun createUpload(): LocalUploadInfo = ok(http.post("$base/api/uploads") { core() })
    fun uploadFileUrl(id: String, name: String) = "$base/api/uploads/$id/files?name=${name.encodeURLParameter()}"
    val uploadToken: String get() = session.token
    suspend fun scanUpload(id: String) { ok<JsonObject>(http.post("$base/api/uploads/$id/scan") { core() }) }
    suspend fun uploadDetail(id: String): LocalUploadInfo = ok(http.get("$base/api/uploads/$id") { core() })
    suspend fun commitUpload(id: String, compress: Boolean) {
        ok<JsonObject>(http.post("$base/api/uploads/$id/commit") { core(); contentType(ContentType.Application.Json); setBody(buildJsonObject { put("compress", compress) }) })
    }
    suspend fun cancelUpload(id: String) { ok<JsonObject>(http.delete("$base/api/uploads/$id") { core() }) }
    suspend fun editSubscription(id: String, url: String, backfill: Boolean): Subscription =
        ok(http.patch("$base/api/subscriptions/$id") { core(); contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("url", url); put("backfill", backfill) }) })
    suspend fun addSubscription(url: String, backfill: Boolean = false, artistId: String = "", title: String = ""): Subscription =
        ok(http.post("$base/api/subscriptions") { core(); contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("url", url); put("backfill", backfill); put("artist_id", artistId); put("title", title) }) })
    suspend fun deleteSubscription(id: String) { ok<JsonObject>(http.delete("$base/api/subscriptions/$id") { core() }) }
    suspend fun pollSubscriptions(id: String? = null) {
        ok<JsonObject>(http.post("$base/api/subscriptions/poll") { core(); if (id != null) parameter("sid", id) })
    }

    fun mediaUrl(ownerType: String, kind: String, key: String): String =
        "$base/api/media/$ownerType/$kind?key=${key.encodeURLParameter()}&token=${session.token}"

    /** Первый кадр анимированной обложки альбома нужного размера (маленький и большой). */
    fun animatedPosterUrl(key: String, size: Int = 300): String =
        "$base/api/media/album/animated?key=${key.encodeURLParameter()}&poster=1&size=$size&token=${session.token}&v=$coverVersion"

    /** Первый кадр анимированной обложки отдельного трека. */
    fun animatedTrackPosterUrl(trackId: String, size: Int = 300): String =
        "$base/api/media/track/animated?key=${trackId.encodeURLParameter()}&poster=1&size=$size&token=${session.token}&v=$coverVersion"

    /** Фото исполнителя, а без него — обложка его самого старого альбома (выбирает сервер). */
    fun artistCoverUrl(id: String, size: Int = 300): String =
        "$base/api/artists/$id/cover?size=$size&token=${session.token}&v=$coverVersion"

    fun trackFileUrl(id: String) = "$base/api/tracks/$id/file?token=${session.token}"

    fun zipUrl(ids: List<String> = emptyList(), album: String? = null, playlist: String? = null,
               artist: String? = null, starred: Boolean = false): String {
        val q = buildList {
            if (ids.isNotEmpty()) add("ids=" + ids.joinToString(","))
            album?.let { add("album=$it") }; playlist?.let { add("playlist=$it") }; artist?.let { add("artist=$it") }
            if (starred) add("starred=true")
            add("token=${session.token}")
        }.joinToString("&")
        return "$base/api/download/zip?$q"
    }

    suspend fun settings(): JsonObject = ok(http.get("$base/api/settings") { core() })

    /** Каталог включённых пакетов и вызов метода серверного компонента плагина. */
    suspend fun plugins(): PluginCatalog = ok(http.get("$base/api/plugins") { core() })

    fun pluginIconUrl(id: String): String = "$base/api/plugins/${id.encodeURLParameter()}/icon"

    suspend fun getPluginSettings(id: String): JsonObject {
        val resp: JsonObject = ok(http.get("$base/api/plugins/${id.encodeURLParameter()}/settings") { core() })
        return resp["settings"] as? JsonObject ?: buildJsonObject {}
    }

    suspend fun savePluginSettings(id: String, settings: JsonObject) {
        ok<JsonObject>(http.put("$base/api/plugins/${id.encodeURLParameter()}/settings") {
            core()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("settings", settings) })
        })
    }

    suspend fun installPluginGithub(url: String): JsonObject =
        ok(http.post("$base/api/plugins/install/github") {
            core()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("url", url.trim()) })
        })

    suspend fun installPluginZip(bytes: ByteArray, fileName: String): JsonObject =
        ok(http.post("$base/api/plugins/install/zip") {
            core()
            setBody(
                io.ktor.client.request.forms.MultiPartFormDataContent(
                    io.ktor.client.request.forms.formData {
                        append(
                            "file",
                            bytes,
                            io.ktor.http.Headers.build {
                                append(io.ktor.http.HttpHeaders.ContentType, "application/zip")
                                append(io.ktor.http.HttpHeaders.ContentDisposition, "filename=\"$fileName\"")
                            },
                        )
                    }
                )
            )
        })

    suspend fun uninstallPlugin(id: String) {
        ok<JsonObject>(http.delete("$base/api/plugins/${id.encodeURLParameter()}") { core() })
    }

    suspend fun callPlugin(id: String, method: String, input: JsonElement): JsonElement {
        require(validPluginId(id) && validPluginMethod(method)) { "неверное имя плагина или метода" }
        return ok(http.post("$base/api/plugins/${id.encodeURLParameter()}/${method.encodeURLParameter()}") {
            core(); contentType(ContentType.Application.Json); setBody(input)
        })
    }

    suspend fun putSetting(key: String, value: JsonElement) {
        http.put("$base/api/settings/$key") { core(); contentType(ContentType.Application.Json); setBody(value) }
    }

    /** Данные выравнивания громкости (ReplayGain) с сервера; при отсутствии сервер ставит трек в фоновый расчёт. */
    suspend fun replayGain(ids: List<String>): Map<String, ReplayGainInfo> {
        val clean = ids.filter { it.isNotBlank() }.distinct().take(30)
        if (clean.isEmpty()) return emptyMap()
        val q = clean.joinToString(",") { it.encodeURLParameter() }
        return runCatching { ok<Map<String, ReplayGainInfo>>(http.get("$base/api/replaygain?ids=$q") { core() }) }
            .getOrDefault(emptyMap())
    }

    /** Автопоиск тегов (добавляется плагином «Расширенное оформление»). */
    suspend fun searchTags(kind: String, artist: String, title: String = "", album: String = ""): List<TagSearchCandidate> {
        val r: TagSearchResponse = ok(http.post("$base/api/plugins/apple/tags/search") {
            core(); contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("kind", kind)
                put("artist", artist)
                put("title", title)
                put("album", album)
            })
        })
        return r.results
    }

    suspend fun importAlbumToFavorites(albumId: String): Int {
        val r: JsonObject = ok(http.post("$base/api/favorites/import-album") {
            core(); contentType(ContentType.Application.Json); setBody(buildJsonObject { put("album_id", albumId) })
        })
        return r["starred"].toString().toIntOrNull() ?: 0
    }

    companion object {
        suspend fun login(server: String, username: String, password: String): Session {
            val http = Platform.httpClient().config { install(ContentNegotiation) { json(json) }; expectSuccess = false }
            val base = server.trim().trimEnd('/').let { if (it.startsWith("http")) it else "https://$it" }
            val r = http.post("$base/api/auth/login") {
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("username", username); put("password", password); put("device", Platform.deviceName)
                })
            }
            if (!r.status.isSuccess()) {
                throw ApiException(if (r.status.value == 401) t("incorrect_username_or_password_2") else t("server_returned_x", r.status.value))
            }
            val res = json.decodeFromString(LoginResult.serializer(), r.bodyAsText())
            return Session(base, res.token, res.username, res.subsonic).also {
                it.save()
                Prefs.set("last_server", base)
            }
        }
    }
}

package ru.libra.music.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---------------------------------------------------------------- Subsonic (Navidrome)

@Serializable
data class ArtistRef(val id: String = "", val name: String = "")

/** Поправки громкости ReplayGain (дБ и линейный пик 0..1+). */
@Serializable
data class ReplayGainInfo(
    val trackGain: Double? = null,
    val trackPeak: Double? = null,
    val albumGain: Double? = null,
    val albumPeak: Double? = null,
)

/** Вариант тегов из автопоиска (плагин «Расширенное оформление»). */
@Serializable
data class TagSearchCandidate(
    val title: String = "",
    val artists: List<String> = emptyList(),
    val album: String = "",
    val albumArtist: String = "",
    val year: Int = 0,
    val genre: String = "",
    val track: Int = 0,
    val disc: Int = 0,
    val coverUrl: String = "",
    val coverSmall: String = "",
    val appleUrl: String = "",
    val animatedUrl: String = "",
    val sources: List<String> = emptyList(),
)

@Serializable
data class TagSearchResponse(
    val results: List<TagSearchCandidate> = emptyList(),
)

@Serializable
data class Song(
    val id: String,
    val title: String = "",
    val album: String = "",
    val albumId: String = "",
    val artist: String = "",
    val artistId: String = "",
    val artists: List<ArtistRef> = emptyList(),
    val albumArtists: List<ArtistRef> = emptyList(),
    val displayAlbumArtist: String = "",
    val track: Int = 0,
    val discNumber: Int = 0,
    val year: Int = 0,
    val genre: String = "",
    val duration: Int = 0,          // секунды
    val bitRate: Int = 0,
    val suffix: String = "",
    val contentType: String = "",
    val size: Long = 0,
    val coverArt: String = "",
    val starred: String? = null,
    val path: String = "",
    val created: String = "",  // когда добавлен в библиотеку (ISO 8601: сортируется как строка)
    val fileDate: String = "",  // дата файла ГГГГ-ММ-ДД, по ней считается рост библиотеки
) {
    /** Исполнители по отдельности (мульти-тег ARTISTS) — для карточек и статистики. */
    val artistList: List<ArtistRef>
        get() = artists.ifEmpty { listOf(ArtistRef(artistId, artist)) }
    val artistLine: String get() = artistList.joinToString(", ") { it.name }
    val albumArtistName: String get() = albumArtists.firstOrNull()?.name ?: displayAlbumArtist.ifEmpty { artist }
    val isStarred: Boolean get() = starred != null
}

@Serializable
data class Album(
    val id: String,
    val name: String = "",
    val artist: String = "",
    val artistId: String = "",
    val coverArt: String = "",
    val songCount: Int = 0,
    val duration: Int = 0,
    val year: Int = 0,
    val genre: String = "",
    val starred: String? = null,
    val song: List<Song> = emptyList(),
    val created: String = "",
)

@Serializable
data class Artist(
    val id: String,
    val name: String = "",
    val albumCount: Int = 0,
    val coverArt: String = "",
    val artistImageUrl: String = "",
    val starred: String? = null,
    val album: List<Album> = emptyList(),
)

@Serializable
data class ArtistIndex(val name: String = "", val artist: List<Artist> = emptyList())

@Serializable
data class Playlist(
    val id: String,
    val name: String = "",
    val songCount: Int = 0,
    val duration: Int = 0,
    val coverArt: String = "",
    val owner: String = "",
    val entry: List<Song> = emptyList(),
)

@Serializable
data class SubsonicError(val code: Int = 0, val message: String = "")

@Serializable
data class SubsonicBody(
    val status: String = "",
    val error: SubsonicError? = null,
    val album: Album? = null,
    val artist: Artist? = null,
    val song: Song? = null,
    val playlist: Playlist? = null,
    val albumList2: AlbumList? = null,
    val artists: ArtistsHolder? = null,
    val starred2: Starred? = null,
    val searchResult3: SearchResult? = null,
    val playlists: PlaylistsHolder? = null,
    val randomSongs: SongsHolder? = null,
)

@Serializable
data class SubsonicEnvelope(@SerialName("subsonic-response") val response: SubsonicBody)

@Serializable data class AlbumList(val album: List<Album> = emptyList())
@Serializable data class ArtistsHolder(val index: List<ArtistIndex> = emptyList())
@Serializable data class Starred(val song: List<Song> = emptyList(), val album: List<Album> = emptyList(), val artist: List<Artist> = emptyList())
@Serializable data class SearchResult(val song: List<Song> = emptyList(), val album: List<Album> = emptyList(), val artist: List<Artist> = emptyList())
@Serializable data class PlaylistsHolder(val playlist: List<Playlist> = emptyList())
@Serializable data class SongsHolder(val song: List<Song> = emptyList())

// ---------------------------------------------------------------- Libra core

@Serializable
data class SubsonicCreds(val u: String, val s: String, val t: String)

@Serializable
data class LoginResult(val token: String, val username: String, val subsonic: SubsonicCreds)

@Serializable
data class PlayEvent(
    val id: String,
    @SerialName("track_id") val trackId: String,
    val title: String,
    val album: String,
    @SerialName("album_id") val albumId: String,
    @SerialName("album_artist") val albumArtist: String,
    val artists: List<String>,
    @SerialName("artist_ids") val artistIds: List<String>,
    @SerialName("duration_ms") val durationMs: Long,
    @SerialName("listened_ms") val listenedMs: Long,
    @SerialName("started_at") val startedAt: Long,
    @SerialName("ended_at") val endedAt: Long,
    val device: String,
    val source: String,
)

@Serializable
data class TopItem(
    val id: String = "",
    val title: String = "",
    val name: String = "",
    val album: String = "",
    @SerialName("album_id") val albumId: String = "",
    val artist: String = "",
    val artists: List<String> = emptyList(),
    val plays: Int = 0,
    val minutes: Double = 0.0,
)

@Serializable
data class SessionsStats(val count: Int = 0, @SerialName("avg_minutes") val avgMinutes: Double = 0.0,
                         @SerialName("longest_minutes") val longestMinutes: Double = 0.0)

@Serializable
data class Stats(
    val period: String = "week",
    val minutes: Double = 0.0,
    val plays: Int = 0,
    @SerialName("tracks_started") val tracksStarted: Int = 0,
    @SerialName("unique_tracks") val uniqueTracks: Int = 0,
    @SerialName("unique_artists") val uniqueArtists: Int = 0,
    @SerialName("unique_albums") val uniqueAlbums: Int = 0,
    @SerialName("streak_days") val streakDays: Int = 0,
    @SerialName("best_streak_days") val bestStreakDays: Int = 0,
    @SerialName("top_artist") val topArtist: TopItem? = null,
    @SerialName("top_tracks") val topTracks: List<TopItem> = emptyList(),
    @SerialName("top_albums") val topAlbums: List<TopItem> = emptyList(),
    @SerialName("top_artists") val topArtists: List<TopItem> = emptyList(),
    @SerialName("top_artists_by_time") val topArtistsByTime: List<TopItem> = emptyList(),
    @SerialName("by_hour_minutes") val byHourMinutes: List<Double> = List(24) { 0.0 },
    @SerialName("by_day_minutes") val byDayMinutes: Map<String, Double> = emptyMap(),
    val sessions: SessionsStats = SessionsStats(),
    @SerialName("previous_minutes") val previousMinutes: Double? = null,
    @SerialName("change_percent") val changePercent: Int? = null,
    val heatmap: List<List<Double>> = emptyList(),
    @SerialName("heatmap_slots") val heatmapSlots: List<String> = emptyList(),
)

@Serializable
data class HistoryItem(
    val id: String,
    @SerialName("track_id") val trackId: String,
    val title: String = "",
    val artists: List<String> = emptyList(),
    val album: String = "",
    @SerialName("album_id") val albumId: String = "",
    @SerialName("started_at") val startedAt: Long = 0,
    @SerialName("listened_ms") val listenedMs: Long = 0,
    @SerialName("duration_ms") val durationMs: Long = 0,
    val counted: Boolean = false,
    val device: String = "",
)

@Serializable
data class ShuffleWindow(
    val id: String,
    val scope: String = "",
    val total: Int = 0,
    val position: Int = 0,
    val offset: Int = 0,
    @SerialName("track_ids") val trackIds: List<String> = emptyList(),
)

@Serializable
data class TrackTags(
    val title: String = "",
    val artists: List<String> = emptyList(),
    val album: String = "",
    @SerialName("album_artist") val albumArtist: String = "",
    val track: Int = 0,
    val disc: Int = 0,
    val year: Int = 0,
    val genre: String = "",
    @SerialName("has_cover") val hasCover: Boolean = false,
    @SerialName("duration_ms") val durationMs: Long = 0,
)

@Serializable
data class TrackTagsResponse(val path: String = "", val tags: TrackTags = TrackTags())

@Serializable
data class AppleAlbum(
    val artist: String = "",
    val album: String = "",
    val year: String = "",
    val tracks: Int = 0,
    @SerialName("artwork_small") val artworkSmall: String = "",
    val artwork: String = "",
    val url: String = "",
)

@Serializable
data class MediaKind(val mime: String = "", val source: String = "", @SerialName("updated_at") val updatedAt: Long = 0,
                     val crop: MediaCrop? = null)

/** Кадр для шапки в долях картинки; сам файл не обрезается. */
@Serializable
data class MediaCrop(val x: Float, val y: Float, val w: Float, val h: Float)

@Serializable
data class MediaInfo(val key: String = "", val media: Map<String, MediaKind> = emptyMap())

@Serializable
data class WidgetPeriod(
    val minutes: Double = 0.0,
    @SerialName("streak_days") val streakDays: Int = 0,
    @SerialName("top_artist") val topArtist: String? = null,
)

@Serializable
data class AppleArtist(val artist: String = "", val url: String = "")

@Serializable
data class ApplePage(val image: String = "", val photo: String = "", val logo: String = "", val videos: Map<String, String> = emptyMap())

/** Версия списка библиотеки на сервере: хэш содержимого, поэтому пересканирование без изменений её не меняет. */
@Serializable
data class LibraryMeta(val version: String = "", val chunks: Int = 0, val songs: Int = 0, val albums: Int = 0, val building: Boolean = false)

@Serializable
data class FrequentAlbum(@SerialName("album_id") val albumId: String = "", val plays: Int = 0)

@Serializable
data class DiskInfo(val total: Long = 0, val free: Long = 0)

/** Удалённый трек или альбом: можно вернуть, пока не наступил expiresAt. */
@Serializable
data class TrashGroup(
    val id: String,
    val kind: String = "track",
    val title: String = "",
    val artist: String = "",
    val cover: String = "",
    val tracks: Int = 0,
    val size: Long = 0,
    @SerialName("deleted_at") val deletedAt: Long = 0,
    @SerialName("expires_at") val expiresAt: Long = 0,
)

@Serializable
data class DownloadJob(
    val id: String,
    val url: String = "",
    val status: String = "",
    val title: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val skipped: Int = 0,
    val error: String = "",
)

@Serializable
data class Subscription(
    val id: String,
    val url: String = "",
    val title: String = "",
    @SerialName("last_checked") val lastChecked: Long = 0,
    val known: Int = 0,
    @SerialName("new_total") val newTotal: Int = 0,
    val ready: Boolean = false,
    val backfill: Boolean = false,
    @SerialName("artist_id") val artistId: String = "",
    val error: String = "",
)

@Serializable
data class UploadItem(
    val file: String = "",
    val artist: String = "",
    val album: String = "",
    val title: String = "",
    val track: Int = 0,
    val disc: Int = 0,
    val duplicate: Boolean = false,
    val error: String = "",
)

/** Загрузка своих файлов на сервере. status: receiving | scanning | ready | importing | done | failed */
@Serializable
data class LocalUploadInfo(
    val id: String,
    val status: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val failed: Int = 0,
    val other: Int = 0,
    val duplicates: Int = 0,
    val current: String = "",
    val error: String = "",
    val items: List<UploadItem> = emptyList(),
)

@Serializable
data class DownloadsState(
    val version: Int = 0,
    @SerialName("link_downloads") val linkDownloads: Boolean = true,
    val jobs: List<DownloadJob> = emptyList(),
    @SerialName("job_counts") val jobCounts: Map<String, Int> = emptyMap(),  // все задания по состояниям, jobs — только первые 100
    val subscriptions: List<Subscription> = emptyList(),
    val uploads: List<LocalUploadInfo> = emptyList(),
)

// ---------------------------------------------------------------- обложки из ответов Navidrome

/*
 * Обложки лежат в реестре libra-core, из файлов они вырезаны. Navidrome 0.64 тогда не даёт coverArt
 * совсем (или даёт картинку из папки `dc-…`, мимо реестра). Поэтому id обложки в его ответах всегда
 * mf-<трек> / al-<альбом>: их переводит в отпечаток список библиотеки на устройстве (coverAlias),
 * а если там нет — сервер через реестр (/api/covers/…).
 */
private fun Song.registryCover(): Song = copy(coverArt = "mf-$id")

private fun Album.registryCover(): Album = copy(coverArt = "al-$id", song = song.map { it.registryCover() })

private fun List<Song>.registryCovers(): List<Song> = map { it.registryCover() }

private fun List<Album>.registryCoversOfAlbums(): List<Album> = map { it.registryCover() }

fun SubsonicBody.withRegistryCovers(): SubsonicBody = copy(
    album = album?.registryCover(),
    artist = artist?.let { it.copy(album = it.album.registryCoversOfAlbums()) },
    song = song?.registryCover(),
    playlist = playlist?.let { it.copy(entry = it.entry.registryCovers()) },
    albumList2 = albumList2?.let { it.copy(album = it.album.registryCoversOfAlbums()) },
    starred2 = starred2?.let { it.copy(song = it.song.registryCovers(), album = it.album.registryCoversOfAlbums()) },
    searchResult3 = searchResult3?.let { it.copy(song = it.song.registryCovers(), album = it.album.registryCoversOfAlbums()) },
    randomSongs = randomSongs?.let { it.copy(song = it.song.registryCovers()) },
)

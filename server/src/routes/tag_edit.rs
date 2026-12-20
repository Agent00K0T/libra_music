//! Правка тегов трека/альбома, переименование исполнителя и удаление треков/альбомов в корзину.
//! Порт `Library.edit_track/edit_album/rename_artist` и маршрутов удаления из `app.py` (MIT).
//! Файл после правки переезжает по новым тегам (`organize`), если у него нет своей группы обложки.

use std::path::{Path, PathBuf};

use axum::{
    extract::{Path as AxumPath, State},
    routing::{delete, patch},
    Json, Router,
};
use rusqlite::{Connection, OptionalExtension as _};
use serde_json::{json, Map, Value};

use crate::{
    art_registry::Registry,
    artists::{all_artists, norm_key, Splitter},
    error::{ApiError, ApiJson, ApiResult},
    library,
    nd::Credentials,
    organize,
    proxy,
    state::AppState,
    tags::{self, Tags},
    trash::{self, TrashFile},
};

pub fn router() -> Router<AppState> {
    // PATCH /api/tracks/{song_id}/tags зарегистрирован в tracks.rs рядом с GET:
    // у одного пути может быть только один fallback на Python.
    Router::new()
        .route("/api/albums/{album_id}/tags", patch(edit_album_route).fallback(proxy::proxy))
        .route("/api/artists/{artist_id}", patch(rename_artist_route).fallback(proxy::proxy))
        .route("/api/tracks/{song_id}", delete(delete_track_route).fallback(proxy::proxy))
        .route("/api/albums/{album_id}", delete(delete_album_route).fallback(proxy::proxy))
}

pub(crate) async fn rescan(state: &AppState, creds: &Credentials) {
    if let Err(e) = state.nd.call(creds, "startScan", &[]).await {
        tracing::warn!("startScan: {e}");
        return;
    }
    // Ждём завершения сканирования (не дольше 25 с), чтобы новые треки сразу появлялись в библиотеке.
    for _ in 0..25 {
        tokio::time::sleep(std::time::Duration::from_secs(1)).await;
        match state.nd.call(creds, "getScanStatus", &[]).await {
            Ok(body) => {
                let scanning = body
                    .get("scanStatus")
                    .and_then(|v| v.get("scanning"))
                    .and_then(serde_json::Value::as_bool)
                    .unwrap_or(false);
                if !scanning {
                    break;
                }
            }
            Err(_) => break,
        }
    }
}

/// Фоновая запись правки в сам файл: метаданные уже в хранилище, файл догоняет позже.
pub struct SyncJob {
    pub path: PathBuf,
    pub rel: String,
    pub changes: Map<String, Value>,
}

/// Поставить фоновую запись правок в файлы (ответ пользователю уже уходит из хранилища).
/// Сама запись — `exttags::sync_to_file`: полные действующие метаданные + обложка.
pub fn spawn_sync(state: &AppState, jobs: Vec<SyncJob>) {
    for job in jobs {
        let db = state.db.clone();
        let artwork_dir = state.cfg.artwork_dir.clone();
        let root = state.cfg.library_dir.clone();
        let rel = job.rel.clone();
        tokio::spawn(async move {
            let name = rel.clone();
            if let Err(e) =
                tokio::task::spawn_blocking(move || crate::exttags::sync_to_file(&db, &artwork_dir, &root, &rel)).await
            {
                tracing::warn!("фоновая запись {name}: {e}");
            }
        });
    }
}

fn object_body(body: Value) -> ApiResult<Map<String, Value>> {
    match body {
        Value::Object(map) => Ok(map),
        _ => Err(ApiError::Unprocessable("ожидался объект с изменениями".into())),
    }
}

/// Файл трека с показанным путём относительно библиотеки.
struct Entry {
    path: PathBuf,
    rel: String,
}

fn entries(root: &Path, music_root: &str, songs: &[Value]) -> ApiResult<Vec<Entry>> {
    let mut out = Vec::new();
    for song in songs {
        let raw = library::raw_path(song);
        let rel = library::relative_path(music_root, &raw)?;
        let (path, shown) = library::file_of(root, &rel, &raw)?;
        out.push(Entry { path, rel: shown });
    }
    Ok(out)
}

fn rel_of(root: &Path, path: &Path) -> String {
    path.strip_prefix(root)
        .unwrap_or(path)
        .to_string_lossy()
        .replace('\\', "/")
}

/// `album_key` из `album_index.py`: исполнитель\x1fальбом в нормализованном виде.
fn album_key(tags: &Tags) -> String {
    let artist = if !tags.album_artist.is_empty() {
        tags.album_artist.clone()
    } else {
        tags.artists.first().cloned().unwrap_or_default()
    };
    format!("{}\u{1f}{}", norm_key(&artist), norm_key(&tags.album))
}

/// Главная правка одного файла (порт `Library._apply`): запись тегов, возможный переезд,
/// запоминание прежней даты файла и перенос связи обложки.
fn apply_one(
    conn: &Connection,
    root_canon: &Path,
    storage_layout: &str,
    entry: &Entry,
    changes: &Map<String, Value>,
) -> ApiResult<(Value, SyncJob)> {
    let first_time = file_time(conn, &entry.rel).or_else(|| {
        std::fs::metadata(&entry.path)
            .ok()
            .and_then(|m| m.modified().ok())
            .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
            .map(|d| d.as_secs_f64())
    });

    // метаданные меняются во внешнем хранилище, сам файл не переписывается
    let written = if changes.is_empty() {
        crate::exttags::read_effective(conn, &entry.path, &entry.rel)?
    } else {
        let mut current = crate::exttags::read_effective(conn, &entry.path, &entry.rel)?;
        tags::apply_changes(&mut current, changes)?;
        crate::exttags::put(conn, &entry.rel, &current)?;
        current
    };

    let reg = Registry::new(conn);
    let managed = reg.has_group(&entry.rel)?;
    if managed && storage_layout == "id" {
        conn.execute_batch(
            "CREATE TABLE IF NOT EXISTS storage_album_aliases \
             (alias TEXT NOT NULL, album_group TEXT NOT NULL, PRIMARY KEY (alias, album_group));",
        )?;
        let group = reg.group(&entry.rel)?;
        if !group.is_empty() {
            conn.execute(
                "INSERT OR IGNORE INTO storage_album_aliases VALUES (?1,?2)",
                rusqlite::params![album_key(&written), group],
            )?;
        }
    }

    let new_path = if managed {
        entry.path.clone()
    } else {
        organize::move_into_library(&entry.path, root_canon, &written)?
    };
    let new_rel = rel_of(root_canon, &new_path);

    if let Some(first) = first_time {
        crate::exttags::clear_file_time(conn, &entry.rel)?;
        crate::exttags::set_file_time(conn, &new_rel, first)?;
    }
    // единая запись трека переезжает целиком внутри reg.moved
    reg.moved(&entry.rel, &new_rel)?;

    let job = SyncJob { path: new_path, rel: new_rel.clone(), changes: changes.clone() };
    Ok((json!({ "path": new_rel, "tags": written.to_dict() }), job))
}

fn file_time(conn: &Connection, rel: &str) -> Option<f64> {
    crate::exttags::file_time(conn, rel)
}

fn string_list(value: Option<&Value>) -> Vec<String> {
    match value {
        Some(Value::Array(items)) => items.iter().filter_map(Value::as_str).map(str::to_owned).collect(),
        _ => Vec::new(),
    }
}

fn is_blank(value: Option<&Value>) -> bool {
    match value {
        Some(v) => tags::scalar_string(v).trim().is_empty(),
        None => false,
    }
}

pub async fn edit_track_route(
    State(state): State<AppState>,
    creds: Credentials,
    AxumPath(song_id): AxumPath<String>,
    ApiJson(body): ApiJson<Value>,
) -> ApiResult<Json<Value>> {
    let mut changes = object_body(body)?;
    changes.retain(|k, _| tags::EDITABLE.contains(&k.as_str()));

    let song = library::song(&state, &creds, &song_id).await?;
    let context_songs: Vec<Value> = if changes.contains_key("album_artist") && is_blank(changes.get("album_artist")) {
        match song.get("albumId").and_then(Value::as_str).filter(|s| !s.is_empty()) {
            Some(album_id) => {
                let album = library::album(&state, &creds, album_id).await?;
                album.get("song").and_then(Value::as_array).cloned().unwrap_or_default()
            }
            None => vec![song.clone()],
        }
    } else {
        vec![song.clone()]
    };

    let root = state.cfg.library_dir.clone();
    let layout = state.cfg.storage_layout.clone();
    let music_root = state.nd.music_root().to_owned();
    let db = state.db.clone();
    let splitter = Splitter::load(&state.cfg.artist_exceptions, &state.cfg.artist_splits);
    let target_id = song_id.clone();
    let result = tokio::task::spawn_blocking(move || -> ApiResult<(Value, Vec<SyncJob>)> {
        let root_canon = root.canonicalize().map_err(|e| ApiError::Internal(e.to_string()))?;
        let conn = db.connect()?;
        let all = entries(&root_canon, &music_root, &context_songs)?;
        let target_idx = context_songs
            .iter()
            .position(|s| s.get("id").and_then(Value::as_str) == Some(target_id.as_str()))
            .unwrap_or(0);
        let mut jobs: Vec<SyncJob> = Vec::new();

        if changes.contains_key("album_artist") {
            if is_blank(changes.get("album_artist")) {
                let per_track: Vec<Vec<String>> = all
                    .iter()
                    .enumerate()
                    .map(|(i, entry)| {
                        if i == target_idx && changes.contains_key("artists") {
                            string_list(changes.get("artists"))
                        } else {
                            crate::exttags::read_effective(&conn, &entry.path, &entry.rel)
                                .map(|t| t.artists)
                                .unwrap_or_default()
                        }
                    })
                    .collect();
                let artists = all_artists(&splitter, &per_track);
                let joined = artists.join(", ");
                let artist_values: Vec<Value> = artists.iter().map(|a| json!(a)).collect();
                changes.insert("album_artist".into(), json!(joined));
                changes.insert("album_artists".into(), Value::Array(artist_values.clone()));
                for (i, entry) in all.iter().enumerate() {
                    if i != target_idx {
                        let mut other = Map::new();
                        other.insert("album_artist".into(), json!(joined));
                        other.insert("album_artists".into(), Value::Array(artist_values.clone()));
                        let (_, job) = apply_one(&conn, &root_canon, &layout, entry, &other)?;
                        jobs.push(job);
                    }
                }
            } else {
                let album_artist = tags::scalar_string(changes.get("album_artist").unwrap());
                let parts: Vec<Value> = splitter.split(&album_artist, false).iter().map(|a| json!(a)).collect();
                changes.insert("album_artists".into(), Value::Array(parts));
            }
        }
        let (result, job) = apply_one(&conn, &root_canon, &layout, &all[target_idx], &changes)?;
        jobs.push(job);
        Ok((result, jobs))
    })
    .await??;
    let (result, jobs) = result;
    spawn_sync(&state, jobs);

    rescan(&state, &creds).await;
    Ok(Json(result))
}

async fn edit_album_route(
    State(state): State<AppState>,
    creds: Credentials,
    AxumPath(album_id): AxumPath<String>,
    ApiJson(body): ApiJson<Value>,
) -> ApiResult<Json<Value>> {
    let mut allowed = object_body(body)?;
    allowed.retain(|k, _| ["album", "album_artist", "year", "genre"].contains(&k.as_str()));

    let album = library::album(&state, &creds, &album_id).await?;
    let songs: Vec<Value> = album.get("song").and_then(Value::as_array).cloned().unwrap_or_default();

    let root = state.cfg.library_dir.clone();
    let layout = state.cfg.storage_layout.clone();
    let music_root = state.nd.music_root().to_owned();
    let db = state.db.clone();
    let splitter = Splitter::load(&state.cfg.artist_exceptions, &state.cfg.artist_splits);
    let files = tokio::task::spawn_blocking(move || -> ApiResult<(Vec<Value>, Vec<SyncJob>)> {
        let root_canon = root.canonicalize().map_err(|e| ApiError::Internal(e.to_string()))?;
        let conn = db.connect()?;
        let all = entries(&root_canon, &music_root, &songs)?;
        if allowed.contains_key("album_artist") {
            if is_blank(allowed.get("album_artist")) {
                let per_track: Vec<Vec<String>> = all
                    .iter()
                    .map(|e| {
                        crate::exttags::read_effective(&conn, &e.path, &e.rel)
                            .map(|t| t.artists)
                            .unwrap_or_default()
                    })
                    .collect();
                let artists = all_artists(&splitter, &per_track);
                allowed.insert("album_artist".into(), json!(artists.join(", ")));
                allowed.insert(
                    "album_artists".into(),
                    Value::Array(artists.iter().map(|a| json!(a)).collect()),
                );
            } else {
                let album_artist = tags::scalar_string(allowed.get("album_artist").unwrap());
                let parts: Vec<Value> = splitter.split(&album_artist, false).iter().map(|a| json!(a)).collect();
                allowed.insert("album_artists".into(), Value::Array(parts));
            }
        }
        let mut results = Vec::new();
        let mut jobs = Vec::new();
        for entry in &all {
            let (value, job) = apply_one(&conn, &root_canon, &layout, entry, &allowed)?;
            results.push(value);
            jobs.push(job);
        }
        Ok((results, jobs))
    })
    .await??;
    let (files, jobs) = files;
    spawn_sync(&state, jobs);

    rescan(&state, &creds).await;
    Ok(Json(json!({ "files": files })))
}

/// Замена имени в списке: делить, менять совпавшее и собирать без повторов.
fn replace_names(splitter: &Splitter, names: &[String], old: &str, new_name: &str) -> Vec<String> {
    let mut result: Vec<String> = Vec::new();
    let mut seen = std::collections::HashSet::new();
    for name in names {
        for part in splitter.split(name, false) {
            let value = if norm_key(&part) == old { new_name.to_owned() } else { part };
            if seen.insert(norm_key(&value)) {
                result.push(value);
            }
        }
    }
    result
}

fn contains_old(splitter: &Splitter, names: &[String], old: &str) -> bool {
    names
        .iter()
        .any(|a| splitter.split(a, false).iter().any(|x| norm_key(x) == old))
}

async fn rename_artist_route(
    State(state): State<AppState>,
    creds: Credentials,
    AxumPath(artist_id): AxumPath<String>,
    ApiJson(body): ApiJson<Value>,
) -> ApiResult<Json<Value>> {
    let body = object_body(body).unwrap_or_default();
    let new_name = tags::scalar_string(body.get("name").unwrap_or(&Value::Null)).trim().to_owned();
    if new_name.is_empty() {
        return Err(ApiError::BadRequest("пустое имя".into()));
    }
    let artist = state.nd.call(&creds, "getArtist", &[("id", artist_id.clone())]).await?;
    let artist = artist
        .get("artist")
        .cloned()
        .ok_or_else(|| ApiError::Navidrome { message: "Navidrome не вернул artist".into(), code: None })?;
    let nd_old = norm_key(artist.get("name").and_then(Value::as_str).unwrap_or(""));
    if nd_old.is_empty() {
        return Err(ApiError::BadRequest("исполнитель не найден".into()));
    }
    // действующее имя может отличаться от записи Navidrome (переименование лежит во внешних метаданных)
    let alias: Option<String> = {
        let artist_id = artist_id.clone();
        state
            .db
            .call(move |c| {
                c.query_row(
                    "SELECT name FROM artist_aliases WHERE artist_id=?1",
                    [&artist_id],
                    |r| r.get::<_, String>(0),
                )
                .optional()
            })
            .await?
    };
    let eff_old = alias.as_ref().map(|n| norm_key(n)).filter(|n| !n.is_empty()).unwrap_or_else(|| nd_old.clone());
    let mut olds: Vec<String> = vec![eff_old.clone()];
    if nd_old != eff_old {
        olds.push(nd_old.clone());
    }
    let splitter = Splitter::load(&state.cfg.artist_exceptions, &state.cfg.artist_splits);

    // все песни библиотеки постранично: совпадение по id, по ссылкам или по разделённым именам
    // разделения кэшируются: имена артистов повторяются на тысячах треков
    let mut split_cache: std::collections::HashMap<String, Vec<String>> = std::collections::HashMap::new();
    let mut matched: Vec<Value> = Vec::new();
    let mut offset = 0u32;
    loop {
        let params: Vec<(&str, String)> = vec![
            ("query", String::new()),
            ("songCount", "500".into()),
            ("songOffset", offset.to_string()),
            ("artistCount", "0".into()),
            ("albumCount", "0".into()),
        ];
        let reply = state.nd.call(&creds, "search3", &params).await?;
        let songs = reply
            .get("searchResult3")
            .and_then(|r| r.get("song"))
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        for song in &songs {
            let mut refs: Vec<&Value> = Vec::new();
            if let Some(list) = song.get("artists").and_then(Value::as_array) {
                refs.extend(list.iter());
            }
            if let Some(list) = song.get("albumArtists").and_then(Value::as_array) {
                refs.extend(list.iter());
            }
            let ref_match = refs.iter().any(|r| {
                r.get("id").and_then(Value::as_str) == Some(artist_id.as_str())
                    || olds.contains(&norm_key(r.get("name").and_then(Value::as_str).unwrap_or("")))
            });
            let name_match = ["artist", "albumArtist", "displayAlbumArtist"].iter().any(|field| {
                let name = song.get(*field).and_then(Value::as_str).unwrap_or("");
                if olds.contains(&norm_key(name)) {
                    return true;
                }
                if !splitter.has_separators(name) {
                    return false;
                }
                let parts = split_cache
                    .entry(name.to_owned())
                    .or_insert_with(|| splitter.split(name, false));
                parts.iter().any(|x| olds.contains(&norm_key(x)))
            });
            if song.get("artistId").and_then(Value::as_str) == Some(artist_id.as_str()) || ref_match || name_match {
                matched.push(song.clone());
            }
        }
        let count = songs.len() as u32;
        if count < 500 {
            break;
        }
        offset += count;
    }

    let root = state.cfg.library_dir.clone();
    let layout = state.cfg.storage_layout.clone();
    let music_root = state.nd.music_root().to_owned();
    let db = state.db.clone();
    let alias_artist_id = artist_id.clone();
    let changed = tokio::task::spawn_blocking(move || -> ApiResult<(usize, Vec<SyncJob>)> {
        let root_canon = root.canonicalize().map_err(|e| ApiError::Internal(e.to_string()))?;
        let conn = db.connect()?;
        let all = entries(&root_canon, &music_root, &matched)?;
        let mut changed = 0usize;
        let mut jobs: Vec<SyncJob> = Vec::new();
        for entry in &all {
            let t = crate::exttags::read_effective(&conn, &entry.path, &entry.rel)?;
            let mut ch = Map::new();
            let mut artists_now = t.artists.clone();
            for o in &olds {
                if contains_old(&splitter, &artists_now, o) {
                    artists_now = replace_names(&splitter, &artists_now, o, &new_name);
                }
            }
            if artists_now != t.artists {
                ch.insert("artists".into(), Value::Array(artists_now.iter().map(|a| json!(a)).collect()));
            }
            let mut album_artists = if !t.album_artists.is_empty() {
                t.album_artists.clone()
            } else {
                splitter.split(&t.album_artist, false)
            };
            let album_before = album_artists.clone();
            for o in &olds {
                if contains_old(&splitter, &album_artists, o) {
                    album_artists = replace_names(&splitter, &album_artists, o, &new_name);
                }
            }
            if album_artists != album_before {
                ch.insert("album_artist".into(), json!(album_artists.join(", ")));
                ch.insert("album_artists".into(), Value::Array(album_artists.iter().map(|a| json!(a)).collect()));
            }
            if !ch.is_empty() {
                let (_, job) = apply_one(&conn, &root_canon, &layout, entry, &ch)?;
                jobs.push(job);
                changed += 1;
            }
        }
        if changed == 0 {
            return Err(ApiError::BadRequest("Не найдены треки с этим исполнителем в тегах".into()));
        }
        // запомнить действующее имя, чтобы следующее переименование нашло треки и в обратную сторону
        if norm_key(&new_name) == nd_old {
            conn.execute("DELETE FROM artist_aliases WHERE artist_id=?1", [&alias_artist_id])?;
        } else {
            conn.execute(
                "INSERT OR REPLACE INTO artist_aliases(artist_id, name) VALUES (?1,?2)",
                rusqlite::params![alias_artist_id, new_name],
            )?;
        }
        Ok((changed, jobs))
    })
    .await??;
    let (changed, jobs) = changed;
    spawn_sync(&state, jobs);

    rescan(&state, &creds).await;
    Ok(Json(json!({ "changed_files": changed })))
}

fn song_info(song: &Value) -> Value {
    json!({
        "id": song.get("id").cloned().unwrap_or(Value::Null),
        "title": song.get("title").cloned().unwrap_or(Value::Null),
        "artist": song.get("artist").cloned().unwrap_or(Value::Null),
        "album": song.get("album").cloned().unwrap_or(Value::Null),
        "coverArt": song.get("coverArt").cloned().unwrap_or(Value::Null),
        "duration": song.get("duration").cloned().unwrap_or(Value::Null),
    })
}

async fn delete_files(
    state: &AppState,
    creds: &Credentials,
    songs: Vec<Value>,
    kind: &str,
    title: &str,
    artist: &str,
    cover: &str,
) -> ApiResult<Value> {
    let root = state.cfg.library_dir.clone();
    let db = state.db.clone();
    let trash_root = state.cfg.trash_dir.clone();
    let username = creds.username.clone();
    let music_root = state.nd.music_root().to_owned();
    let kind = kind.to_owned();
    let title = title.to_owned();
    let artist = artist.to_owned();
    let cover = cover.to_owned();
    let summary = tokio::task::spawn_blocking(move || -> ApiResult<Value> {
        let root_canon = root.canonicalize().map_err(|e| ApiError::Internal(e.to_string()))?;
        let resolved = entries(&root_canon, &music_root, &songs)?;
        let files: Vec<TrashFile> = resolved
            .into_iter()
            .zip(songs.iter())
            .map(|(entry, song)| TrashFile { path: entry.path, rel: entry.rel, info: song_info(song) })
            .collect();
        trash::delete_blocking(&db, &trash_root, &root_canon, &username, files, &kind, &title, &artist, &cover)
    })
    .await??;
    rescan(state, creds).await;
    Ok(summary)
}

async fn delete_track_route(
    State(state): State<AppState>,
    creds: Credentials,
    AxumPath(song_id): AxumPath<String>,
) -> ApiResult<Json<Value>> {
    let song = library::song(&state, &creds, &song_id).await?;
    let title = song.get("title").and_then(Value::as_str).unwrap_or("").to_owned();
    let artist = song.get("artist").and_then(Value::as_str).unwrap_or("").to_owned();
    let cover = song.get("coverArt").and_then(Value::as_str).unwrap_or("").to_owned();
    let summary = delete_files(&state, &creds, vec![song], "track", &title, &artist, &cover).await?;
    Ok(Json(summary))
}

async fn delete_album_route(
    State(state): State<AppState>,
    creds: Credentials,
    AxumPath(album_id): AxumPath<String>,
) -> ApiResult<Json<Value>> {
    let album = library::album(&state, &creds, &album_id).await?;
    let songs: Vec<Value> = album.get("song").and_then(Value::as_array).cloned().unwrap_or_default();
    if songs.is_empty() {
        return Err(ApiError::NotFound("в альбоме нет треков".into()));
    }
    let text = |field: &str| album.get(field).and_then(Value::as_str).unwrap_or("").to_owned();
    let summary = delete_files(&state, &creds, songs, "album", &text("name"), &text("artist"), &text("coverArt"))
        .await?;
    Ok(Json(summary))
}

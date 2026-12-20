//! Список библиотеки на сервере (порт `snapshot.py`, MIT): готовые сжатые части для всех устройств.
//!
//! Версия — хэш содержимого частей, а не время сканирования: повторное сканирование без
//! изменений не заставляет клиентов качать список заново. Отметок «Любимого» в списке нет.

use std::{
    collections::{HashMap, HashSet},
    io::Write as _,
    path::PathBuf,
    sync::atomic::Ordering,
    time::{SystemTime, UNIX_EPOCH},
};

use chrono::DateTime;
use flate2::{read::GzDecoder, write::GzEncoder, Compression};
use rusqlite::{Connection, OptionalExtension as _};
use serde_json::{json, Map, Value};
use sha1::{Digest as _, Sha1};

use crate::{
    art_registry::Registry,
    db::Db,
    error::{ApiError, ApiResult},
    library,
    nd::Credentials,
    state::AppState,
};

const CHUNK: usize = 1000;
const PAGE: usize = 500;
const KEEP: usize = 2; // прошлая версия остаётся: кто-то может докачивать её прямо сейчас
const SONG_FIELDS: [&str; 20] = [
    "id", "title", "album", "albumId", "artist", "artistId", "artists", "albumArtists",
    "displayAlbumArtist", "track", "discNumber", "year", "genre", "duration", "bitRate",
    "suffix", "contentType", "size", "coverArt", "created",
];
const ALBUM_FIELDS: [&str; 10] = [
    "id", "name", "artist", "artistId", "coverArt", "songCount", "duration", "year", "genre", "created",
];

fn internal(e: impl std::fmt::Display) -> ApiError {
    ApiError::Internal(e.to_string())
}

pub fn root(state: &AppState) -> PathBuf {
    state.cfg.data_dir.join("snapshot")
}

pub(crate) fn read_meta(root: &std::path::Path) -> Option<Value> {
    let text = std::fs::read_to_string(root.join("current.json")).ok()?;
    serde_json::from_str(&text).ok()
}

/// Как Python печатает значения в метке: `None`, `True`/`False`, числа и строки как есть.
fn py_str(value: Option<&Value>) -> String {
    match value {
        None | Some(Value::Null) => "None".to_string(),
        Some(Value::Bool(b)) => if *b { "True" } else { "False" }.to_string(),
        Some(Value::String(s)) => s.clone(),
        Some(other) => other.to_string(),
    }
}

fn truthy(value: Option<&Value>) -> bool {
    match value {
        Some(Value::Bool(b)) => *b,
        Some(Value::Number(n)) => n.as_f64().is_some_and(|f| f != 0.0),
        Some(Value::String(s)) => !s.is_empty(),
        Some(Value::Array(a)) => !a.is_empty(),
        Some(Value::Object(o)) => !o.is_empty(),
        _ => false,
    }
}

/// Метка состояния: сканирование Navidrome и реестр обложек.
async fn stamp(state: &AppState, status: &Value) -> ApiResult<String> {
    let art_version = state
        .db
        .call(|c| Registry::new(c).version())
        .await?;
    Ok(format!(
        "{}|{}{}",
        py_str(status.get("count")),
        py_str(status.get("lastScan")),
        format!("|{art_version}"),
    ))
}

/// Пусто ли значение для списка: Python убирает `None`, `""`, `[]` и `0`.
fn is_empty_field(value: &Value) -> bool {
    match value {
        Value::Null | Value::Bool(false) => true,
        Value::Number(n) => n.as_f64().is_some_and(|f| f == 0.0),
        Value::String(s) => s.is_empty(),
        Value::Array(a) => a.is_empty(),
        _ => false,
    }
}

fn pick(item: &Value, fields: &[&str]) -> Map<String, Value> {
    let mut out = Map::new();
    for field in fields {
        if let Some(value) = item.get(*field) {
            if !is_empty_field(value) {
                out.insert(field.to_string(), value.clone());
            }
        }
    }
    out
}

/// Упаковать JSON в gzip с mtime=0: одинаковое содержимое даёт одинаковые байты.
fn pack(data: &Value) -> Vec<u8> {
    let raw = serde_json::to_vec(data).expect("сериализация списка");
    let mut encoder = GzEncoder::new(Vec::new(), Compression::default());
    encoder.write_all(&raw).expect("gzip");
    encoder.finish().expect("gzip")
}

fn unpack(bytes: &[u8]) -> ApiResult<Value> {
    use std::io::Read as _;
    let mut out = Vec::new();
    GzDecoder::new(bytes).read_to_end(&mut out).map_err(internal)?;
    serde_json::from_slice(&out).map_err(internal)
}

/// Дата файла для списка с учётом запомненных дат правок (порт `_file_date`).
fn file_date(
    library: &std::path::Path,
    rel: &str,
    known: &HashMap<String, f64>,
    tz: chrono_tz::Tz,
) -> String {
    if rel.is_empty() {
        return String::new();
    }
    let ts = known.get(rel).copied().or_else(|| {
        std::fs::metadata(library.join(rel))
            .ok()
            .and_then(|m| m.modified().ok())
            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
            .map(|d| d.as_secs_f64())
    });
    match ts.and_then(|f| DateTime::from_timestamp(f as i64, 0)) {
        Some(dt) => dt.with_timezone(&tz).format("%Y-%m-%d").to_string(),
        None => String::new(),
    }
}

/// Подставить отпечатки обложек из реестра (порт `_with_art`).
fn with_art(
    songs: &mut [(Map<String, Value>, String)],
    albums: &mut [Map<String, Value>],
    conn: &Connection,
) -> ApiResult<()> {
    let reg = Registry::new(conn);
    let (album_rows, track_rows) = reg.snapshot()?;
    let groups = reg.groups()?;
    let mut first: HashMap<String, ((i64, i64), String)> = HashMap::new();
    for (song, rel) in songs.iter_mut() {
        if rel.is_empty() {
            continue;
        }
        let folder = groups.get(rel).cloned().unwrap_or_else(|| crate::art_registry::folder_of(rel));
        if !album_rows.contains_key(&folder) && !track_rows.contains_key(rel) {
            continue;
        }
        let art = track_rows
            .get(rel)
            .cloned()
            .or_else(|| album_rows.get(&folder).cloned())
            .unwrap_or_default();
        if art.is_empty() {
            song.shift_remove("coverArt");
        } else {
            song.insert("coverArt".into(), json!(art));
        }
        let order = (
            song.get("discNumber").and_then(Value::as_i64).unwrap_or(0),
            song.get("track").and_then(Value::as_i64).unwrap_or(0),
        );
        let aid = song.get("albumId").and_then(Value::as_str).unwrap_or("").to_owned();
        if !aid.is_empty() {
            let better = match first.get(&aid) {
                Some((existing, _)) => order < *existing,
                None => true,
            };
            if better {
                let album_art = album_rows.get(&folder).filter(|s| !s.is_empty()).cloned().unwrap_or_else(|| art.clone());
                first.insert(aid, (order, album_art));
            }
        }
    }
    for album in albums.iter_mut() {
        if let Some((_, art)) = album.get("id").and_then(Value::as_str).and_then(|id| first.get(id)) {
            if art.is_empty() {
                album.shift_remove("coverArt");
            } else {
                album.insert("coverArt".into(), json!(art));
            }
        }
    }
    Ok(())
}

fn set_text(map: &mut Map<String, Value>, field: &str, value: &str) {
    if value.is_empty() {
        map.shift_remove(field);
    } else {
        map.insert(field.to_string(), json!(value));
    }
}

fn set_number(map: &mut Map<String, Value>, field: &str, value: u32) {
    if value == 0 {
        map.shift_remove(field);
    } else {
        map.insert(field.to_string(), json!(value));
    }
}

fn name_objects(names: &[String], original: Option<&Vec<Value>>) -> Value {
    Value::Array(
        names
            .iter()
            .filter(|n| !n.is_empty())
            .enumerate()
            .map(|(i, n)| {
                let mut obj = json!({ "name": n });
                if let Some(id) = original
                    .and_then(|list| list.get(i))
                    .and_then(|v| v.get("id"))
                    .cloned()
                {
                    obj["id"] = id;
                }
                obj
            })
            .collect(),
    )
}

/// Действующие метаданные поверх данных Navidrome (внешнее хранилище важнее тегов файла).
fn override_song(picked: &mut Map<String, Value>, et: &crate::tags::Tags) {
    set_text(picked, "title", &et.title);
    set_text(picked, "album", &et.album);
    set_text(picked, "genre", &et.genre);
    set_number(picked, "track", et.track);
    set_number(picked, "discNumber", et.disc);
    set_number(picked, "year", et.year);
    let artist_names: Vec<String> = et.artists.iter().filter(|s| !s.is_empty()).cloned().collect();
    if artist_names.is_empty() {
        picked.shift_remove("artists");
        picked.shift_remove("artist");
        picked.shift_remove("artistId");
    } else {
        let original_artists = picked.get("artists").and_then(Value::as_array).cloned();
        picked.insert("artists".into(), name_objects(&artist_names, original_artists.as_ref()));
        picked.insert("artist".into(), json!(artist_names.join(", ")));
        // artistId прежнего артиста сохраняем: по нему приложение переименовывает обратно
    }
    let album_artists: Vec<String> = et.album_artists.iter().filter(|s| !s.is_empty()).cloned().collect();
    if album_artists.is_empty() {
        picked.shift_remove("albumArtists");
    } else {
        let original_album_artists = picked.get("albumArtists").and_then(Value::as_array).cloned();
        picked.insert("albumArtists".into(), name_objects(&album_artists, original_album_artists.as_ref()));
    }
    let album_artist = if !et.album_artist.is_empty() {
        et.album_artist.clone()
    } else {
        album_artists.join(", ")
    };
    if album_artist.is_empty() {
        picked.shift_remove("albumArtist");
        picked.shift_remove("displayAlbumArtist");
    } else {
        picked.insert("albumArtist".into(), json!(album_artist));
        picked.insert("displayAlbumArtist".into(), json!(album_artist));
    }
}

fn override_album(album: &mut Map<String, Value>, et: &crate::tags::Tags) {
    set_text(album, "name", &et.album);
    set_text(album, "genre", &et.genre);
    set_number(album, "year", et.year);
    let artist = if !et.album_artist.is_empty() {
        et.album_artist.clone()
    } else {
        et.artists.join(", ")
    };
    if artist.is_empty() {
        album.shift_remove("artist");
        album.shift_remove("artistId");
    } else {
        album.insert("artist".into(), json!(artist));
        album.shift_remove("artistId");
    }
}

/// Собрать части списка из сырых песен и альбомов Navidrome. Блокирующий.
fn compute_parts(
    db: &Db,
    library_dir: &std::path::Path,
    music_root: &str,
    tz: chrono_tz::Tz,
    raw_songs: &[Value],
    raw_albums: &[Value],
) -> ApiResult<(Vec<(String, Vec<u8>)>, usize, usize)> {
    let conn = db.connect()?;
    let mut known_stmt = conn.prepare("SELECT rel_path, file_time FROM tracks_meta WHERE file_time IS NOT NULL")?;
    let known: HashMap<String, f64> = known_stmt
        .query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, f64>(1)?)))?
        .collect::<rusqlite::Result<_>>()?;
    drop(known_stmt);

    let album_external: std::cell::RefCell<HashMap<String, crate::tags::Tags>> =
        std::cell::RefCell::new(HashMap::new());
    let mut songs: Vec<(Map<String, Value>, String)> = raw_songs
        .iter()
        .map(|song| {
            let rel = library::relative_path(music_root, &library::raw_path(song)).unwrap_or_default();
            let mut picked = pick(song, &SONG_FIELDS);
            let date = file_date(library_dir, &rel, &known, tz);
            picked.insert("fileDate".into(), json!(date));
            if let Some(et) = crate::exttags::get(&conn, &rel) {
                override_song(&mut picked, &et);
                if let Some(album_id) = picked.get("albumId").and_then(Value::as_str) {
                    album_external.borrow_mut().entry(album_id.to_owned()).or_insert(et);
                }
            }
            (picked, rel)
        })
        .collect();
    songs.sort_by(|a, b| {
        a.0.get("id").and_then(Value::as_str).cmp(&b.0.get("id").and_then(Value::as_str))
    });
    let mut albums: Vec<Map<String, Value>> = raw_albums.iter().map(|a| pick(a, &ALBUM_FIELDS)).collect();
    albums.sort_by(|a, b| a.get("id").and_then(Value::as_str).cmp(&b.get("id").and_then(Value::as_str)));

    with_art(&mut songs, &mut albums, &conn)?;

    let album_external = album_external.into_inner();
    if !album_external.is_empty() {
        for album in albums.iter_mut() {
            if let Some(id) = album.get("id").and_then(Value::as_str) {
                if let Some(et) = album_external.get(id) {
                    override_album(album, et);
                }
            }
        }
    }

    let song_objects: Vec<Value> = songs.into_iter().map(|(s, _)| Value::Object(s)).collect();
    let songs_count = song_objects.len();
    let albums_count = albums.len();
    let mut parts: Vec<(String, Vec<u8>)> = Vec::new();
    for (i, chunk) in song_objects.chunks(CHUNK).enumerate() {
        parts.push((format!("songs-{i}.json.gz"), pack(&Value::Array(chunk.to_vec()))));
    }
    parts.push(("albums.json.gz".into(), pack(&Value::Array(albums.into_iter().map(Value::Object).collect()))));
    Ok((parts, songs_count, albums_count))
}

/// Треки текущей версии списка из готовых частей.
pub(crate) fn songs_list(root: &std::path::Path, meta: &Value) -> Vec<Value> {
    let mut out = Vec::new();
    let version = meta.get("version").and_then(Value::as_str).unwrap_or("");
    let chunks = meta.get("chunks").and_then(Value::as_i64).unwrap_or(0);
    for i in 0..chunks {
        if let Ok(bytes) = std::fs::read(root.join(version).join(format!("songs-{i}.json.gz"))) {
            if let Ok(Value::Array(songs)) = unpack(&bytes) {
                out.extend(songs);
            }
        }
    }
    out
}

/// ids текущей версии списка из готовых частей (для сверки статистики).
fn song_ids(root: &std::path::Path, meta: &Value) -> HashSet<String> {
    let mut ids = HashSet::new();
    let version = meta.get("version").and_then(Value::as_str).unwrap_or("");
    let chunks = meta.get("chunks").and_then(Value::as_i64).unwrap_or(0);
    for i in 0..chunks {
        let Ok(bytes) = std::fs::read(root.join(version).join(format!("songs-{i}.json.gz"))) else { continue };
        if let Ok(Value::Array(songs)) = unpack(&bytes) {
            for song in songs {
                if let Some(id) = song.get("id").and_then(Value::as_str) {
                    ids.insert(id.to_owned());
                }
            }
        }
    }
    ids
}

/// Обновить исключения при построении списка, а не при запросе статистики.
fn reconcile_stats(db: &Db, ids: &HashSet<String>) -> ApiResult<()> {
    let mut conn = db.connect()?;
    let tx = conn.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
    let trash_ids: HashSet<String> = {
        let mut stmt = tx.prepare("SELECT info FROM trash")?;
        let rows = stmt.query_map([], |r| {
            let info: String = r.get(0)?;
            let value: Value = serde_json::from_str(&info).unwrap_or(Value::Null);
            Ok(value
                .get("track")
                .and_then(|t| t.get("id"))
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_owned())
        })?;
        rows.collect::<rusqlite::Result<_>>()?
    };
    let event_ids: HashSet<String> = {
        let mut stmt = tx.prepare("SELECT DISTINCT track_id FROM play_events")?;
        let rows = stmt.query_map([], |r| r.get::<_, String>(0))?;
        rows.collect::<rusqlite::Result<_>>()?
    };
    let old_missing: HashSet<String> = {
        let mut stmt = tx.prepare("SELECT track_id FROM unavailable_tracks")?;
        let rows = stmt.query_map([], |r| r.get::<_, String>(0))?;
        rows.collect::<rusqlite::Result<_>>()?
    };
    let mut missing: HashSet<String> = event_ids.union(&old_missing).filter(|id| !ids.contains(*id)).cloned().collect();
    for id in trash_ids {
        if !id.is_empty() {
            missing.insert(id);
        }
    }
    tx.execute("DELETE FROM unavailable_tracks", [])?;
    for id in &missing {
        tx.execute("INSERT INTO unavailable_tracks(track_id) VALUES (?1)", [id])?;
    }
    tx.execute(
        "INSERT OR REPLACE INTO stats_library_state(key, value) VALUES ('initialized', '1')",
        [],
    )?;
    tx.commit()?;
    Ok(())
}

/// Один раз перенести состояние уже имеющейся библиотеки в учёт статистики.
async fn initialize_stats(state: &AppState, root_dir: &std::path::Path, meta: &Value) -> ApiResult<()> {
    let initialized = state
        .db
        .call(|c| {
            c.query_row("SELECT 1 FROM stats_library_state WHERE key='initialized'", [], |r| r.get::<_, i64>(0))
                .optional()
                .map(|o| o.is_some())
        })
        .await?;
    if initialized {
        return Ok(());
    }
    let root_owned = root_dir.to_path_buf();
    let meta_owned = meta.clone();
    let db = state.db.clone();
    tokio::task::spawn_blocking(move || -> ApiResult<()> {
        reconcile_stats(&db, &song_ids(&root_owned, &meta_owned))
    })
    .await??;
    Ok(())
}

/// Записать части и метаданные, навести сверку статистики и убрать старые версии. Блокирующий.
fn write_build(
    root_dir: &std::path::Path,
    parts: &[(String, Vec<u8>)],
    stamp_text: &str,
    songs_count: usize,
    albums_count: usize,
) -> ApiResult<Value> {
    let mut sorted_names: Vec<&String> = parts.iter().map(|(name, _)| name).collect();
    sorted_names.sort();
    let mut digest = Sha1::new();
    for name in sorted_names {
        let data = &parts.iter().find(|(n, _)| n == name).unwrap().1;
        digest.update(data);
    }
    let version = format!("{:x}", digest.finalize())[..20].to_string();

    let folder = root_dir.join(&version);
    if !folder.exists() {
        let stamp_ns = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0);
        let tmp = root_dir.join(format!(".{version}-{stamp_ns}"));
        std::fs::create_dir_all(&tmp).map_err(internal)?;
        for (name, data) in parts {
            std::fs::write(tmp.join(name), data).map_err(internal)?;
        }
        std::fs::rename(&tmp, &folder).map_err(internal)?;
    }
    let meta = json!({
        "version": version,
        "stamp": stamp_text,
        "chunks": parts.len() - 1,
        "songs": songs_count,
        "albums": albums_count,
    });
    let tmp_meta = root_dir.join(".current.tmp");
    std::fs::write(&tmp_meta, meta.to_string()).map_err(internal)?;
    std::fs::rename(&tmp_meta, root_dir.join("current.json")).map_err(internal)?;
    prune(root_dir, &version);
    Ok(meta)
}

fn prune(root_dir: &std::path::Path, version: &str) {
    let Ok(entries) = std::fs::read_dir(root_dir) else { return };
    let mut dirs: Vec<PathBuf> = entries
        .flatten()
        .map(|e| e.path())
        .filter(|p| p.is_dir() && p.file_name().is_some_and(|n| n != version))
        .collect();
    dirs.sort_by_key(|p| {
        std::cmp::Reverse(std::fs::metadata(p).and_then(|m| m.modified()).unwrap_or(UNIX_EPOCH))
    });
    for dir in dirs.into_iter().skip(KEEP - 1) {
        let _ = std::fs::remove_dir_all(dir);
    }
}

async fn fetch_all_songs(state: &AppState, creds: &Credentials) -> ApiResult<Vec<Value>> {
    let mut out = Vec::new();
    loop {
        let params = [
            ("query", String::new()),
            ("songCount", PAGE.to_string()),
            ("songOffset", out.len().to_string()),
            ("artistCount", "0".into()),
            ("albumCount", "0".into()),
        ];
        let reply = state.nd.call(creds, "search3", &params).await?;
        let page: Vec<Value> = reply
            .get("searchResult3")
            .and_then(|r| r.get("song"))
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        let done = page.len() < PAGE;
        out.extend(page);
        if done {
            return Ok(out);
        }
    }
}

async fn fetch_all_albums(state: &AppState, creds: &Credentials) -> ApiResult<Vec<Value>> {
    let mut out = Vec::new();
    loop {
        let params = [
            ("type", "alphabeticalByName".to_string()),
            ("size", PAGE.to_string()),
            ("offset", out.len().to_string()),
        ];
        let reply = state.nd.call(creds, "getAlbumList2", &params).await?;
        let page: Vec<Value> = reply
            .get("albumList2")
            .and_then(|r| r.get("album"))
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        let done = page.len() < PAGE;
        out.extend(page);
        if done {
            return Ok(out);
        }
    }
}

async fn build_inner(state: &AppState, creds: &Credentials, stamp_text: String) -> ApiResult<Value> {
    let raw_songs = fetch_all_songs(state, creds).await?;
    let raw_albums = fetch_all_albums(state, creds).await?;
    let songs_count = raw_songs.len();
    let albums_count = raw_albums.len();
    let ids: HashSet<String> = raw_songs
        .iter()
        .filter_map(|s| s.get("id").and_then(Value::as_str).map(str::to_owned))
        .collect();
    let tz: chrono_tz::Tz = state
        .cfg
        .timezone
        .parse()
        .map_err(|_| ApiError::Internal("неверный часовой пояс".into()))?;
    let db = state.db.clone();
    let library_dir = state.cfg.library_dir.clone();
    let music_root = state.nd.music_root().to_owned();
    let root_dir = root(state);
    let (parts, _, _) = tokio::task::spawn_blocking(move || {
        compute_parts(&db, &library_dir, &music_root, tz, &raw_songs, &raw_albums)
    })
    .await??;

    let root_owned = root_dir.clone();
    let db2 = state.db.clone();
    let stamp_for_write = stamp_text.clone();
    let meta = tokio::task::spawn_blocking(move || -> ApiResult<Value> {
        let meta = write_build(&root_owned, &parts, &stamp_for_write, songs_count, albums_count)?;
        reconcile_stats(&db2, &ids)?;
        Ok(meta)
    })
    .await??;
    Ok(meta)
}

async fn build(state: &AppState, creds: Credentials, stamp_text: String, marked: bool) -> ApiResult<Value> {
    let _guard = state.snapshot_lock.lock().await;
    if !marked {
        state.snapshot_building.store(true, Ordering::SeqCst);
    }
    let result = build_inner(state, &creds, stamp_text).await;
    state.snapshot_building.store(false, Ordering::SeqCst);
    result
}

/// В отличие от `check` ждёт новый список: нужен для сверки, когда приложение давно не открывали.
pub async fn ensure_fresh(state: &AppState, creds: &Credentials) -> ApiResult<()> {
    let status_reply = state.nd.call(creds, "getScanStatus", &[]).await?;
    let status = status_reply.get("scanStatus").cloned().unwrap_or(Value::Null);
    let stamp_text = stamp(state, &status).await?;
    let root_dir = root(state);
    std::fs::create_dir_all(&root_dir).map_err(internal)?;
    let meta = read_meta(&root_dir);
    let stale = meta
        .as_ref()
        .is_none_or(|m| !truthy(status.get("scanning")) && m.get("stamp").and_then(Value::as_str) != Some(stamp_text.as_str()));
    if meta.is_none() || stale {
        build(state, creds.clone(), stamp_text, false).await?;
    }
    Ok(())
}

/// Текущая версия списка; при устаревании новый список строится в фоне, первый — сразу.
pub async fn check(state: &AppState, creds: &Credentials) -> ApiResult<Value> {
    let status_reply = state.nd.call(creds, "getScanStatus", &[]).await?;
    let status = status_reply.get("scanStatus").cloned().unwrap_or(Value::Null);
    let stamp_text = stamp(state, &status).await?;
    let root_dir = root(state);
    std::fs::create_dir_all(&root_dir).map_err(internal)?;

    let Some(meta) = read_meta(&root_dir) else {
        return build(state, creds.clone(), stamp_text, false).await;
    };

    initialize_stats(state, &root_dir, &meta).await?;

    let scanning = truthy(status.get("scanning"));
    let is_stale = meta.get("stamp").and_then(Value::as_str) != Some(stamp_text.as_str());
    if !scanning && is_stale
        && state
            .snapshot_building
            .compare_exchange(false, true, Ordering::SeqCst, Ordering::SeqCst)
            .is_ok()
        {
            let bg_state = state.clone();
            let bg_creds = creds.clone();
            let bg_stamp = stamp_text.clone();
            tokio::spawn(async move {
                if let Err(e) = build(&bg_state, bg_creds, bg_stamp, true).await {
                    tracing::warn!("список библиотеки не обновлён: {e}");
                }
            });
        }
    if state.snapshot_building.load(Ordering::SeqCst) || scanning {
        let mut with_building = meta.clone();
        if let Some(map) = with_building.as_object_mut() {
            map.insert("building".into(), Value::Bool(true));
        }
        return Ok(with_building);
    }
    Ok(meta)
}

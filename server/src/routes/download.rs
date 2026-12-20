//! Скачивание нескольких треков одним zip (порт `download_zip` из `app.py`, MIT).
//!
//! Python отдаёт zip потоком из памяти; здесь архив собирается во временный файл
//! (библиотека zip требует Seek при записи) и затем отдаётся потоком с диска:
//! содержимое и заголовки те же, временный файл удаляется после открытия.

use std::{
    collections::HashSet,
    path::{Path, PathBuf},
};

use axum::{
    body::Body,
    extract::{Query, State},
    http::{header, HeaderValue, Response},
    routing::get,
    Router,
};
use serde::Deserialize;
use serde_json::Value;

use crate::{
    art_registry::Registry,
    error::{ApiError, ApiResult},
    library,
    nd::Credentials,
    organize,
    routes::tracks::copy_with_cover,
    state::AppState,
    tags,
};

pub fn router() -> Router<AppState> {
    Router::new().route("/api/download/zip", get(zip_route))
}

#[derive(Deserialize)]
struct ZipQuery {
    ids: Option<String>,
    album: Option<String>,
    playlist: Option<String>,
    artist: Option<String>,
    #[serde(default)]
    starred: Option<String>,
}

fn truthy_flag(value: &Option<String>) -> bool {
    matches!(value.as_deref(), Some("true") | Some("1"))
}

async fn playlist(state: &AppState, creds: &Credentials, id: &str) -> ApiResult<Value> {
    let reply = state.nd.call(creds, "getPlaylist", &[("id", id.to_owned())]).await?;
    reply.get("playlist").cloned().ok_or_else(|| ApiError::Navidrome {
        message: "Navidrome не вернул playlist".into(),
        code: None,
    })
}

/// Песни и имя архива по параметрам запроса (порт `_ids_for`).
async fn ids_for(
    state: &AppState,
    creds: &Credentials,
    query: &ZipQuery,
) -> ApiResult<(Vec<Value>, String)> {
    if let Some(ids) = &query.ids {
        if !ids.is_empty() {
            let mut songs = Vec::new();
            for id in ids.split(',').filter(|s| !s.is_empty()) {
                songs.push(library::song(state, creds, id).await?);
            }
            return Ok((songs, "tracks".into()));
        }
    }
    if let Some(album_id) = &query.album {
        if !album_id.is_empty() {
            let album = library::album(state, creds, album_id).await?;
            let name = album.get("name").and_then(Value::as_str).unwrap_or("album").to_owned();
            let songs = album.get("song").and_then(Value::as_array).cloned().unwrap_or_default();
            return Ok((songs, name));
        }
    }
    if let Some(playlist_id) = &query.playlist {
        if !playlist_id.is_empty() {
            let pl = playlist(state, creds, playlist_id).await?;
            let name = pl.get("name").and_then(Value::as_str).unwrap_or("playlist").to_owned();
            let songs = pl.get("entry").and_then(Value::as_array).cloned().unwrap_or_default();
            return Ok((songs, name));
        }
    }
    if let Some(artist_id) = &query.artist {
        if !artist_id.is_empty() {
            let reply = state.nd.call(creds, "getArtist", &[("id", artist_id.clone())]).await?;
            let artist = reply.get("artist").cloned().unwrap_or(Value::Null);
            let name = artist.get("name").and_then(Value::as_str).unwrap_or("artist").to_owned();
            let mut songs = Vec::new();
            if let Some(albums) = artist.get("album").and_then(Value::as_array) {
                for album_ref in albums {
                    if let Some(album_id) = album_ref.get("id").and_then(Value::as_str) {
                        let album = library::album(state, creds, album_id).await?;
                        if let Some(list) = album.get("song").and_then(Value::as_array) {
                            songs.extend(list.iter().cloned());
                        }
                    }
                }
            }
            return Ok((songs, name));
        }
    }
    if truthy_flag(&query.starred) {
        let reply = state.nd.call(creds, "getStarred2", &[]).await?;
        let songs = reply
            .get("starred2")
            .and_then(|s| s.get("song"))
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        return Ok((songs, "Любимое".into()));
    }
    Err(ApiError::BadRequest("укажите ids, album, playlist, artist или starred".into()))
}

fn with_suffix(arc: &str, n: usize) -> String {
    let path = Path::new(arc);
    let stem = path.with_extension("");
    let ext = path.extension().map(|e| format!(".{}", e.to_string_lossy())).unwrap_or_default();
    format!("{}_{n}{ext}", stem.to_string_lossy().replace('\\', "/"))
}

async fn zip_route(
    State(state): State<AppState>,
    creds: Credentials,
    Query(query): Query<ZipQuery>,
) -> ApiResult<Response<Body>> {
    let (songs, name) = ids_for(&state, &creds, &query).await?;
    if songs.is_empty() {
        return Err(ApiError::NotFound("нет треков".into()));
    }
    let root = state.cfg.library_dir.clone();
    let artwork_dir = state.cfg.artwork_dir.clone();
    let tmp_dir = state.cfg.data_dir.join("tmp");
    let music_root = state.nd.music_root().to_owned();
    let db = state.db.clone();
    let temp_path = tokio::task::spawn_blocking(move || -> ApiResult<tempfile::TempPath> {
        let root_canon = root.canonicalize().map_err(|e| ApiError::Internal(e.to_string()))?;
        let conn = db.connect()?;
        let reg = Registry::new(&conn);
        let mut entries: Vec<(PathBuf, String)> = Vec::new();
        for song in &songs {
            let raw = library::raw_path(song);
            let rel = library::relative_path(&music_root, &raw)?;
            let (path, shown) = library::file_of(&root_canon, &rel, &raw)?;
            entries.push((path, shown));
        }

        std::fs::create_dir_all(&tmp_dir).map_err(|e| ApiError::Internal(e.to_string()))?;
        let out_file = tempfile::Builder::new().prefix("libra-zip-").suffix(".zip").tempfile_in(&tmp_dir)
            .map_err(|e| ApiError::Internal(e.to_string()))?;
        let mut writer = zip::ZipWriter::new(out_file.as_file().try_clone().map_err(|e| ApiError::Internal(e.to_string()))?);
        let mut used: HashSet<String> = HashSet::new();
        for (path, rel) in &entries {
            let ext = path.extension().map(|e| format!(".{}", e.to_string_lossy())).unwrap_or_default();
            let mut arc = if reg.has_group(rel)? {
                let tags_read = tags::read_tags(path)?;
                organize::target_relpath(&tags_read, &ext).to_string_lossy().replace('\\', "/")
            } else {
                rel.clone()
            };
            while used.contains(&arc) {
                arc = with_suffix(&arc, used.len());
            }
            used.insert(arc.clone());

            // копия с вшитой обложкой — как в Python `_with_cover`; нет обложки — сам файл
            let art = reg.resolve(rel)?;
            let copy = if art.is_empty() {
                None
            } else {
                copy_with_cover(path, &artwork_dir, &art, &tmp_dir)?
            };
            let source: &Path = copy.as_ref().map(|p| p.as_ref()).unwrap_or(path);
            let options: zip::write::FileOptions<'_, ()> = zip::write::FileOptions::default().large_file(true);
            writer.start_file(&arc, options).map_err(|e| ApiError::Internal(e.to_string()))?;
            let mut src = std::fs::File::open(source).map_err(|e| ApiError::Internal(e.to_string()))?;
            std::io::copy(&mut src, &mut writer).map_err(|e| ApiError::Internal(e.to_string()))?;
            drop(copy);
        }
        writer.finish().map_err(|e| ApiError::Internal(e.to_string()))?;
        Ok(out_file.into_temp_path())
    })
    .await??;

    let safe: String = name.chars().filter(|c| !"\\/:*?\"<>|".contains(*c)).collect();
    let safe = if safe.is_empty() { "music".to_owned() } else { safe };
    let encoded = format!("{safe}.zip")
        .bytes()
        .map(|b| {
            if b.is_ascii_alphanumeric() || b"!#$&+-.^_`|~".contains(&b) {
                (b as char).to_string()
            } else {
                format!("%{b:02X}")
            }
        })
        .collect::<String>();
    let disposition = HeaderValue::from_str(&format!("attachment; filename*=UTF-8''{encoded}"))
        .map_err(|e| ApiError::Internal(e.to_string()))?;

    let file = tokio::fs::File::open(temp_path.to_path_buf()).await.map_err(|e| ApiError::Internal(e.to_string()))?;
    // имя временного файла можно убрать: открытый дескриптор продолжит читать
    drop(temp_path);
    Response::builder()
        .header(header::CONTENT_TYPE, "application/zip")
        .header(header::CONTENT_DISPOSITION, disposition)
        .body(Body::from_stream(tokio_util::io::ReaderStream::new(file)))
        .map_err(|e| ApiError::Internal(e.to_string()))
}

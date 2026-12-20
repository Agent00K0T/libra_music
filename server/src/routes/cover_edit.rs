//! Смена обложки альбома или трека: файлом из формы или по ссылке.
//!
//! Картинка кладётся в хранилище по отпечатку, а реестр запоминает, чья она
//! (весь альбом или один трек); в файлы обложка вшивается фоном в максимальном разрешении,
//! поэтому отдача трека обратно идёт без пересборки файла.

use std::collections::BTreeSet;

use axum::{
    extract::{DefaultBodyLimit, Multipart, Path, Query, State},
    routing::put,
    Json, Router,
};
use serde::Deserialize;
use serde_json::{json, Map, Value};

use crate::{
    art_registry::Registry,
    art_write,
    error::{ApiError, ApiJson, ApiResult},
    image_download, library,
    nd::Credentials,
    proxy,
    routes::tag_edit::{spawn_sync, SyncJob},
    state::AppState,
};

/// Файл обложки может быть большим: стандартных 2 МБ мало.
const UPLOAD_LIMIT: usize = 64 << 20;

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/albums/{album_id}/cover", put(album_cover).fallback(proxy::proxy))
        .route("/api/albums/{album_id}/cover/url", put(album_cover_url).fallback(proxy::proxy))
        .route("/api/tracks/{song_id}/cover", put(track_cover).fallback(proxy::proxy))
        .route("/api/tracks/{song_id}/cover/url", put(track_cover_url).fallback(proxy::proxy))
        .layer(DefaultBodyLimit::max(UPLOAD_LIMIT))
}

#[derive(Deserialize)]
struct CoverUrlIn {
    url: String,
    #[serde(default)]
    album_only: bool,
}

#[derive(Deserialize, Default)]
struct AlbumCoverQuery {
    #[serde(default)]
    album_only: bool,
}

/// Поле формы `file`; без него 422, как у FastAPI.
async fn read_file_field(mut form: Multipart) -> ApiResult<Vec<u8>> {
    while let Some(field) = form
        .next_field()
        .await
        .map_err(|e| ApiError::Unprocessable(e.to_string()))?
    {
        if field.name() == Some("file") {
            let bytes = field.bytes().await.map_err(|e| ApiError::Unprocessable(e.to_string()))?;
            return Ok(bytes.to_vec());
        }
    }
    Err(ApiError::Unprocessable("поле file обязательно".into()))
}

async fn album_cover(
    creds: Credentials,
    State(state): State<AppState>,
    Path(album_id): Path<String>,
    Query(q): Query<AlbumCoverQuery>,
    form: Multipart,
) -> ApiResult<Json<Value>> {
    let album_only = q.album_only && crate::plugins::enabled(&state.cfg, "apple");
    let (data, _) = image_download::normalize(read_file_field(form).await?, &state.cfg.ffmpeg).await?;
    let (files, jobs) = set_album_cover(&state, &creds, &album_id, data, album_only).await?;
    spawn_sync(&state, jobs);
    Ok(Json(json!({ "files": files })))
}

async fn album_cover_url(
    creds: Credentials,
    State(state): State<AppState>,
    Path(album_id): Path<String>,
    ApiJson(body): ApiJson<CoverUrlIn>,
) -> ApiResult<Json<Value>> {
    let album_only = body.album_only && crate::plugins::enabled(&state.cfg, "apple");
    let (data, _) = image_download::fetch(&body.url, &state.cfg.ffmpeg).await?;
    let (files, jobs) = set_album_cover(&state, &creds, &album_id, data, album_only).await?;
    spawn_sync(&state, jobs);
    Ok(Json(json!({ "files": files })))
}

async fn track_cover(
    creds: Credentials,
    State(state): State<AppState>,
    Path(song_id): Path<String>,
    form: Multipart,
) -> ApiResult<Json<Value>> {
    let (data, _) = image_download::normalize(read_file_field(form).await?, &state.cfg.ffmpeg).await?;
    let job = set_track_cover(&state, &creds, &song_id, data).await?;
    spawn_sync(&state, vec![job]);
    Ok(Json(json!({ "ok": true })))
}

async fn track_cover_url(
    creds: Credentials,
    State(state): State<AppState>,
    Path(song_id): Path<String>,
    ApiJson(body): ApiJson<CoverUrlIn>,
) -> ApiResult<Json<Value>> {
    let (data, _) = image_download::fetch(&body.url, &state.cfg.ffmpeg).await?;
    let job = set_track_cover(&state, &creds, &song_id, data).await?;
    spawn_sync(&state, vec![job]);
    Ok(Json(json!({ "ok": true })))
}

/// Обложка всего альбома (или только лицевая альбома при `album_only = true`).
/// Возвращает число изменённых файлов и задания фоновой записи в файлы.
async fn set_album_cover(
    state: &AppState,
    creds: &Credentials,
    album_id: &str,
    data: Vec<u8>,
    album_only: bool,
) -> ApiResult<(usize, Vec<SyncJob>)> {
    let album = library::album(state, creds, album_id).await?;
    let songs: Vec<Value> = album.get("song").and_then(Value::as_array).cloned().unwrap_or_default();
    let mut entries = Vec::new();
    let mut song_ids = Vec::new();
    for song in &songs {
        let raw = library::raw_path(song);
        entries.push((library::relative_path(state.nd.music_root(), &raw)?, raw));
        if let Some(id) = song.get("id").and_then(Value::as_str) {
            song_ids.push(id.to_string());
        }
    }

    let (library_dir, art_dir, cache_dir) =
        (state.cfg.library_dir.clone(), state.cfg.artwork_dir.clone(), state.cfg.cover_cache_dir.clone());
    let db = state.db.clone();
    let album_key = format!("al-{album_id}");
    tokio::task::spawn_blocking(move || -> ApiResult<(usize, Vec<SyncJob>)> {
        // сначала проверяем все файлы: если хоть одного нет — ничего не меняем
        let mut shown: Vec<(std::path::PathBuf, String)> = Vec::new();
        for (rel, raw) in &entries {
            shown.push(library::file_of(&library_dir, rel, raw)?);
        }
        let art = art_write::put(&art_dir, &data, true)?;
        let conn = db.connect()?;
        let reg = Registry::new(&conn);
        if album_only {
            let mut by_folder: std::collections::BTreeMap<String, Vec<(String, String)>> = std::collections::BTreeMap::new();
            for (_, rel) in &shown {
                let folder = reg.group(rel)?;
                let prev = reg.resolve(rel)?;
                let list = by_folder.entry(folder).or_default();
                if !prev.is_empty() {
                    list.push((rel.clone(), prev));
                }
            }
            for (folder, tracks) in &by_folder {
                reg.set_per_track(folder, &art, tracks)?;
            }
            // старые копии обложки самого альбома больше не нужны; треки не трогаем
            art_write::forget_covers(&cache_dir, &album_key);
            return Ok((0, Vec::new()));
        }
        let mut folders = BTreeSet::new();
        for (_, rel) in &shown {
            folders.insert(reg.group(rel)?);
        }
        for folder in &folders {
            reg.set_album(folder, &art)?;
        }
        // старые копии обложек Navidrome больше не нужны
        art_write::forget_covers(&cache_dir, &album_key);
        for id in &song_ids {
            art_write::forget_covers(&cache_dir, &format!("mf-{id}"));
        }
        let count = shown.len();
        let jobs = shown
            .into_iter()
            .map(|(path, rel)| SyncJob { path, rel, changes: Map::new() })
            .collect();
        Ok((count, jobs))
    })
    .await?
}

/// Обложка одного трека: у альбома остальные треки сохраняют прежнюю.
async fn set_track_cover(
    state: &AppState,
    creds: &Credentials,
    song_id: &str,
    data: Vec<u8>,
) -> ApiResult<SyncJob> {
    let song = library::song(state, creds, song_id).await?;
    let raw = library::raw_path(&song);
    let rel = library::relative_path(state.nd.music_root(), &raw)?;
    let (library_dir, art_dir, cache_dir) =
        (state.cfg.library_dir.clone(), state.cfg.artwork_dir.clone(), state.cfg.cover_cache_dir.clone());
    let db = state.db.clone();
    let key = format!("mf-{song_id}");
    tokio::task::spawn_blocking(move || -> ApiResult<SyncJob> {
        let (path, shown) = library::file_of(&library_dir, &rel, &raw)?;
        let art = art_write::put(&art_dir, &data, true)?;
        let conn = db.connect()?;
        let reg = Registry::new(&conn);
        let siblings = library::siblings(&library_dir, &reg, &shown, &path)?;
        reg.attach(&shown, &art, &siblings, true)?;
        art_write::forget_covers(&cache_dir, &key);
        Ok(SyncJob { path, rel: shown, changes: Map::new() })
    })
    .await?
}

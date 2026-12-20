//! Публичные неизменяемые обложки по отпечатку.
use crate::{
    error::{ApiError, ApiResult},
    nd::Credentials,
    proxy,
    state::AppState,
};
use axum::{
    extract::{Path, Query, Request, State},
    http::{header, HeaderValue},
    response::{IntoResponse, Response},
    routing::get,
    Router,
};
use serde::Deserialize;
use tower::ServiceExt;

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/art/{art}/{size}", get(file).fallback(proxy::proxy))
        .route("/api/covers/{cover_id}", get(cover).fallback(proxy::proxy))
        .route(
            "/api/artists/{artist_id}/cover",
            get(artist_cover).fallback(proxy::proxy),
        )
}

#[derive(Deserialize)]
struct CoverQuery {
    size: Option<i64>,
}

async fn cover(
    State(state): State<AppState>,
    creds: Credentials,
    Path(cover_id): Path<String>,
    Query(query): Query<CoverQuery>,
    request: Request,
) -> ApiResult<Response> {
    let size = query.size.unwrap_or(512);
    if !(32..=4096).contains(&size) {
        return Err(ApiError::Unprocessable(
            "недопустимый размер обложки".into(),
        ));
    }
    let (path, mime) = cover_path(&state, &creds, cover_id, size as u32).await?;
    serve_cover(path, mime, request).await
}

async fn cover_path(
    state: &AppState,
    creds: &Credentials,
    cover_id: String,
    size: u32,
) -> ApiResult<(std::path::PathBuf, &'static str)> {
    let art = if crate::artwork::is_art_id(&cover_id) {
        Some(cover_id.clone())
    } else {
        legacy_id(state, creds, &cover_id).await
    };
    let (path, mime) = if let Some(art) = art {
        let root = state.cfg.artwork_dir.clone();
        let found = tokio::task::spawn_blocking(move || {
            crate::artwork::image_file(&root, &art, size)
        })
        .await?
        .map_err(|e| ApiError::Internal(format!("обложка: {e}")))?;
        found.ok_or_else(|| ApiError::NotFound("нет обложки".into()))?
    } else {
        let root = state.cfg.cover_cache_dir.clone();
        let dir = crate::artwork::cover_cache_dir(&root, &cover_id);
        let step = [96u32, 192, 320, 512, 768, 1024, 1536]
            .into_iter()
            .find(|s| *s >= size)
            .unwrap_or(1536);
        let cached = tokio::fs::try_exists(dir.join("original"))
            .await
            .unwrap_or(false)
            || tokio::fs::try_exists(dir.join(format!("{step}.webp")))
                .await
                .unwrap_or(false);
        let data = if cached {
            None
        } else {
            Some(
                state
                    .nd
                    .cover_original(creds, &cover_id)
                    .await
                    .map_err(|e| ApiError::NotFound(format!("нет обложки: {e}")))?,
            )
        };
        tokio::task::spawn_blocking(move || {
            crate::artwork::nav_cover_file(&root, &cover_id, size, data)
        })
        .await?
        .map_err(|e| ApiError::Internal(format!("обложка: {e}")))?
    };
    Ok((path, mime))
}

async fn serve_cover(
    path: std::path::PathBuf,
    mime: &'static str,
    request: Request,
) -> ApiResult<Response> {
    let mut response = tower_http::services::ServeFile::new(path)
        .oneshot(request)
        .await
        .unwrap_or_else(|e| match e {})
        .into_response();
    response
        .headers_mut()
        .insert(header::CONTENT_TYPE, HeaderValue::from_static(mime));
    response.headers_mut().insert(
        header::CACHE_CONTROL,
        HeaderValue::from_static("private, max-age=2592000"),
    );
    Ok(response)
}

async fn artist_cover(
    State(state): State<AppState>,
    creds: Credentials,
    Path(artist_id): Path<String>,
    Query(query): Query<CoverQuery>,
    request: Request,
) -> ApiResult<Response> {
    use rusqlite::OptionalExtension;
    use sha1::{Digest, Sha1};
    let size = query.size.unwrap_or(320);
    if !(32..=4096).contains(&size) {
        return Err(ApiError::Unprocessable(
            "недопустимый размер обложки".into(),
        ));
    }
    let body = state
        .nd
        .call(&creds, "getArtist", &[("id", artist_id.clone())])
        .await
        .map_err(|e| ApiError::NotFound(format!("нет обложки: {e}")))?;
    let artist = body
        .get("artist")
        .ok_or_else(|| ApiError::Internal("Navidrome не вернул исполнителя".into()))?;
    let name = artist
        .get("name")
        .and_then(serde_json::Value::as_str)
        .unwrap_or("")
        .to_owned();
    let key = super::media::norm_key(&name);
    let lookup = key.clone();
    let photo = state.db.call(move |conn| conn.query_row("SELECT file,updated_at FROM media WHERE owner_type='artist' AND owner_key=? AND kind='photo'", [lookup], |r| Ok((r.get::<_,String>(0)?,r.get::<_,i64>(1)?))).optional()).await?;
    if let Some((path, stamp)) = photo {
        let path = state.cfg.media_dir().join(path);
        if tokio::fs::try_exists(&path).await.unwrap_or(false) {
            let digest = format!("{:x}", Sha1::digest(key.as_bytes()));
            let id = format!("photo-{}-{stamp}", &digest[..16]);
            let data = tokio::fs::read(path)
                .await
                .map_err(|e| ApiError::Internal(e.to_string()))?;
            let root = state.cfg.cover_cache_dir.clone();
            let (path, mime) = tokio::task::spawn_blocking(move || {
                crate::artwork::nav_cover_file(&root, &id, size as u32, Some(data))
            })
            .await?
            .map_err(|e| ApiError::Internal(e.to_string()))?;
            return serve_cover(path, mime, request).await;
        }
    }
    // Обложка альбома больше не подставляется автоматически вместо фото исполнителя:
    // фото исполнителя задаётся только вручную пользователем.
    Err(ApiError::NotFound("у исполнителя нет фото".into()))
}

async fn legacy_id(state: &AppState, creds: &Credentials, id: &str) -> Option<String> {
    let (album, id) = if let Some(id) = id.strip_prefix("mf-") {
        (false, id)
    } else {
        let id = id.strip_prefix("al-")?;
        (true, id)
    };
    let id = id.split('_').next()?;
    let reply = state
        .nd
        .call(
            creds,
            if album { "getAlbum" } else { "getSong" },
            &[("id", id.to_owned())],
        )
        .await
        .ok()?;
    let song = if album {
        let mut songs = reply.get("album")?.get("song")?.as_array()?.clone();
        songs.sort_by_key(|s| {
            (
                s.get("discNumber")
                    .and_then(serde_json::Value::as_i64)
                    .unwrap_or(0),
                s.get("track")
                    .and_then(serde_json::Value::as_i64)
                    .unwrap_or(0),
            )
        });
        songs.into_iter().next()?
    } else {
        reply.get("song")?.clone()
    };
    let raw = song.get("path")?.as_str()?;
    if raw.is_empty() {
        return None;
    }
    let prefix = format!("{}/", state.nd.music_root());
    let relative = raw
        .strip_prefix(&prefix)
        .unwrap_or(raw)
        .trim_start_matches('/');
    if std::path::Path::new(relative)
        .components()
        .any(|c| matches!(c, std::path::Component::ParentDir))
    {
        return None;
    }
    let relative = relative.to_owned();
    state
        .db
        .call(move |conn| crate::artwork::legacy_art(conn, &relative, album))
        .await
        .ok()
        .flatten()
}

async fn file(
    State(state): State<AppState>,
    Path((art, size)): Path<(String, i64)>,
    request: Request,
) -> ApiResult<Response> {
    let root = state.cfg.artwork_dir.clone();
    let found = tokio::task::spawn_blocking(move || {
        crate::artwork::image_file(&root, &art, size.clamp(32, 4096) as u32)
    })
    .await?
    .map_err(|e| ApiError::Internal(format!("обложка: {e}")))?;
    let (path, mime) = found.ok_or_else(|| ApiError::NotFound("нет обложки".into()))?;
    let mut response = tower_http::services::ServeFile::new(path)
        .oneshot(request)
        .await
        .unwrap_or_else(|e| match e {})
        .into_response();
    response
        .headers_mut()
        .insert(header::CONTENT_TYPE, HeaderValue::from_static(mime));
    response.headers_mut().insert(
        header::CACHE_CONTROL,
        HeaderValue::from_static("public, max-age=31536000, immutable"),
    );
    Ok(response)
}

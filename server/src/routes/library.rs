//! Операции с библиотекой Navidrome.
use crate::{
    error::{ApiError, ApiJson, ApiResult},
    nd::{Credentials, NdError},
    state::AppState,
};
use axum::{
    body::Body,
    extract::{Path, Query, State},
    http::{header, Response},
    routing::{get, post},
    Json, Router,
};
use serde::Deserialize;
use serde_json::{json, Value};

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/library/version", get(version))
        .route("/api/library/rescan", post(rescan))
        .route("/api/library/disk", get(disk))
        .route("/api/favorites/import-album", post(import_favorites))
        .route("/api/library/snapshot/{version}/{name}", get(snapshot_file))
}

/// Какая версия списка на сервере. Клиент качает части, только если у него другая.
async fn version(State(state): State<AppState>, creds: Credentials) -> ApiResult<Json<Value>> {
    Ok(Json(crate::snapshot::check(&state, &creds).await?))
}

#[derive(Deserialize)]
struct FavoriteAlbum {
    album_id: String,
}

async fn import_favorites(
    State(state): State<AppState>,
    creds: Credentials,
    ApiJson(body): ApiJson<FavoriteAlbum>,
) -> ApiResult<Json<Value>> {
    let album = state
        .nd
        .call(&creds, "getAlbum", &[("id", body.album_id)])
        .await?;
    let songs = album
        .get("album")
        .ok_or_else(|| ApiError::Internal("Navidrome не вернул альбом".into()))?
        .get("song")
        .and_then(Value::as_array)
        .cloned()
        .unwrap_or_default();
    let ids = songs
        .iter()
        .map(|song| {
            song.get("id")
                .and_then(Value::as_str)
                .map(str::to_owned)
                .ok_or_else(|| ApiError::Internal("Navidrome не вернул id трека".into()))
        })
        .collect::<ApiResult<Vec<_>>>()?;
    for batch in ids.chunks(100) {
        let params: Vec<_> = batch.iter().map(|id| ("id", id.clone())).collect();
        state.nd.call(&creds, "star", &params).await?;
    }
    Ok(Json(json!({"starred": ids.len()})))
}

async fn disk(State(state): State<AppState>, _creds: Credentials) -> ApiResult<Json<Value>> {
    let path = state.cfg.library_dir.clone();
    let stat = tokio::task::spawn_blocking(move || rustix::fs::statvfs(path))
        .await?
        .map_err(|e| ApiError::Internal(format!("сведения о диске: {e}")))?;
    Ok(Json(
        json!({"total": stat.f_blocks * stat.f_frsize, "free": stat.f_bavail * stat.f_frsize}),
    ))
}

async fn snapshot_file(
    State(state): State<AppState>,
    creds: Credentials,
    Path((version, name)): Path<(String, String)>,
) -> ApiResult<Response<Body>> {
    let _ = creds;
    let valid_version = !version.is_empty() && version.chars().all(char::is_alphanumeric);
    let stripped: String = name.chars().filter(|c| *c != '-' && *c != '.').collect();
    if !valid_version || stripped.is_empty() || !stripped.chars().all(char::is_alphanumeric) {
        return Err(ApiError::NotFound("такой версии списка уже нет".into()));
    }
    let path = state.cfg.data_dir.join("snapshot").join(version).join(name);
    let file = tokio::fs::File::open(path)
        .await
        .map_err(|_| ApiError::NotFound("такой версии списка уже нет".into()))?;
    if !file.metadata().await.map(|m| m.is_file()).unwrap_or(false) {
        return Err(ApiError::NotFound("такой версии списка уже нет".into()));
    }
    Response::builder()
        .header(header::CONTENT_TYPE, "application/json")
        .header(header::CONTENT_ENCODING, "gzip")
        .header(header::CACHE_CONTROL, "private, max-age=604800, immutable")
        .body(Body::from_stream(tokio_util::io::ReaderStream::new(file)))
        .map_err(|e| ApiError::Internal(e.to_string()))
}

#[derive(Deserialize)]
struct ScanQuery {
    #[serde(default)]
    full: bool,
}

async fn rescan(
    State(state): State<AppState>,
    creds: Credentials,
    Query(query): Query<ScanQuery>,
) -> ApiResult<Json<Value>> {
    let params = if query.full {
        vec![("fullScan", "true".to_owned())]
    } else {
        vec![]
    };
    match state.nd.call(&creds, "startScan", &params).await {
        Ok(_) => {
            // кнопка пересканирования заодно освежает хранилище метаданных в фоне
            // и дозаписывает в файлы правки, которые ещё не дошли до файлов
            let (db, root, artwork_dir) =
                (state.db.clone(), state.cfg.library_dir.clone(), state.cfg.artwork_dir.clone());
            tokio::spawn(async move {
                let scanned = tokio::task::spawn_blocking({
                    let (db, root) = (db.clone(), root.clone());
                    move || crate::exttags::scan_library(&db, &root)
                })
                .await;
                match scanned {
                    Ok(Ok((ok, err))) => tracing::info!("сканирование метаданных: {ok} файлов, ошибок {err}"),
                    Ok(Err(e)) => tracing::warn!("сканирование метаданных: {e}"),
                    Err(e) => tracing::warn!("сканирование метаданных: {e}"),
                }
                let synced = tokio::task::spawn_blocking(move || {
                    crate::exttags::reconcile_pending(&db, &artwork_dir, &root)
                })
                .await;
                if let Ok((ok, err)) = synced {
                    if ok + err > 0 {
                        tracing::info!("фоновая запись метаданных в файлы: {ok} файлов, ошибок {err}");
                    }
                }
            });
            Ok(Json(json!({"ok": true})))
        }
        Err(NdError::Api { message, .. }) => Err(ApiError::Conflict(message)),
        Err(e) => Err(e.into()),
    }
}

//! Загрузка своих файлов: одним запросом и по частям с предварительным списком.
//! Порт маршрутов из `app.py` (MIT).

use axum::{
    extract::{DefaultBodyLimit, Multipart, Path, Query, Request, State},
    routing::{get, post},
    Json, Router,
};
use futures_core::Stream as _;
use serde::Deserialize;
use serde_json::{json, Value};
use tokio::io::AsyncWriteExt as _;

use crate::{
    artists::Splitter,
    error::{ApiError, ApiJson, ApiResult},
    import::ImportCtx,
    nd::Credentials,
    state::AppState,
    uploads::{self, UploadError},
    util::random_hex,
};

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/upload", post(upload_one))
        .route("/api/uploads", post(create))
        .route("/api/uploads/{uid}/files", post(upload_file))
        .route("/api/uploads/{uid}/scan", post(scan))
        .route("/api/uploads/{uid}", get(detail).delete(cancel))
        .route("/api/uploads/{uid}/commit", post(commit))
        .layer(DefaultBodyLimit::max(1 << 30))
}

fn upload_error(e: UploadError) -> ApiError {
    e.into()
}

/// Один запрос со всеми файлами: в папку постановки, затем импорт папки целиком.
async fn upload_one(
    State(state): State<AppState>,
    creds: Credentials,
    mut form: Multipart,
) -> ApiResult<Json<Value>> {
    let stage = state.cfg.upload_dir.join(random_hex(16));
    tokio::fs::create_dir_all(&stage)
        .await
        .map_err(|e| ApiError::Internal(e.to_string()))?;
    while let Some(field) = form
        .next_field()
        .await
        .map_err(|e| ApiError::Unprocessable(e.to_string()))?
    {
        if field.name() != Some("files") {
            continue;
        }
        let filename = field.file_name().unwrap_or("file").to_owned();
        let base = filename
            .replace('\\', "/")
            .rsplit('/')
            .next()
            .filter(|s| !s.is_empty())
            .unwrap_or("file")
            .to_owned();
        let mut file = tokio::fs::File::create(stage.join(&base))
            .await
            .map_err(|e| ApiError::Internal(e.to_string()))?;
        let mut field = field;
        while let Some(chunk) = field
            .chunk()
            .await
            .map_err(|e| ApiError::Unprocessable(e.to_string()))?
        {
            file.write_all(&chunk)
                .await
                .map_err(|e| ApiError::Internal(e.to_string()))?;
        }
    }
    let (db, root, upload_dir, artwork_dir, layout) = (
        state.db.clone(),
        state.cfg.library_dir.clone(),
        state.cfg.upload_dir.clone(),
        state.cfg.artwork_dir.clone(),
        state.cfg.storage_layout.clone(),
    );
    let splitter = Splitter::load(&state.cfg.artist_exceptions, &state.cfg.artist_splits);
    let results = tokio::task::spawn_blocking(move || {
        let ctx = ImportCtx {
            db: &db,
            root: &root,
            upload_dir: &upload_dir,
            artwork_dir: &artwork_dir,
            layout: &layout,
            splitter: &splitter,
        };
        ctx.import_dir(&stage, false, None)
    })
    .await
    .map_err(|e| ApiError::Internal(e.to_string()))?;
    crate::routes::tag_edit::rescan(&state, &creds).await;
    Ok(Json(json!({ "results": results })))
}

async fn create(State(state): State<AppState>, creds: Credentials) -> ApiResult<Json<Value>> {
    Ok(Json(uploads::create(&state, &creds.username).await.map_err(upload_error)?))
}

#[derive(Deserialize)]
struct FileQuery {
    name: String,
}

/// Тело запроса — сам файл: на диск по частям, память не занимается.
async fn upload_file(
    State(state): State<AppState>,
    creds: Credentials,
    Path(uid): Path<String>,
    Query(query): Query<FileQuery>,
    request: Request,
) -> ApiResult<Json<Value>> {
    let path = uploads::file_path(&state, &creds.username, &uid, &query.name)
        .await
        .map_err(upload_error)?;
    let mut file = tokio::fs::File::create(&path)
        .await
        .map_err(|e| ApiError::Internal(e.to_string()))?;
    let mut stream = request.into_body().into_data_stream();
    let mut buffer: Vec<u8> = Vec::new();
    let mut disconnected = false;
    loop {
        let next = std::future::poll_fn(|cx| std::pin::Pin::new(&mut stream).poll_next(cx)).await;
        match next {
            Some(Ok(chunk)) => {
                buffer.extend_from_slice(&chunk);
                if buffer.len() >= (1 << 20) {
                    if file.write_all(&buffer).await.is_err() {
                        disconnected = true;
                        break;
                    }
                    buffer.clear();
                }
            }
            Some(Err(_)) => {
                disconnected = true;
                break;
            }
            None => break,
        }
    }
    if !buffer.is_empty() && !disconnected {
        let _ = file.write_all(&buffer).await;
    }
    drop(file);
    if disconnected {
        let _ = tokio::fs::remove_file(&path).await;
        return Err(ApiError::BadRequest("передача оборвалась".into()));
    }
    Ok(Json(json!({ "ok": true })))
}

async fn scan(
    State(state): State<AppState>,
    creds: Credentials,
    Path(uid): Path<String>,
) -> ApiResult<Json<Value>> {
    uploads::scan(&state, &creds.username, &uid).await.map_err(upload_error)?;
    Ok(Json(json!({ "ok": true })))
}

async fn detail(
    State(state): State<AppState>,
    creds: Credentials,
    Path(uid): Path<String>,
) -> ApiResult<Json<Value>> {
    Ok(Json(uploads::detail(&state, &creds.username, &uid).map_err(upload_error)?))
}

#[derive(Deserialize)]
struct CommitIn {
    #[serde(default)]
    compress: bool,
}

async fn commit(
    State(state): State<AppState>,
    creds: Credentials,
    Path(uid): Path<String>,
    ApiJson(body): ApiJson<CommitIn>,
) -> ApiResult<Json<Value>> {
    uploads::commit(&state, &creds.username, &uid, body.compress)
        .await
        .map_err(upload_error)?;
    Ok(Json(json!({ "ok": true })))
}

async fn cancel(
    State(state): State<AppState>,
    creds: Credentials,
    Path(uid): Path<String>,
) -> ApiResult<Json<Value>> {
    uploads::cancel(&state, &creds.username, &uid).await.map_err(upload_error)?;
    Ok(Json(json!({ "ok": true })))
}

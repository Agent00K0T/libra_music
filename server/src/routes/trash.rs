//! Управление корзиной удалённых файлов.
use crate::{
    error::{ApiError, ApiResult},
    nd::Credentials,
    proxy,
    state::AppState,
};
use axum::{
    extract::{Path, State},
    routing::{delete, post},
    Json, Router,
};
use rusqlite::params;
use serde_json::{json, Value};

pub fn router() -> Router<AppState> {
    Router::new()
        .route(
            "/api/trash",
            delete(erase_all).get(list).fallback(proxy::proxy),
        )
        .route(
            "/api/trash/{group}",
            delete(erase_group).fallback(proxy::proxy),
        )
        .route(
            "/api/trash/{group}/restore",
            post(restore).fallback(proxy::proxy),
        )
}

fn safe_relative(value: &str) -> ApiResult<&std::path::Path> {
    let path = std::path::Path::new(value);
    if path.as_os_str().is_empty()
        || path
            .components()
            .any(|c| !matches!(c, std::path::Component::Normal(_)))
    {
        return Err(ApiError::Internal("небезопасный путь в корзине".into()));
    }
    Ok(path)
}

async fn restore(
    State(state): State<AppState>,
    creds: Credentials,
    Path(group): Path<String>,
) -> ApiResult<Json<Value>> {
    let db = state.db.clone();
    let root = state.cfg.trash_dir.clone();
    let library = state.cfg.library_dir.clone();
    let username = creds.username.clone();
    let count = tokio::task::spawn_blocking(move || -> ApiResult<Option<usize>> {
        let mut conn = db.connect()?;
        let mut stmt = conn.prepare("SELECT id,stored,rel_path,info FROM trash WHERE username=? AND group_id=? ORDER BY deleted_at DESC")?;
        let rows = stmt.query_map(params![username,group], |r| Ok((r.get::<_,String>(0)?,r.get::<_,String>(1)?,r.get::<_,String>(2)?,r.get::<_,String>(3)?)))?.collect::<rusqlite::Result<Vec<_>>>()?;
        drop(stmt);
        if rows.is_empty() { return Ok(None); }
        let mut count = 0;
        for (id,stored,rel,info) in rows {
            let source = root.join(safe_relative(&stored)?);
            let original = library.join(safe_relative(&rel)?);
            let tx = conn.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
            if source.exists() {
                let info: Value = serde_json::from_str(&info).map_err(|e| ApiError::Internal(e.to_string()))?;
                let parent = original.parent().ok_or_else(|| ApiError::Internal("нет папки назначения".into()))?;
                std::fs::create_dir_all(parent).map_err(|e| ApiError::Internal(e.to_string()))?;
                let stem = original.file_stem().unwrap_or_default().to_string_lossy();
                let ext = original.extension().map(|s| format!(".{}",s.to_string_lossy())).unwrap_or_default();
                let mut n = 1u32;
                let (dest,mut output) = loop {
                    let dest = if n == 1 { original.clone() } else { parent.join(format!("{stem} ({n}){ext}")) };
                    match std::fs::OpenOptions::new().write(true).create_new(true).open(&dest) {
                        Ok(file) => break (dest,file),
                        Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => { n += 1; },
                        Err(e) => return Err(ApiError::Internal(e.to_string())),
                    }
                };
                let moved = (|| -> ApiResult<()> {
                    let mut input = std::fs::File::open(&source).map_err(|e| ApiError::Internal(e.to_string()))?;
                    let metadata = input.metadata().map_err(|e| ApiError::Internal(e.to_string()))?;
                    std::io::copy(&mut input, &mut output).map_err(|e| ApiError::Internal(e.to_string()))?;
                    output.set_permissions(metadata.permissions()).map_err(|e| ApiError::Internal(e.to_string()))?;
                    if let Ok(modified) = metadata.modified() {
                        output.set_times(std::fs::FileTimes::new().set_modified(modified)).map_err(|e| ApiError::Internal(e.to_string()))?;
                    }
                    drop(output);
                    if let Some(track) = info.get("track").and_then(|v| v.get("id")).and_then(Value::as_str).filter(|s| !s.is_empty()) {
                        tx.execute("DELETE FROM unavailable_tracks WHERE track_id=?", [track])?;
                    }
                    tx.execute("DELETE FROM trash WHERE id=?", [&id])?;
                    tx.commit()?;
                    Ok(())
                })();
                if let Err(e) = moved { let _ = std::fs::remove_file(dest); return Err(e); }
                std::fs::remove_file(&source).map_err(|e| ApiError::Internal(e.to_string()))?;
                if !info.get("extra").and_then(Value::as_bool).unwrap_or(false) { count += 1; }
                if let Some(parent) = source.parent().filter(|p| *p != root) { let _ = std::fs::remove_dir(parent); }
            } else {
                tx.execute("DELETE FROM trash WHERE id=?", [&id])?;
                tx.commit()?;
            }
        }
        Ok(Some(count))
    }).await??;
    let count = count.ok_or_else(|| ApiError::NotFound("уже удалено совсем".into()))?;
    if let Err(e) = state.nd.call(&creds, "startScan", &[]).await {
        tracing::warn!("startScan: {e}");
    }
    Ok(Json(json!({"restored":count})))
}

async fn list(State(state): State<AppState>, creds: Credentials) -> ApiResult<Json<Value>> {
    let root = state.cfg.trash_dir.clone();
    let rows = tokio::task::spawn_blocking(move || -> ApiResult<Vec<(String, String, i64, i64, i64)>> {
        let conn = state.db.connect()?;
        let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_err(|e| ApiError::Internal(e.to_string()))?.as_millis() as i64;
        let mut stmt = conn.prepare("SELECT id,stored FROM trash WHERE expires_at<=?")?;
        let expired = stmt.query_map([now], |r| Ok((r.get::<_,String>(0)?,r.get::<_,String>(1)?)))?.collect::<rusqlite::Result<Vec<_>>>()?;
        drop(stmt);
        for (id, stored) in expired {
            let rel = std::path::Path::new(&stored);
            if rel.components().any(|c| !matches!(c, std::path::Component::Normal(_))) { return Err(ApiError::Internal("небезопасный путь в корзине".into())); }
            let path = root.join(rel);
            match std::fs::remove_file(&path) {
                Ok(()) => (), Err(e) if e.kind() == std::io::ErrorKind::NotFound => (),
                Err(e) => return Err(ApiError::Internal(format!("очистка корзины: {e}"))),
            }
            conn.execute("DELETE FROM trash WHERE id=?", [id])?;
            if let Some(parent) = path.parent().filter(|p| *p != root) { let _ = std::fs::remove_dir(parent); }
        }
        let mut stmt = conn.prepare("SELECT group_id,info,size,deleted_at,expires_at FROM trash WHERE username=? ORDER BY deleted_at DESC")?;
        let rows = stmt.query_map([creds.username], |r| Ok((r.get(0)?,r.get(1)?,r.get(2)?,r.get(3)?,r.get(4)?)))?.collect::<rusqlite::Result<Vec<_>>>()?;
        Ok(rows)
    }).await??;
    let mut groups = serde_json::Map::new();
    for (id, info, size, deleted_at, expires_at) in rows {
        let info: Value =
            serde_json::from_str(&info).map_err(|e| ApiError::Internal(e.to_string()))?;
        let group = groups.entry(id.clone()).or_insert_with(|| json!({"id":id,"kind":info.get("kind").unwrap_or(&json!("track")),"title":info.get("title").unwrap_or(&json!("")),"artist":info.get("artist").unwrap_or(&json!("")),"cover":info.get("cover").unwrap_or(&json!("")),"tracks":0,"size":0,"deleted_at":deleted_at,"expires_at":expires_at}));
        group["size"] = json!(group["size"].as_i64().unwrap_or(0) + size);
        if !info.get("extra").and_then(Value::as_bool).unwrap_or(false) {
            group["tracks"] = json!(group["tracks"].as_i64().unwrap_or(0) + 1);
        }
    }
    Ok(Json(json!(groups.into_values().collect::<Vec<_>>())))
}

async fn erase_all(State(state): State<AppState>, creds: Credentials) -> ApiResult<Json<Value>> {
    erase(state, creds.username, None).await
}

async fn erase_group(
    State(state): State<AppState>,
    creds: Credentials,
    Path(group): Path<String>,
) -> ApiResult<Json<Value>> {
    erase(state, creds.username, Some(group)).await
}

async fn erase(state: AppState, username: String, group: Option<String>) -> ApiResult<Json<Value>> {
    let root = state.cfg.trash_dir.clone();
    let count = tokio::task::spawn_blocking(move || -> ApiResult<usize> {
        let conn = state.db.connect()?;
        let mut stmt = conn.prepare("SELECT id, stored FROM trash WHERE username=? AND (? IS NULL OR group_id=?) ORDER BY deleted_at DESC")?;
        let rows = stmt.query_map(params![username,group,group], |r| Ok((r.get::<_,String>(0)?,r.get::<_,String>(1)?)))?.collect::<rusqlite::Result<Vec<_>>>()?;
        drop(stmt);
        for (id, stored) in &rows {
            let rel = std::path::Path::new(stored);
            if rel.components().any(|c| !matches!(c, std::path::Component::Normal(_))) {
                return Err(ApiError::Internal("небезопасный путь в корзине".into()));
            }
            let path = root.join(rel);
            match std::fs::remove_file(&path) {
                Ok(()) => (),
                Err(e) if e.kind() == std::io::ErrorKind::NotFound => (),
                Err(e) => return Err(ApiError::Internal(format!("удаление из корзины: {e}"))),
            }
            conn.execute("DELETE FROM trash WHERE id=?", [id])?;
            if let Some(parent) = path.parent().filter(|p| *p != root) { let _ = std::fs::remove_dir(parent); }
        }
        Ok(rows.len())
    }).await??;
    Ok(Json(json!({"erased":count})))
}

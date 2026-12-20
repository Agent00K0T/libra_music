//! Синхронизация настроек между устройствами пользователя.

use axum::{
    extract::{Path, State},
    routing::get,
    Json, Router,
};
use rusqlite::params;
use serde_json::{json, Map, Value};
use std::time::{SystemTime, UNIX_EPOCH};

use crate::{
    error::{ApiError, ApiJson, ApiResult},
    nd::Credentials,
    state::AppState,
};

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/settings", get(all))
        .route("/api/settings/{key}", axum::routing::put(put))
}

async fn all(State(state): State<AppState>, creds: Credentials) -> ApiResult<Json<Value>> {
    let rows = state
        .db
        .call(move |conn| {
            let mut stmt =
                conn.prepare("SELECT key, value FROM user_settings WHERE username=?1")?;
            let rows = stmt.query_map([creds.username], |row| {
                Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
            })?;
            rows.collect::<rusqlite::Result<Vec<_>>>()
        })
        .await?;
    let mut result = Map::new();
    for (key, value) in rows {
        let value = serde_json::from_str(&value)
            .map_err(|e| ApiError::Internal(format!("неверный JSON настройки: {e}")))?;
        result.insert(key, value);
    }
    Ok(Json(Value::Object(result)))
}

async fn put(
    State(state): State<AppState>,
    Path(key): Path<String>,
    creds: Credentials,
    ApiJson(value): ApiJson<Value>,
) -> ApiResult<Json<Value>> {
    if key.chars().count() > 100 {
        return Err(ApiError::BadRequest("длинный ключ".into()));
    }
    if value.is_null() {
        return Err(ApiError::Unprocessable("значение обязательно".into()));
    }
    let value = serde_json::to_string(&value).map_err(|e| ApiError::Internal(e.to_string()))?;
    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_err(|e| ApiError::Internal(e.to_string()))?
        .as_millis() as i64;
    state.db.call(move |conn| {
        conn.execute("INSERT INTO user_settings(username, key, value, updated_at) VALUES (?1,?2,?3,?4) ON CONFLICT(username, key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at", params![creds.username, key, value, now])?;
        Ok(())
    }).await?;
    Ok(Json(json!({"ok": true})))
}

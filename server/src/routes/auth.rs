//! /api/auth/*: вход через Navidrome, выход, «кто я».
//! Сессии лежат в той же таблице `sessions`, что и у Python-сервера, так что токен,
//! выданный здесь, действует и на старых маршрутах, и наоборот.

use axum::{
    extract::State,
    http::{header, HeaderMap},
    routing::{get, post},
    Json, Router,
};
use rusqlite::params;
use serde::Deserialize;
use serde_json::{json, Value};

use crate::{
    error::{ApiError, ApiJson, ApiResult},
    nd::Credentials,
    session::strip_bearer,
    state::AppState,
    util::{now_secs, token_urlsafe},
};

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/auth/login", post(login))
        .route("/api/auth/logout", post(logout))
        .route("/api/auth/me", get(me))
}

#[derive(Deserialize)]
struct LoginIn {
    username: String,
    password: String,
    #[serde(default)]
    device: String,
}

async fn login(State(st): State<AppState>, ApiJson(body): ApiJson<LoginIn>) -> ApiResult<Json<Value>> {
    let creds = Credentials::from_password(&body.username, &body.password);
    if !st.nd.ping(&creds).await? {
        return Err(ApiError::Unauthorized("неверный логин или пароль".into()));
    }

    let token = token_urlsafe(32);
    let now = now_secs();
    let expires_at = now + st.cfg.session_days * 86_400;
    let device: String = body.device.chars().take(100).collect();

    let (t, user, salt, nd_token) = (token.clone(), body.username.clone(), creds.salt.clone(), creds.token.clone());
    st.db
        .call(move |c| {
            c.execute(
                "INSERT INTO sessions(token, username, created_at, expires_at, device, nd_salt, nd_token) \
                 VALUES (?1,?2,?3,?4,?5,?6,?7)",
                params![t, user, now, expires_at, device, salt, nd_token],
            )
            .map(|_| ())
        })
        .await?;

    // клиенту отдаём и учётку Subsonic (соль+токен), чтобы стримить из Navidrome без пароля
    Ok(Json(json!({
        "token": token,
        "username": body.username,
        "subsonic": { "u": creds.username, "s": creds.salt, "t": creds.token },
    })))
}

async fn logout(State(st): State<AppState>, headers: HeaderMap) -> ApiResult<Json<Value>> {
    let token = headers
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .and_then(strip_bearer);
    if let Some(token) = token {
        st.db
            .call(move |c| c.execute("DELETE FROM sessions WHERE token=?1", params![token]).map(|_| ()))
            .await?;
    }
    Ok(Json(json!({ "ok": true })))
}

async fn me(creds: Credentials) -> Json<Value> {
    Json(json!({ "username": creds.username }))
}

//! Маршруты загрузок по ссылкам и подписок (порт из `app.py`).
//! Выключенный загрузчик: список отдаёт пусто и `link_downloads: false`, действия — 503,
//! как в Python без подключённого обработчика.

use axum::{
    extract::{Path, Query, State},
    routing::{delete, get, patch, post},
    Json, Router,
};
use serde::Deserialize;
use serde_json::{json, Map, Value};

use crate::{
    downloads::{self, ReportError},
    error::{ApiError, ApiJson, ApiResult},
    nd::Credentials,
    state::AppState,
    tags::scalar_string,
};

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/downloads", get(list).post(add))
        .route("/api/downloads/finished", delete(clear_finished))
        .route("/api/internal/downloads/{job}", post(report))
        .route("/api/subscriptions", post(subscribe))
        .route("/api/subscriptions/poll", post(poll))
        .route("/api/subscriptions/{sid}", patch(edit_subscription).delete(remove_subscription))
}

const NOT_CONFIGURED: &str = "Скачивание по ссылкам не настроено на сервере";

fn require(state: &AppState) -> ApiResult<()> {
    if state.downloads.is_none() {
        return Err(ApiError::Unavailable(NOT_CONFIGURED.into()));
    }
    Ok(())
}

#[derive(Deserialize, Default)]
struct ListQuery {
    since: Option<i64>,
}

async fn list(
    State(state): State<AppState>,
    creds: Credentials,
    Query(query): Query<ListQuery>,
) -> ApiResult<Json<Value>> {
    let version = match query.since {
        Some(since) => state.activity.wait(since, 50.0).await,
        None => state.activity.wait(-1, 0.0).await,
    };
    let enabled = state.downloads.is_some();
    let (jobs, counts, subs) = if enabled {
        (
            downloads::jobs(&state, &creds.username).await.unwrap_or_default(),
            downloads::job_counts(&state, &creds.username).await.unwrap_or_default(),
            downloads::subscriptions_list(&state, &creds.username).await.unwrap_or_default(),
        )
    } else {
        (Vec::new(), Map::new(), Vec::new())
    };
    Ok(Json(json!({
        "version": version,
        "jobs": jobs,
        "job_counts": counts,
        "subscriptions": subs,
        "link_downloads": enabled,
        "uploads": crate::uploads::summaries(&state, &creds.username),
    })))
}

#[derive(Deserialize)]
struct LinkIn {
    url: String,
}

async fn add(
    State(state): State<AppState>,
    creds: Credentials,
    ApiJson(body): ApiJson<LinkIn>,
) -> ApiResult<Json<Value>> {
    require(&state)?;
    let url = downloads::check_url(&body.url)?;
    Ok(Json(downloads::enqueue(&state, &creds.username, &url, "", "").await?))
}

async fn clear_finished(State(state): State<AppState>, creds: Credentials) -> ApiResult<Json<Value>> {
    if state.downloads.is_some() {
        downloads::clear_finished(&state, &creds.username).await?;
    }
    crate::uploads::clear_finished(&state, &creds.username);
    Ok(Json(json!({ "ok": true })))
}

async fn report(
    State(state): State<AppState>,
    Path(job): Path<String>,
    ApiJson(body): ApiJson<Value>,
) -> ApiResult<Json<Value>> {
    require(&state)?;
    let token = body
        .get("token")
        .map(|v| if v.is_null() { "None".to_string() } else { scalar_string(v) })
        .unwrap_or_default();
    match downloads::report(&state, &job, &token, &body).await {
        Ok(()) => Ok(Json(json!({ "ok": true }))),
        Err(ReportError::BadToken) => Err(ApiError::Forbidden("неверный токен задания".into())),
        Err(ReportError::Api(e)) => Err(e),
    }
}

#[derive(Deserialize)]
struct SubscriptionIn {
    url: String,
    #[serde(default)]
    backfill: bool,
    #[serde(default)]
    artist_id: String,
    #[serde(default)]
    title: String,
}

async fn subscribe(
    State(state): State<AppState>,
    creds: Credentials,
    ApiJson(body): ApiJson<SubscriptionIn>,
) -> ApiResult<Json<Value>> {
    require(&state)?;
    Ok(Json(
        downloads::subscribe(&state, &creds.username, &body.url, body.backfill, &body.artist_id, &body.title).await?,
    ))
}

async fn edit_subscription(
    State(state): State<AppState>,
    creds: Credentials,
    Path(sid): Path<String>,
    ApiJson(body): ApiJson<SubscriptionIn>,
) -> ApiResult<Json<Value>> {
    require(&state)?;
    match downloads::update_subscription(&state, &creds.username, &sid, &body.url, body.backfill).await {
        Ok(v) => Ok(Json(v)),
        Err(downloads::SubError::NotFound) => Err(ApiError::NotFound("подписка не найдена".into())),
        Err(downloads::SubError::Api(e)) => Err(e),
    }
}

async fn remove_subscription(
    State(state): State<AppState>,
    creds: Credentials,
    Path(sid): Path<String>,
) -> ApiResult<Json<Value>> {
    require(&state)?;
    downloads::unsubscribe(&state, &creds.username, &sid).await?;
    Ok(Json(json!({ "ok": true })))
}

#[derive(Deserialize, Default)]
struct PollQuery {
    sid: Option<String>,
}

async fn poll(
    State(state): State<AppState>,
    creds: Credentials,
    Query(query): Query<PollQuery>,
) -> ApiResult<Json<Value>> {
    require(&state)?;
    let polled = downloads::poll(&state, Some(&creds.username), query.sid.as_deref()).await?;
    Ok(Json(json!({ "polled": polled })))
}

//! Полная статистика и компактные данные виджета.
use crate::{
    error::{ApiError, ApiResult},
    nd::Credentials,
    proxy,
    state::AppState,
    stats::{self, Event, Listen},
};
use axum::{
    extract::{Query, State},
    routing::get,
    Json, Router,
};
use serde::Deserialize;
use serde_json::{json, Value};
use std::{
    collections::HashSet,
    time::{SystemTime, UNIX_EPOCH},
};

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/stats", get(full).fallback(proxy::proxy))
        .route("/api/stats/widget", get(widget).fallback(proxy::proxy))
}

#[derive(Deserialize)]
struct StatsQuery {
    period: Option<String>,
    limit: Option<i64>,
}

async fn load(state: &AppState, username: String) -> ApiResult<(Vec<Event>, HashSet<String>)> {
    let (rows,unavailable) = state.db.call(move |conn| {
        let mut stmt = conn.prepare("SELECT track_id,title,album,album_id,album_artist,artists,artist_ids,duration_ms,listened_ms,started_at,ended_at FROM play_events WHERE username=? ORDER BY started_at")?;
        let rows = stmt.query_map([username], |r| Ok((r.get::<_,String>(0)?,r.get::<_,String>(1)?,r.get::<_,String>(2)?,r.get::<_,String>(3)?,r.get::<_,String>(4)?,r.get::<_,String>(5)?,r.get::<_,String>(6)?,r.get::<_,i64>(7)?,r.get::<_,i64>(8)?,r.get::<_,i64>(9)?,r.get::<_,i64>(10)?)))?.collect::<rusqlite::Result<Vec<_>>>()?;
        let mut stmt = conn.prepare("SELECT track_id FROM unavailable_tracks")?;
        let unavailable = stmt.query_map([], |r|r.get::<_,String>(0))?.collect::<rusqlite::Result<HashSet<_>>>()?;
        Ok((rows,unavailable))
    }).await?;
    let mut events = Vec::with_capacity(rows.len());
    for (
        track_id,
        title,
        album,
        album_id,
        album_artist,
        artists,
        artist_ids,
        duration_ms,
        listened_ms,
        started_at,
        ended_at,
    ) in rows
    {
        let artists = serde_json::from_str(&artists)
            .map_err(|e| ApiError::Internal(format!("исполнители: {e}")))?;
        let artist_ids = serde_json::from_str(&artist_ids)
            .map_err(|e| ApiError::Internal(format!("id исполнителей: {e}")))?;
        events.push(Event {
            track_id,
            title,
            album,
            album_id,
            album_artist,
            artists,
            artist_ids,
            listen: Listen {
                duration_ms,
                listened_ms,
                started_at,
                ended_at,
            },
        });
    }
    Ok((events, unavailable))
}

fn now_ms() -> ApiResult<i64> {
    Ok(SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_err(|e| ApiError::Internal(e.to_string()))?
        .as_millis() as i64)
}
fn timezone(state: &AppState) -> ApiResult<chrono_tz::Tz> {
    state
        .cfg
        .timezone
        .parse()
        .map_err(|_| ApiError::Internal("неверный часовой пояс".into()))
}

async fn full(
    State(state): State<AppState>,
    creds: Credentials,
    Query(query): Query<StatsQuery>,
) -> ApiResult<Json<Value>> {
    let period = query.period.as_deref().unwrap_or("week");
    if !["today", "week", "month", "all"].contains(&period) {
        return Err(ApiError::BadRequest(
            "period: today, week, month, all".into(),
        ));
    }
    let tz = timezone(&state)?;
    let (events, unavailable) = load(&state, creds.username).await?;
    let period = period.to_owned();
    let now = now_ms()?;
    let gap = state.cfg.session_gap_min;
    let limit = query.limit.unwrap_or(50);
    let result = tokio::task::spawn_blocking(move || {
        stats::compute(&events, &period, now, tz, gap, limit, &unavailable)
            .map_err(|e| ApiError::Internal(e.into()))
    })
    .await??;
    Ok(Json(result))
}

async fn widget(State(state): State<AppState>, creds: Credentials) -> ApiResult<Json<Value>> {
    let tz = timezone(&state)?;
    let (events, unavailable) = load(&state, creds.username).await?;
    let now = now_ms()?;
    let gap = state.cfg.session_gap_min;
    let result = tokio::task::spawn_blocking(move || -> ApiResult<Value> {
        let mut result = serde_json::Map::new();
        for period in ["today", "week", "month", "all"] {
            let stats = stats::compute(&events,period,now,tz,gap,1,&unavailable).map_err(|e| ApiError::Internal(e.into()))?;
            result.insert(period.into(),json!({"minutes":stats["minutes"],"streak_days":stats["streak_days"],"top_artist":stats["top_artist"].get("name"),"top_artist_id":stats["top_artist"].get("id")}));
        }
        Ok(Value::Object(result))
    }).await??;
    Ok(Json(result))
}

//! События прослушивания и история.
use crate::{
    error::{ApiError, ApiJson, ApiResult},
    nd::Credentials,
    state::AppState,
};
use axum::{
    extract::{Query, State},
    routing::{get, post},
    Json, Router,
};
use rusqlite::params;
use serde::Deserialize;
use serde_json::{json, Value};

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/events", post(record))
        .route("/api/history", get(history))
        .route("/api/stats/frequent", get(frequent))
}

#[derive(Deserialize)]
struct FrequentQuery {
    limit: Option<i64>,
}

async fn frequent(
    State(state): State<AppState>,
    creds: Credentials,
    Query(query): Query<FrequentQuery>,
) -> ApiResult<Json<Value>> {
    let limit = query.limit.unwrap_or(24).clamp(1, 200);
    let rows = state.db.call(move |conn| {
        let mut stmt = conn.prepare("SELECT album_id, count(*) AS plays FROM play_events WHERE username=?1 AND album_id != '' AND duration_ms > 0 AND CAST(listened_ms AS REAL) >= duration_ms * 0.5 AND NOT EXISTS (SELECT 1 FROM unavailable_tracks WHERE track_id=play_events.track_id) GROUP BY album_id ORDER BY plays DESC, max(started_at) DESC, min(started_at) ASC LIMIT ?2")?;
        let rows = stmt.query_map(params![creds.username, limit], |r| Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?)))?;
        rows.collect::<rusqlite::Result<Vec<_>>>()
    }).await?;
    Ok(Json(json!(rows
        .into_iter()
        .map(|(album_id, plays)| json!({"album_id":album_id,"plays":plays}))
        .collect::<Vec<_>>())))
}

#[derive(Deserialize)]
struct Event {
    id: String,
    track_id: String,
    #[serde(default)]
    title: String,
    #[serde(default)]
    album: String,
    #[serde(default)]
    album_id: String,
    #[serde(default)]
    album_artist: String,
    #[serde(default)]
    artists: Vec<String>,
    #[serde(default)]
    artist_ids: Vec<String>,
    duration_ms: i64,
    listened_ms: i64,
    started_at: i64,
    ended_at: i64,
    #[serde(default)]
    device: String,
    #[serde(default)]
    source: String,
    #[serde(default)]
    genre: String,
}

async fn record(
    State(state): State<AppState>,
    creds: Credentials,
    ApiJson(events): ApiJson<Vec<Event>>,
) -> ApiResult<Json<Value>> {
    if events.iter().any(|e| {
        !(8..=64).contains(&e.id.chars().count()) || e.duration_ms < 0 || e.listened_ms < 0
    }) {
        return Err(ApiError::Unprocessable(
            "некорректное событие прослушивания".into(),
        ));
    }
    let added = state.db.call(move |conn| {
        let mut added = 0;
        for e in events.into_iter().take(1000) {
            let listened = e.listened_ms.min(e.ended_at.saturating_sub(e.started_at).max(0).saturating_add(5000));
            let artists = serde_json::to_string(&e.artists).expect("список строк сериализуется");
            let artist_ids = serde_json::to_string(&e.artist_ids).expect("список строк сериализуется");
            let genre: String = e.genre.chars().take(200).collect();
            added += conn.execute("INSERT OR IGNORE INTO play_events(id,username,track_id,title,album,album_id,album_artist,artists,artist_ids,duration_ms,listened_ms,started_at,ended_at,device,source,genre) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", params![e.id,creds.username,e.track_id,e.title,e.album,e.album_id,e.album_artist,artists,artist_ids,e.duration_ms,listened,e.started_at,e.ended_at,e.device,e.source,genre])?;
        }
        Ok(added)
    }).await?;
    Ok(Json(json!({"added": added})))
}

#[derive(Deserialize)]
struct HistoryQuery {
    limit: Option<i64>,
    before: Option<i64>,
}

async fn history(
    State(state): State<AppState>,
    creds: Credentials,
    Query(query): Query<HistoryQuery>,
) -> ApiResult<Json<Value>> {
    let limit = query.limit.unwrap_or(100).clamp(1, 500);
    let before = query.before.filter(|v| *v != 0);
    let rows = state.db.call(move |conn| {
        let mut stmt = conn.prepare("SELECT id,track_id,title,artists,album,album_id,started_at,listened_ms,duration_ms,device,source FROM play_events WHERE username=?1 AND (?2 IS NULL OR started_at<?2) AND NOT EXISTS (SELECT 1 FROM unavailable_tracks WHERE track_id=play_events.track_id) ORDER BY started_at DESC LIMIT ?3")?;
        let rows = stmt.query_map(params![creds.username, before, limit], |r| {
            Ok((r.get::<_,String>(0)?,r.get::<_,String>(1)?,r.get::<_,String>(2)?,r.get::<_,String>(3)?,r.get::<_,String>(4)?,r.get::<_,String>(5)?,r.get::<_,i64>(6)?,r.get::<_,i64>(7)?,r.get::<_,i64>(8)?,r.get::<_,String>(9)?,r.get::<_,String>(10)?))
        })?;
        rows.collect::<rusqlite::Result<Vec<_>>>()
    }).await?;
    let mut result = Vec::with_capacity(rows.len());
    for (
        id,
        track_id,
        title,
        artists,
        album,
        album_id,
        started_at,
        listened_ms,
        duration_ms,
        device,
        source,
    ) in rows
    {
        let artists: Value = serde_json::from_str(&artists)
            .map_err(|e| ApiError::Internal(format!("неверный список исполнителей: {e}")))?;
        result.push(json!({"id":id,"track_id":track_id,"title":title,"artists":artists,"album":album,"album_id":album_id,"started_at":started_at,"listened_ms":listened_ms,"duration_ms":duration_ms,"counted":duration_ms > 0 && (listened_ms as f64) >= (duration_ms as f64)*0.5,"device":device,"source":source}));
    }
    Ok(Json(json!(result)))
}

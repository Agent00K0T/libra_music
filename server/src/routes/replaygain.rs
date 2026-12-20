//! Маршрут данных выравнивания громкости (ReplayGain): `GET /api/replaygain?ids=id1,id2,...`.

use std::collections::HashMap;

use axum::{
    extract::{Query, State},
    routing::get,
    Json, Router,
};
use serde::Deserialize;
use serde_json::Value;

use crate::{
    error::ApiResult,
    nd::Credentials,
    replaygain::{self, GainInfo},
    state::AppState,
};

#[derive(Deserialize)]
struct ReplayGainQuery {
    #[serde(default)]
    ids: String,
}

pub fn router() -> Router<AppState> {
    Router::new().route("/api/replaygain", get(get_replaygain))
}

async fn resolve_song_path(
    state: &AppState,
    creds: &Credentials,
    song_id: &str,
) -> Option<(String, std::path::PathBuf)> {
    let response = state.nd.call(creds, "getSong", &[("id", song_id.to_string())]).await.ok()?;
    let raw = response
        .get("song")
        .and_then(|s| s.get("path"))
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())?;
    let prefix = format!("{}/", state.nd.music_root());
    let relative = raw
        .strip_prefix(&prefix)
        .unwrap_or(raw)
        .trim_start_matches('/');
    let rel = std::path::Path::new(relative);
    if rel
        .components()
        .any(|c| matches!(c, std::path::Component::ParentDir))
    {
        return None;
    }
    let root = tokio::fs::canonicalize(&state.cfg.library_dir).await.ok()?;
    let abs = tokio::fs::canonicalize(root.join(rel)).await.ok()?;
    if !abs.starts_with(&root) {
        return None;
    }
    Some((relative.to_string(), abs))
}

/// Возвращает карту `{ track_id: { trackGain, trackPeak, albumGain, albumPeak } }`.
/// Если данных ещё нет в базе — сначала быстро читает теги из файла, а при их отсутствии
/// ставит трек в фоновый расчёт через ffmpeg (не задерживая старт воспроизведения).
async fn get_replaygain(
    State(state): State<AppState>,
    creds: Credentials,
    Query(q): Query<ReplayGainQuery>,
) -> ApiResult<Json<HashMap<String, GainInfo>>> {
    let ids: Vec<String> = q
        .ids
        .split(',')
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .take(30)
        .map(ToOwned::to_owned)
        .collect();
    let mut out = HashMap::new();
    for id in ids {
        let Some((rel, abs)) = resolve_song_path(&state, &creds, &id).await else { continue };
        if let Some(cached) = replaygain::load(&state.db, &rel).await? {
            if cached.has_any() {
                out.insert(id, cached);
            }
            continue;
        }
        let abs_for_tags = abs.clone();
        let tagged = tokio::task::spawn_blocking(move || replaygain::read_tags(&abs_for_tags))
            .await
            .unwrap_or_default();
        if tagged.has_any() {
            let _ = replaygain::store(&state.db, &rel, &tagged).await;
            out.insert(id, tagged);
        } else {
            replaygain::spawn_measure(state.db.clone(), rel, abs);
        }
    }
    Ok(Json(out))
}

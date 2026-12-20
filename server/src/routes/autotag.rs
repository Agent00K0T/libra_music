//! Маршрут автопоиска тегов внутри плагина «Расширенное оформление».
//! Доступен только при включённом плагине `apple`.

use axum::{extract::State, routing::post, Json, Router};
use serde_json::{json, Value};

use crate::{
    artists::Splitter,
    autotag::{self, SearchQuery},
    error::{ApiError, ApiResult},
    nd::Credentials,
    plugins,
    state::AppState,
};

pub fn router() -> Router<AppState> {
    Router::new().route("/api/plugins/apple/tags/search", post(search))
}

async fn search(
    State(state): State<AppState>,
    creds: Credentials,
    Json(q): Json<SearchQuery>,
) -> ApiResult<Json<Value>> {
    if !plugins::enabled(&state.cfg, "apple") {
        return Err(ApiError::Unavailable("плагин «Расширенное оформление» выключен".into()));
    }
    let splitter = Splitter::load(&state.cfg.artist_exceptions, &state.cfg.artist_splits);
    let mut results = autotag::search_tags(&q, &splitter).await;

    // Для первых результатов с Apple Music проверяем, есть ли анимированная обложка,
    // чтобы сразу показать её в блоке предпросмотра (приоритет Apple Music).
    for item in results.iter_mut().take(3) {
        if item.apple_url.is_empty() || !item.animated_url.is_empty() {
            continue;
        }
        let call = tokio::time::timeout(
            std::time::Duration::from_secs(3),
            plugins::call(
                &state.cfg,
                "apple",
                "apple.page",
                &creds.username,
                json!({ "url": item.apple_url }),
            ),
        )
        .await;
        if let Ok(Ok(val)) = call {
            if let Some(anim) = val
                .get("animated")
                .or_else(|| val.get("animated_url"))
                .and_then(Value::as_str)
                .filter(|s| !s.is_empty())
            {
                item.animated_url = anim.to_string();
            }
        }
    }

    Ok(Json(json!({ "results": results })))
}

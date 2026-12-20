//! Маршруты по разделам. Каждый перенесённый раздел — свой файл с `router()`.

use axum::Router;

use crate::state::AppState;

pub mod auth;
pub mod apple;
pub mod autotag;
pub mod download;
pub mod downloads;
pub mod art;
pub mod cover_edit;
pub mod events;
pub mod health;
pub mod library;
pub mod media;
pub mod plugins_api;
pub mod replaygain;
pub mod settings;
pub mod stats_api;
pub mod tag_edit;
pub mod trash;
pub mod tracks;
pub mod uploads;

pub fn router() -> Router<AppState> {
    Router::new()
        .merge(download::router())
        .merge(health::router())
        .merge(auth::router())
        .merge(apple::router())
        .merge(autotag::router())
        .merge(art::router())
        .merge(cover_edit::router())
        .merge(events::router())
        .merge(library::router())
        .merge(media::router())
        .merge(plugins_api::router())
        .merge(replaygain::router())
        .merge(trash::router())
        .merge(tracks::router())
        .merge(settings::router())
        .merge(stats_api::router())
        .merge(tag_edit::router())
        .merge(downloads::router())
        .merge(uploads::router())
}

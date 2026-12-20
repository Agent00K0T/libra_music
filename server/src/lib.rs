//! Libra Music core на Rust. Сборка приложения вынесена в библиотеку, чтобы тесты
//! гоняли настоящий `Router` без сети (`tower::ServiceExt::oneshot`).

pub mod activity;
pub mod art_registry;
pub mod art_write;
pub mod artists;
pub mod artwork;
pub mod autotag;
pub mod config;
pub mod db;
pub mod dedupe;
pub mod downloads;
pub mod error;
pub mod exttags;
pub mod image_download;
pub mod library;
pub mod import;
pub mod musicdl;
pub mod nd;
pub mod organize;
pub mod plugins;
pub mod proxy;
pub mod replaygain;
pub mod routes;
pub mod scheduler;
pub mod session;
pub mod snapshot;
pub mod state;
pub mod stats;
pub mod tags;
pub mod transcode;
pub mod trash;
pub mod uploads;
pub mod util;

use axum::Router;
use tower_http::cors::{Any, CorsLayer};

use crate::state::AppState;

/// Порядок важен так же, как в FastAPI: сначала перенесённые маршруты, всё остальное — на старый сервер.
/// Журнала запросов нарочно нет: в адресах бывает `?token=`, как и у Python (`access_log=False`).
pub fn build_app(state: AppState) -> Router {
    routes::router()
        .fallback(proxy::proxy)
        .layer(CorsLayer::new().allow_origin(Any).allow_methods(Any).allow_headers(Any))
        .with_state(state)
}

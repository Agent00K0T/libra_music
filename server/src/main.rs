use std::error::Error;

use libra_server::{build_app, config::Config, state::AppState};
use tracing_subscriber::EnvFilter;

#[tokio::main]
async fn main() {
    tracing_subscriber::fmt()
        .with_env_filter(EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info")))
        .init();
    if let Err(e) = run().await {
        tracing::error!("{e}");
        std::process::exit(1);
    }
}

async fn run() -> Result<(), Box<dyn Error + Send + Sync>> {
    let cfg = Config::from_env()?;
    cfg.ensure_dirs()?;
    let addr = format!("{}:{}", cfg.host, cfg.port);
    if let Some(legacy) = &cfg.legacy_url {
        tracing::info!("непереносённые маршруты идут на {legacy}");
    }
    let state = AppState::build(cfg)?;
    if state.downloads.is_some() {
        libra_server::downloads::resume(&state).await;
    }
    tokio::spawn(libra_server::scheduler::run(state.clone()));
    // первый запуск: один раз наполнить хранилище метаданных из файлов;
    // всегда — дозаписать в файлы правки, не успевшие до перезапуска
    {
        let state2 = state.clone();
        tokio::spawn(async move {
            let db = state2.db.clone();
            let root = state2.cfg.library_dir.clone();
            let artwork_dir = state2.cfg.artwork_dir.clone();
            let result = tokio::task::spawn_blocking(move || {
                let empty = db
                    .connect()
                    .and_then(|c| {
                        c.query_row(
                            "SELECT COUNT(*) FROM tracks_meta WHERE tags IS NOT NULL",
                            [],
                            |r| r.get::<_, i64>(0),
                        )
                    })
                    .unwrap_or(0)
                    == 0;
                if empty {
                    match libra_server::exttags::scan_library(&db, &root) {
                        Ok((ok, err)) => {
                            tracing::info!("первое сканирование метаданных: {ok} файлов, ошибок {err}")
                        }
                        Err(e) => tracing::warn!("первое сканирование метаданных: {e}"),
                    }
                }
                let (ok, err) = libra_server::exttags::reconcile_pending(&db, &artwork_dir, &root);
                if ok + err > 0 {
                    tracing::info!("фоновая запись метаданных в файлы: {ok} файлов, ошибок {err}");
                }
            })
            .await;
            if let Err(e) = result {
                tracing::warn!("сканирование метаданных: {e}");
            }
        });
    }
    let listener = tokio::net::TcpListener::bind(&addr).await?;
    tracing::info!("слушаю {addr}");
    axum::serve(listener, build_app(state))
        .with_graceful_shutdown(shutdown_signal())
        .await?;
    Ok(())
}

async fn shutdown_signal() {
    let ctrl_c = async {
        let _ = tokio::signal::ctrl_c().await;
    };
    #[cfg(unix)]
    let terminate = async {
        if let Ok(mut s) = tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate()) {
            s.recv().await;
        }
    };
    #[cfg(not(unix))]
    let terminate = std::future::pending::<()>();
    tokio::select! {
        _ = ctrl_c => {},
        _ = terminate => {},
    }
}

//! Общее состояние приложения: то, что в Python было локальными переменными `create_app`.

use std::{error::Error, ops::Deref, sync::Arc};

use crate::{
    activity::Activity,
    artists::Splitter,
    config::Config,
    db::Db,
    dedupe::LibraryIndex,
    downloads::DownloadsCfg,
    nd::Navidrome,
};

pub struct Inner {
    pub cfg: Config,
    pub db: Db,
    pub nd: Navidrome,
    /// Клиент для прокси на старый сервер: без таймаута (идут потоки) и без перехода по редиректам.
    pub http: reqwest::Client,
    /// Строится ли сейчас снимок библиотеки (для ответа `building: true`).
    pub snapshot_building: std::sync::atomic::AtomicBool,
    /// Сериализация сборок снимка: одновременно строится не больше одного.
    pub snapshot_lock: tokio::sync::Mutex<()>,
    /// События передач (долгий запрос списка загрузок) и последние сессии для фоновых задач.
    pub activity: Arc<Activity>,
    /// Сверка дублей по списку библиотеки.
    pub index: LibraryIndex,
    /// Личный загрузчик ссылок (бот music-dl): есть только если включён в настройках.
    pub downloads: Option<DownloadsCfg>,
    /// Загрузки своих файлов по частям: только в памяти, после перезапуска их повторяют.
    pub uploads: std::sync::Arc<std::sync::Mutex<indexmap::IndexMap<String, crate::uploads::Upload>>>,
}

#[derive(Clone)]
pub struct AppState(Arc<Inner>);

impl Deref for AppState {
    type Target = Inner;
    fn deref(&self) -> &Inner {
        &self.0
    }
}

impl AppState {
    pub fn build(cfg: Config) -> Result<Self, Box<dyn Error + Send + Sync>> {
        let db = Db::open(&cfg.db_path())?;
        let nd = Navidrome::new(&cfg.navidrome_url, &cfg.navidrome_music_root)?;
        let http = reqwest::Client::builder()
            .redirect(reqwest::redirect::Policy::none())
            .build()?;
        let downloads = if cfg.link_downloads_enabled {
            DownloadsCfg::new(&cfg).ok()
        } else {
            None
        };
        let uploads_root = cfg.dl_dir.join("uploads");
        let _ = std::fs::remove_dir_all(&uploads_root);
        let _ = std::fs::create_dir_all(&uploads_root);
        let activity = Activity::new(db.clone());
        let splitter = Splitter::load(&cfg.artist_exceptions, &cfg.artist_splits);
        let index = LibraryIndex::new(cfg.data_dir.join("snapshot"), splitter);
        Ok(AppState(Arc::new(Inner {
            cfg,
            db,
            nd,
            http,
            snapshot_building: std::sync::atomic::AtomicBool::new(false),
            snapshot_lock: tokio::sync::Mutex::new(()),
            activity,
            index,
            downloads,
            uploads: std::sync::Arc::new(std::sync::Mutex::new(indexmap::IndexMap::new())),
        })))
    }
}

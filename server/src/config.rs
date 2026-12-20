//! Настройки из переменных окружения (LIBRA_*): те же имена и значения по умолчанию, что в config.py.

use std::path::PathBuf;

#[derive(Debug, Clone)]
pub struct Config {
    // --- новое в Rust-сервере ---
    pub host: String,
    pub port: u16,
    /// Адрес прежнего Python-сервера: всё, что ещё не перенесено, уходит туда.
    pub legacy_url: Option<String>,

    // --- как в config.py ---
    pub storage_layout: String,
    pub server_plugins: String,
    pub link_downloads_enabled: bool,
    pub link_download_provider: String,
    pub library_dir: PathBuf,
    pub data_dir: PathBuf,
    pub artwork_dir: PathBuf,
    pub cover_cache_dir: PathBuf,
    pub upload_dir: PathBuf,
    pub navidrome_url: String,
    pub navidrome_music_root: String,
    pub artist_exceptions: PathBuf,
    pub artist_splits: PathBuf,
    pub session_gap_min: i64,
    pub timezone: String,
    pub session_days: i64,
    pub trash_dir: PathBuf,
    pub dl_dir: PathBuf,
    pub core_url: String,
    /// Личный сервис скачивания music-dl (не публикуется; только своя связка сервер+бот).
    pub musicdl_url: String,
    pub musicdl_token: String,
    pub itunes_search_url: String,
    /// Каталог пакетов плагинов; включаются явно через LIBRA_SERVER_PLUGINS.
    pub plugin_dir: PathBuf,
    pub ffmpeg: String,
}

impl Config {
    pub fn from_env() -> Result<Self, String> {
        Self::from_lookup(|k| std::env::var(k).ok())
    }

    /// Чтение через произвольный источник — чтобы тесты не трогали настоящее окружение.
    /// Пустая строка считается «не задано», как для путей в Python.
    pub fn from_lookup(get: impl Fn(&str) -> Option<String>) -> Result<Self, String> {
        let text = |name: &str, default: &str| -> String {
            get(name)
                .filter(|v| !v.is_empty())
                .unwrap_or_else(|| default.to_string())
        };
        let path = |name: &str, default: &str| PathBuf::from(text(name, default));
        let opt_path = |name: &str| get(name).filter(|v| !v.is_empty()).map(PathBuf::from);
        let int = |name: &str, default: i64| -> Result<i64, String> {
            match get(name).filter(|v| !v.is_empty()) {
                None => Ok(default),
                Some(v) => v
                    .trim()
                    .parse::<i64>()
                    .map_err(|_| format!("{name}: ожидается целое число, получено {v:?}")),
            }
        };

        let data_dir = path("LIBRA_DATA_DIR", "/srv/libra/core");
        let port = int("LIBRA_PORT", 4534)?;
        let port = u16::try_from(port).map_err(|_| format!("LIBRA_PORT: {port} вне диапазона 0..65535"))?;

        Ok(Config {
            host: text("LIBRA_HOST", "127.0.0.1"),
            port,
            legacy_url: get("LIBRA_LEGACY_URL").filter(|v| !v.is_empty()),
            storage_layout: text("LIBRA_STORAGE_LAYOUT", "legacy"),
            server_plugins: text("LIBRA_SERVER_PLUGINS", ""),
            link_downloads_enabled: matches!(
                text("LIBRA_LINK_DOWNLOADS_ENABLED", "false").to_lowercase().as_str(),
                "1" | "true" | "yes" | "on"
            ),
            link_download_provider: text("LIBRA_LINK_DOWNLOAD_PROVIDER", ""),
            library_dir: path("LIBRA_LIBRARY_DIR", "/srv/libra/library"),
            artwork_dir: opt_path("LIBRA_ARTWORK_DIR").unwrap_or_else(|| data_dir.join("artwork")),
            cover_cache_dir: opt_path("LIBRA_COVER_CACHE_DIR").unwrap_or_else(|| data_dir.join("covers")),
            upload_dir: path("LIBRA_UPLOAD_DIR", "/srv/libra/upload"),
            navidrome_url: text("LIBRA_NAVIDROME_URL", "http://127.0.0.1:4533"),
            navidrome_music_root: text("LIBRA_NAVIDROME_MUSIC_ROOT", "/music"),
            artist_exceptions: path("LIBRA_ARTIST_EXCEPTIONS", "/srv/libra/core/artist-exceptions.txt"),
            artist_splits: path("LIBRA_ARTIST_SPLITS", "/srv/libra/core/artist-splits.txt"),
            session_gap_min: int("LIBRA_SESSION_GAP_MIN", 30)?,
            timezone: text("LIBRA_TIMEZONE", "Europe/Moscow"),
            session_days: int("LIBRA_SESSION_DAYS", 180)?,
            trash_dir: opt_path("LIBRA_TRASH_DIR").unwrap_or_else(|| data_dir.join("trash")),
            dl_dir: opt_path("LIBRA_DL_DIR").unwrap_or_else(|| data_dir.join("downloads")),
            core_url: text("LIBRA_CORE_URL", "http://127.0.0.1:4534"),
            musicdl_url: text("LIBRA_MUSICDL_URL", "http://127.0.0.1:8830"),
            musicdl_token: text("LIBRA_MUSICDL_TOKEN", ""),
            itunes_search_url: text("LIBRA_ITUNES_SEARCH_URL", "https://itunes.apple.com/search"),
            plugin_dir: opt_path("LIBRA_PLUGIN_DIR").unwrap_or_else(|| data_dir.join("plugins")),
            ffmpeg: text("LIBRA_FFMPEG", "ffmpeg"),
            data_dir,
        })
    }

    pub fn db_path(&self) -> PathBuf {
        self.data_dir.join("libra.db")
    }

    pub fn media_dir(&self) -> PathBuf {
        self.data_dir.join("media")
    }

    pub fn ensure_dirs(&self) -> std::io::Result<()> {
        for d in [
            &self.library_dir,
            &self.data_dir,
            &self.artwork_dir,
            &self.cover_cache_dir,
            &self.upload_dir,
            &self.media_dir(),
            &self.trash_dir,
            &self.dl_dir,
        ] {
            std::fs::create_dir_all(d)?;
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    fn lookup(pairs: &[(&str, &str)]) -> impl Fn(&str) -> Option<String> {
        let map: HashMap<String, String> = pairs.iter().map(|(k, v)| (k.to_string(), v.to_string())).collect();
        move |k| map.get(k).cloned()
    }

    #[test]
    fn defaults_match_python() {
        let c = Config::from_lookup(lookup(&[])).unwrap();
        assert_eq!(c.port, 4534);
        assert_eq!(c.session_days, 180);
        assert_eq!(c.db_path(), PathBuf::from("/srv/libra/core/libra.db"));
        assert_eq!(c.artwork_dir, PathBuf::from("/srv/libra/core/artwork"));
        assert_eq!(c.trash_dir, PathBuf::from("/srv/libra/core/trash"));
        assert!(!c.link_downloads_enabled);
        assert!(c.legacy_url.is_none());
    }

    #[test]
    fn derived_dirs_follow_data_dir_and_empty_means_unset() {
        let c = Config::from_lookup(lookup(&[("LIBRA_DATA_DIR", "/x"), ("LIBRA_TRASH_DIR", ""), ("LIBRA_DL_DIR", "/dl")])).unwrap();
        assert_eq!(c.trash_dir, PathBuf::from("/x/trash"));
        assert_eq!(c.dl_dir, PathBuf::from("/dl"));
        assert_eq!(c.media_dir(), PathBuf::from("/x/media"));
    }

    #[test]
    fn bool_and_number_parsing() {
        let c = Config::from_lookup(lookup(&[("LIBRA_LINK_DOWNLOADS_ENABLED", "YES"), ("LIBRA_SESSION_DAYS", "7")])).unwrap();
        assert!(c.link_downloads_enabled);
        assert_eq!(c.session_days, 7);
        assert!(Config::from_lookup(lookup(&[("LIBRA_SESSION_DAYS", "abc")])).is_err());
        assert!(Config::from_lookup(lookup(&[("LIBRA_PORT", "70000")])).is_err());
    }
}

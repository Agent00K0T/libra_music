//! SQLite: схема, миграции, доступ из async-кода.
//!
//! Файл базы общий со старым Python-сервером, пока он работает рядом (режим WAL это допускает).
//! Поэтому `migrate` повторяет его миграции один в один: все изменения идемпотентны.
//! Новые, только «растовые» миграции пойдут через `PRAGMA user_version` после отключения Python.

use std::{
    error::Error,
    path::{Path, PathBuf},
    sync::Arc,
    time::Duration,
};

use rusqlite::Connection;

use crate::error::ApiError;

/// Схема совместима с Python `db.py` и реестром из `artwork.py`.
pub const SCHEMA: &str = include_str!("schema.sql");

/// 1 — состояние, равное тому, что получает Python-сервер.
pub const SCHEMA_VERSION: i64 = 1;

#[derive(Clone)]
pub struct Db {
    path: Arc<PathBuf>,
}

impl Db {
    pub fn open(path: &Path) -> Result<Self, Box<dyn Error + Send + Sync>> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let db = Db { path: Arc::new(path.to_path_buf()) };
        let mut conn = db.connect()?;
        migrate(&mut conn)?;
        Ok(db)
    }

    /// Новое соединение на каждый вызов: SQLite с WAL это дёшево, а чтение и запись не мешают друг другу
    /// (в Python было соединение на поток).
    pub fn connect(&self) -> rusqlite::Result<Connection> {
        let conn = Connection::open(self.path.as_path())?;
        conn.busy_timeout(Duration::from_secs(30))?;
        conn.query_row("PRAGMA journal_mode=WAL", [], |r| r.get::<_, String>(0))?;
        conn.execute_batch("PRAGMA foreign_keys=ON")?;
        Ok(conn)
    }

    /// Запускает блокирующий код SQLite в отдельном потоке, чтобы не стопорить async-исполнитель.
    pub async fn call<T, F>(&self, f: F) -> Result<T, ApiError>
    where
        F: FnOnce(&Connection) -> rusqlite::Result<T> + Send + 'static,
        T: Send + 'static,
    {
        let db = self.clone();
        let joined = tokio::task::spawn_blocking(move || {
            let conn = db.connect()?;
            f(&conn)
        })
        .await?;
        joined.map_err(ApiError::from)
    }
}

pub fn has_column(c: &Connection, table: &str, column: &str) -> rusqlite::Result<bool> {
    // имена таблиц и столбцов — только константы из этого файла, пользовательского ввода тут нет
    let mut st = c.prepare(&format!("PRAGMA table_info({table})"))?;
    let names = st.query_map([], |r| r.get::<_, String>(1))?;
    for name in names {
        if name? == column {
            return Ok(true);
        }
    }
    Ok(false)
}

fn ensure_column(c: &Connection, table: &str, column: &str, ddl: &str) -> rusqlite::Result<()> {
    if !has_column(c, table, column)? {
        c.execute_batch(&format!("ALTER TABLE {table} ADD COLUMN {column} {ddl}"))?;
    }
    Ok(())
}

/// Перенос старых таблиц (`external_tags`, `art_tracks`, `art_path_groups`,
/// `file_dates`) в единую `tracks_meta`: добавляются только отсутствующие пути,
/// всё в одной транзакции. Дальше старые таблицы больше не пишутся и не читаются.
fn backfill_tracks_meta(c: &mut Connection) -> rusqlite::Result<()> {
    let existing: std::collections::HashSet<String> = {
        let mut stmt = c.prepare("SELECT rel_path FROM tracks_meta")?;
        let rows = stmt.query_map([], |r| r.get::<_, String>(0))?;
        rows.collect::<rusqlite::Result<_>>()?
    };
    let has_table = |name: &str| -> bool {
        c.query_row(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?1",
            [name],
            |r| r.get::<_, i64>(0),
        )
        .is_ok()
    };
    #[derive(Default)]
    struct Row {
        tags: Option<String>,
        updated_at: i64,
        art: Option<String>,
        group: Option<String>,
        file_time: Option<f64>,
    }
    let mut rows: std::collections::HashMap<String, Row> = std::collections::HashMap::new();
    if has_table("external_tags") {
        let mut stmt = c.prepare("SELECT rel_path, tags, updated_at FROM external_tags")?;
        let data = stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, i64>(2)?)))?;
        for item in data {
            let (rel, tags, updated_at) = item?;
            let row = rows.entry(rel).or_default();
            row.tags = Some(tags);
            row.updated_at = updated_at;
        }
    }
    if has_table("art_tracks") {
        let mut stmt = c.prepare("SELECT path, art FROM art_tracks")?;
        let data = stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?;
        for item in data {
            let (rel, art) = item?;
            rows.entry(rel).or_default().art = Some(art);
        }
    }
    if has_table("art_path_groups") {
        let mut stmt = c.prepare("SELECT path, album_group FROM art_path_groups")?;
        let data = stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?;
        for item in data {
            let (rel, group) = item?;
            rows.entry(rel).or_default().group = Some(group);
        }
    }
    if has_table("file_dates") {
        let mut stmt = c.prepare("SELECT rel_path, file_time FROM file_dates")?;
        let data = stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, f64>(1)?)))?;
        for item in data {
            let (rel, file_time) = item?;
            rows.entry(rel).or_default().file_time = Some(file_time);
        }
    }
    // вставка одной транзакцией: построчная запись с коммитом на каждую строку
    // на 28 тысячах строк растягивалась на минуты
    let tx = c.transaction()?;
    for (rel, row) in &rows {
        if existing.contains(rel) {
            continue;
        }
        // у строк без внешних метаданных расхождения с файлом нет — сразу в синхронизированных
        let synced_at = if row.tags.is_some() { 0 } else { row.updated_at };
        tx.execute(
            "INSERT OR IGNORE INTO tracks_meta(rel_path, tags, art, album_group, file_time, updated_at, synced_at) \
             VALUES (?1,?2,?3,?4,?5,?6,?7)",
            rusqlite::params![rel, row.tags, row.art, row.group, row.file_time, row.updated_at, synced_at],
        )?;
    }
    tx.commit()?;
    Ok(())
}

pub fn migrate(c: &mut Connection) -> rusqlite::Result<()> {
    c.execute_batch(SCHEMA)?;
    backfill_tracks_meta(c)?;

    // Миграции Python-сервера (db.py и начало create_app в app.py): новые столбцы в старых базах.
    ensure_column(c, "sessions", "nd_salt", "TEXT NOT NULL DEFAULT ''")?;
    ensure_column(c, "sessions", "nd_token", "TEXT NOT NULL DEFAULT ''")?;
    ensure_column(c, "play_events", "genre", "TEXT NOT NULL DEFAULT ''")?;
    ensure_column(c, "dl_jobs", "remote_id", "TEXT NOT NULL DEFAULT ''")?;
    ensure_column(c, "dl_jobs", "skipped", "INTEGER NOT NULL DEFAULT 0")?;
    ensure_column(c, "dl_jobs", "attempts", "INTEGER NOT NULL DEFAULT 0")?;
    ensure_column(c, "dl_jobs", "retry_at", "INTEGER NOT NULL DEFAULT 0")?;
    ensure_column(c, "subscriptions", "error", "TEXT NOT NULL DEFAULT ''")?;
    ensure_column(c, "subscriptions", "artist_id", "TEXT NOT NULL DEFAULT ''")?;
    ensure_column(c, "subscriptions", "backfill", "INTEGER NOT NULL DEFAULT 0")?;
    ensure_column(c, "media", "crop", "TEXT")?;

    // Функции, удалённые из Python-версии: перемешивание и караоке.
    c.execute_batch("DROP TABLE IF EXISTS karaoke; DROP TABLE IF EXISTS shuffles;")?;
    // Ранее вычисленные цвета настроений удаляются, пустая таблица остаётся для отката.
    let moods: Option<i64> = c
        .query_row(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='track_moods'",
            [],
            |r| r.get(0),
        )
        .ok();
    if moods.is_some() {
        c.execute_batch("DELETE FROM track_moods")?;
    }

    let version: i64 = c.query_row("PRAGMA user_version", [], |r| r.get(0))?;
    if version < SCHEMA_VERSION {
        c.execute_batch(&format!("PRAGMA user_version = {SCHEMA_VERSION}"))?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn backfills_tracks_meta_from_legacy_tables_once() {
        let mut c = Connection::open_in_memory().unwrap();
        c.execute_batch(
            "CREATE TABLE external_tags(rel_path TEXT PRIMARY KEY, tags TEXT NOT NULL, updated_at INTEGER NOT NULL);
             CREATE TABLE art_tracks(path TEXT PRIMARY KEY, art TEXT NOT NULL, updated_at INTEGER NOT NULL);
             CREATE TABLE art_path_groups(path TEXT PRIMARY KEY, album_group TEXT NOT NULL, updated_at INTEGER NOT NULL);
             CREATE TABLE file_dates(rel_path TEXT PRIMARY KEY, file_time REAL NOT NULL);
             INSERT INTO external_tags VALUES ('a/b.mp3', '{\"title\":\"T\"}', 111);
             INSERT INTO art_tracks VALUES ('a/b.mp3', 'art1', 0);
             INSERT INTO art_path_groups VALUES ('a/b.mp3', 'grp', 0);
             INSERT INTO file_dates VALUES ('a/b.mp3', 42.5);
             INSERT INTO art_tracks VALUES ('c/d.mp3', 'art2', 0);",
        )
        .unwrap();
        migrate(&mut c).unwrap();
        let row: (Option<String>, Option<String>, Option<String>, Option<f64>, i64, i64) = c
            .query_row(
                "SELECT tags, art, album_group, file_time, updated_at, synced_at FROM tracks_meta WHERE rel_path='a/b.mp3'",
                [],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?)),
            )
            .unwrap();
        assert_eq!(row.0.as_deref(), Some("{\"title\":\"T\"}"));
        assert_eq!(row.1.as_deref(), Some("art1"));
        assert_eq!(row.2.as_deref(), Some("grp"));
        assert_eq!(row.3, Some(42.5));
        assert_eq!(row.4, 111);
        assert_eq!(row.5, 0, "внешние метаданные не записаны в файл — расхождение видно");
        // без внешних метаданных строка сразу синхронизирована
        let synced: i64 = c
            .query_row("SELECT synced_at FROM tracks_meta WHERE rel_path='c/d.mp3'", [], |r| r.get(0))
            .unwrap();
        assert_eq!(synced, 0);
        // повторный запуск ничего не дублирует
        migrate(&mut c).unwrap();
        let count: i64 = c.query_row("SELECT COUNT(*) FROM tracks_meta", [], |r| r.get(0)).unwrap();
        assert_eq!(count, 2);
    }
}

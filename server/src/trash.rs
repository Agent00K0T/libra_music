//! Удаление файлов в корзину (порт `Trash.delete` из `trash.py`, MIT).
//! Файлы неделю лежат в отдельной папке, потом удаляются совсем (очистка — в маршрутах корзины).

use std::{
    collections::HashSet,
    path::{Path, PathBuf},
    time::{SystemTime, UNIX_EPOCH},
};

use rusqlite::{params, Connection};
use serde_json::{json, Map, Value};

use crate::{
    db::Db,
    error::{ApiError, ApiResult},
    library::AUDIO_EXTS,
    organize::prune_empty,
    util::random_hex,
};

const KEEP_DAYS_MS: i64 = 7 * 86_400_000;

fn internal(e: impl std::fmt::Display) -> ApiError {
    ApiError::Internal(e.to_string())
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// Один файл к удалению: настоящий путь, путь относительно библиотеки и сведения о треке для корзины.
pub struct TrashFile {
    pub path: PathBuf,
    pub rel: String,
    pub info: Value,
}

fn store(
    conn: &mut Connection,
    root: &Path,
    group: &str,
    username: &str,
    src: &Path,
    rel: &str,
    now: i64,
    info: &Value,
) -> ApiResult<()> {
    let rid = random_hex(16);
    let folder = root.join(group);
    std::fs::create_dir_all(&folder).map_err(internal)?;
    let ext = src.extension().map(|e| format!(".{}", e.to_string_lossy())).unwrap_or_default();
    let stored = folder.join(format!("{rid}{ext}"));
    let stored_rel = stored
        .strip_prefix(root)
        .map_err(internal)?
        .to_string_lossy()
        .replace('\\', "/");
    let size = std::fs::metadata(src).map_err(internal)?.len() as i64;

    let tx = conn.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
    let moved = (|| -> ApiResult<()> {
        std::fs::rename(src, &stored).map_err(internal)?;
        tx.execute(
            "INSERT INTO trash(id, group_id, username, rel_path, stored, size, info, deleted_at, expires_at) \
             VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9)",
            params![rid, group, username, rel, stored_rel, size,
                    serde_json::to_string(info).map_err(internal)?, now, now + KEEP_DAYS_MS],
        )?;
        if let Some(track_id) = info.get("track").and_then(|t| t.get("id")).and_then(Value::as_str).filter(|s| !s.is_empty()) {
            tx.execute("INSERT OR IGNORE INTO unavailable_tracks(track_id) VALUES (?1)", [track_id])?;
        }
        Ok(())
    })();
    match moved {
        Ok(()) => {
            tx.commit()?;
            Ok(())
        }
        Err(e) => {
            // откат транзакции — закрытие tx без commit; файл возвращаем на место
            drop(tx);
            if stored.exists() && !src.exists() {
                let _ = std::fs::rename(&stored, src);
            }
            Err(e)
        }
    }
}

fn take_leftovers(
    conn: &mut Connection,
    root: &Path,
    library: &Path,
    group: &str,
    username: &str,
    folder: &Path,
    now: i64,
    head: &Value,
) -> ApiResult<()> {
    if !folder.is_dir() {
        return Ok(());
    }
    // В ID-хранилище папка объединяет случайные треки, а не содержимое альбома.
    if let Ok(rel_folder) = folder.strip_prefix(library) {
        let prefix = format!("{}/", rel_folder.to_string_lossy().replace('\\', "/"));
        let mapped: i64 = conn.query_row(
            "SELECT 1 FROM tracks_meta WHERE album_group IS NOT NULL AND substr(rel_path,1,?1)=?2 LIMIT 1",
            params![prefix.len() as i64, prefix],
            |r| r.get(0),
        ).unwrap_or(0);
        if mapped != 0 {
            return Ok(());
        }
    }
    let rest: Vec<PathBuf> = std::fs::read_dir(folder)
        .map_err(internal)?
        .flatten()
        .map(|e| e.path())
        .filter(|p| p.is_file())
        .collect();
    let has_audio = rest.iter().any(|p| {
        let ext = p.extension().map(|e| format!(".{}", e.to_string_lossy().to_lowercase())).unwrap_or_default();
        AUDIO_EXTS.contains(&ext.as_str())
    });
    if !has_audio {
        for p in &rest {
            let rel = p
                .strip_prefix(library)
                .map(|r| r.to_string_lossy().replace('\\', "/"))
                .unwrap_or_default();
            let mut info = head.clone();
            if let Some(map) = info.as_object_mut() {
                map.insert("extra".into(), Value::Bool(true));
            }
            store(conn, root, group, username, p, &rel, now, &info)?;
        }
    }
    prune_empty(folder, library);
    Ok(())
}

/// Удалить совсем просроченные записи корзины (для планировщика; список корзины делает то же при запросе).
pub fn purge_expired_blocking(db: &Db, root: &Path, now: i64) -> ApiResult<usize> {
    let conn = db.connect()?;
    let mut stmt = conn.prepare("SELECT id, stored FROM trash WHERE expires_at<=?1")?;
    let expired: Vec<(String, String)> = stmt
        .query_map([now], |r| Ok((r.get(0)?, r.get(1)?)))?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    drop(stmt);
    for (id, stored) in &expired {
        let path = root.join(stored);
        match std::fs::remove_file(&path) {
            Ok(()) => {}
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
            Err(e) => return Err(ApiError::Internal(format!("очистка корзины: {e}"))),
        }
        conn.execute("DELETE FROM trash WHERE id=?1", [id])?;
        if let Some(parent) = path.parent().filter(|p| *p != root) {
            let _ = std::fs::remove_dir(parent);
        }
    }
    Ok(expired.len())
}

fn summary(conn: &Connection, username: &str, group: &str) -> ApiResult<Value> {
    let mut stmt = conn.prepare(
        "SELECT info,size,deleted_at,expires_at FROM trash WHERE username=?1 AND group_id=?2 ORDER BY deleted_at DESC",
    )?;
    let rows = stmt.query_map(params![username, group], |r| {
        Ok((
            r.get::<_, String>(0)?,
            r.get::<_, i64>(1)?,
            r.get::<_, i64>(2)?,
            r.get::<_, i64>(3)?,
        ))
    })?;
    let mut found: Option<Value> = None;
    for row in rows {
        let (info_text, size, deleted_at, expires_at) = row?;
        let info: Value = serde_json::from_str(&info_text).map_err(internal)?;
        let entry = found.get_or_insert_with(|| {
            json!({
                "id": group,
                "kind": info.get("kind").cloned().unwrap_or_else(|| json!("track")),
                "title": info.get("title").cloned().unwrap_or_else(|| json!("")),
                "artist": info.get("artist").cloned().unwrap_or_else(|| json!("")),
                "cover": info.get("cover").cloned().unwrap_or_else(|| json!("")),
                "tracks": 0,
                "size": 0,
                "deleted_at": deleted_at,
                "expires_at": expires_at,
            })
        });
        entry["size"] = json!(entry["size"].as_i64().unwrap_or(0) + size);
        if !info.get("extra").and_then(Value::as_bool).unwrap_or(false) {
            entry["tracks"] = json!(entry["tracks"].as_i64().unwrap_or(0) + 1);
        }
    }
    Ok(found.unwrap_or_else(|| json!({ "id": group })))
}

/// Переместить файлы в корзину одной группой и вернуть её сводку. Блокирующий: вызывай из `spawn_blocking`.
pub fn delete_blocking(
    db: &Db,
    trash_root: &Path,
    library: &Path,
    username: &str,
    files: Vec<TrashFile>,
    kind: &str,
    title: &str,
    artist: &str,
    cover: &str,
) -> ApiResult<Value> {
    let mut conn = db.connect()?;
    let group = random_hex(16);
    let now = now_ms();
    let mut head = Map::new();
    head.insert("kind".into(), json!(kind));
    head.insert("title".into(), json!(title));
    head.insert("artist".into(), json!(artist));
    head.insert("cover".into(), json!(cover));
    let head = Value::Object(head);

    let mut folders: Vec<PathBuf> = Vec::new();
    let mut seen_folders = HashSet::new();
    for file in &files {
        if let Some(parent) = file.path.parent() {
            if seen_folders.insert(parent.to_path_buf()) {
                folders.push(parent.to_path_buf());
            }
        }
    }
    for file in &files {
        let mut info = head.clone();
        if let Some(map) = info.as_object_mut() {
            map.insert("track".into(), file.info.clone());
        }
        store(&mut conn, trash_root, &group, username, &file.path, &file.rel, now, &info)?;
    }
    for folder in &folders {
        take_leftovers(&mut conn, trash_root, library, &group, username, folder, now, &head)?;
    }
    summary(&conn, username, &group)
}

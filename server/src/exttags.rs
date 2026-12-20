//! Единая запись трека в таблице `tracks_meta`: действующие метаданные поверх файла.
//!
//! Правки тегов через API пишутся сюда, а не в аудиофайл: файл не переписывается
//! и не копируется, метаданные меняются сразу. Нет записи (tags IS NULL) — метаданные
//! читаются из самого файла, как раньше. Рядом в той же строке лежат своя обложка,
//! группа альбома и исходная дата файла (см. `art_registry`). `synced_at` показывает,
//! когда запись последний раз записана обратно в файл фоном.

use std::path::Path;

use rusqlite::{params, Connection, OptionalExtension as _};
use serde_json::{json, Map, Value};

use crate::{
    art_registry::Registry,
    db::Db,
    error::{ApiError, ApiResult},
    tags::{self, Tags},
    util::now_secs,
};

pub fn get(conn: &Connection, rel: &str) -> Option<Tags> {
    let text: Option<String> = conn
        .query_row("SELECT tags FROM tracks_meta WHERE rel_path=?1", [rel], |r| r.get(0))
        .optional()
        .ok()
        .flatten()?;
    let text = text?;
    let value: Value = serde_json::from_str(&text).ok()?;
    Some(Tags::from_dict(&value))
}

pub fn put(conn: &Connection, rel: &str, tags: &Tags) -> ApiResult<()> {
    conn.execute(
        "INSERT INTO tracks_meta(rel_path, tags, updated_at) VALUES (?1,?2,?3) \
         ON CONFLICT(rel_path) DO UPDATE SET tags=excluded.tags, updated_at=excluded.updated_at",
        params![rel, tags.to_dict().to_string(), now_secs() * 1000],
    )?;
    Ok(())
}

/// Запись из сканирования файла: сразу в синхронизированном состоянии.
fn put_scanned(conn: &Connection, rel: &str, tags: &Tags) -> ApiResult<()> {
    let now = now_secs() * 1000;
    conn.execute(
        "INSERT INTO tracks_meta(rel_path, tags, updated_at, synced_at) VALUES (?1,?2,?3,?3) \
         ON CONFLICT(rel_path) DO UPDATE SET tags=excluded.tags, updated_at=excluded.updated_at, synced_at=excluded.synced_at",
        params![rel, tags.to_dict().to_string(), now],
    )?;
    Ok(())
}

pub fn remove(conn: &Connection, rel: &str) -> ApiResult<()> {
    conn.execute("UPDATE tracks_meta SET tags=NULL WHERE rel_path=?1", [rel])?;
    Ok(())
}

/// Файл переехал (правка тегов с перераскладкой): запись едет за ним.
/// Основной путь переезда — `Registry::moved` (слияние с существующей строкой);
/// здесь только теги: переносим и очищаем старую запись.
pub fn moved(conn: &Connection, old: &str, new: &str) -> ApiResult<()> {
    if old == new {
        return Ok(());
    }
    if let Some(tags) = get(conn, old) {
        remove(conn, old)?;
        put(conn, new, &tags)?;
    }
    Ok(())
}

/// Действующие метаданные файла: сначала внешние, иначе из самого файла.
pub fn read_effective(conn: &Connection, path: &Path, rel: &str) -> ApiResult<Tags> {
    match get(conn, rel) {
        Some(tags) => Ok(tags),
        None => tags::read_tags(path),
    }
}

pub fn updated_at(conn: &Connection, rel: &str) -> Option<i64> {
    conn.query_row(
        "SELECT updated_at FROM tracks_meta WHERE rel_path=?1 AND tags IS NOT NULL",
        [rel],
        |r| r.get::<_, i64>(0),
    )
    .optional()
    .ok()
    .flatten()
}

pub fn file_time(conn: &Connection, rel: &str) -> Option<f64> {
    conn.query_row("SELECT file_time FROM tracks_meta WHERE rel_path=?1", [rel], |r| r.get::<_, f64>(0))
        .optional()
        .ok()
        .flatten()
}

pub fn set_file_time(conn: &Connection, rel: &str, file_time: f64) -> ApiResult<()> {
    conn.execute(
        "INSERT INTO tracks_meta(rel_path, file_time) VALUES (?1,?2) \
         ON CONFLICT(rel_path) DO UPDATE SET file_time=excluded.file_time",
        params![rel, file_time],
    )?;
    Ok(())
}

pub fn clear_file_time(conn: &Connection, rel: &str) -> ApiResult<()> {
    conn.execute("UPDATE tracks_meta SET file_time=NULL WHERE rel_path=?1", [rel])?;
    Ok(())
}

pub fn mark_synced(conn: &Connection, rel: &str) -> ApiResult<()> {
    conn.execute(
        "UPDATE tracks_meta SET synced_at=updated_at WHERE rel_path=?1",
        [rel],
    )?;
    Ok(())
}

/// Полная карта изменений из действующих тегов для записи в файл.
fn full_changes(tags: &Tags) -> Map<String, Value> {
    let mut map = Map::new();
    map.insert("title".into(), json!(tags.title));
    map.insert("artists".into(), json!(tags.artists));
    map.insert("album".into(), json!(tags.album));
    map.insert("album_artist".into(), json!(tags.album_artist));
    map.insert("album_artists".into(), json!(tags.album_artists));
    map.insert("track".into(), json!(tags.track));
    map.insert("disc".into(), json!(tags.disc));
    map.insert("year".into(), json!(tags.year));
    map.insert("genre".into(), json!(tags.genre));
    map
}

fn flatten_cover(bytes: Vec<u8>, mime: &str) -> (Vec<u8>, String) {
    if mime == "image/gif" {
        if let Ok(img) = image::load_from_memory(&bytes) {
            let mut buf = Vec::new();
            let mut cursor = std::io::Cursor::new(&mut buf);
            if img.write_to(&mut cursor, image::ImageFormat::Jpeg).is_ok() {
                let _ = std::io::Write::flush(&mut cursor);
                return (buf, "image/jpeg".into());
            }
        }
    }
    (bytes, mime.to_string())
}

/// Записать действующую запись трека в его файл: теги целиком и обложка в макс. разрешении
/// (анимированный GIF — только первый кадр). Вызывается из фона после правок и при расхождениях.
pub fn sync_to_file(db: &Db, artwork_dir: &Path, root: &Path, rel: &str) -> ApiResult<()> {
    let conn = db.connect()?;
    let path = root.join(rel);
    if let Some(tags) = get(&conn, rel) {
        tags::write_tags(&path, &full_changes(&tags))?;
    }
    let art = Registry::new(&conn).resolve(rel)?;
    if !art.is_empty() {
        if let Some((bytes, mime)) =
            crate::artwork::embed(artwork_dir, &art).map_err(|e| ApiError::Internal(e.to_string()))?
        {
            let (bytes, mime) = flatten_cover(bytes, mime);
            let already = matches!(tags::read_embedded_cover(&path), Ok(Some((existing, _))) if existing == bytes);
            if !already {
                tags::write_cover(&path, &bytes, &mime)?;
            }
        }
    }
    mark_synced(&conn, rel)?;
    Ok(())
}

/// Дозаписать расхождения «метаданные новее файла» (фон не успел до перезапуска и т. п.).
pub fn reconcile_pending(db: &Db, artwork_dir: &Path, root: &Path) -> (usize, usize) {
    let conn = match db.connect() {
        Ok(c) => c,
        Err(_) => return (0, 0),
    };
    let pending: Vec<String> = {
        let mut stmt = match conn.prepare(
            "SELECT rel_path FROM tracks_meta WHERE tags IS NOT NULL AND updated_at>synced_at",
        ) {
            Ok(s) => s,
            Err(_) => return (0, 0),
        };
        let rows = stmt.query_map([], |r| r.get::<_, String>(0));
        match rows {
            Ok(rows) => rows.filter_map(Result::ok).collect(),
            Err(_) => Vec::new(),
        }
    };
    drop(conn);
    let (mut ok, mut err) = (0usize, 0usize);
    for rel in &pending {
        match sync_to_file(db, artwork_dir, root, rel) {
            Ok(()) => ok += 1,
            Err(e) => {
                tracing::warn!("запись метаданных в файл {}: {e}", rel);
                err += 1;
            }
        }
    }
    (ok, err)
}

/// Сканирование библиотеки в хранилище: читает теги из файлов один раз,
/// дальше метаданные живут отдельно. Существующая запись не трогается, если она
/// не старше файла; новые файлы дописываются. Возвращает (обработано, ошибок).
pub fn scan_library(db: &Db, root: &Path) -> ApiResult<(usize, usize)> {
    let files = crate::import::audio_files(root);
    if files.is_empty() {
        return Ok((0, 0));
    }
    let workers = std::thread::available_parallelism()
        .map(|n| n.get())
        .unwrap_or(1)
        .min(4)
        .max(1);
    let chunk_size = files.len().div_ceil(workers).max(1);
    let root_buf = root.to_path_buf();
    let totals: Vec<(usize, usize)> = std::thread::scope(|scope| {
        let mut handles = Vec::new();
        for chunk in files.chunks(chunk_size) {
            let db = db.clone();
            let root_ref = &root_buf;
            handles.push(scope.spawn(move || {
                let mut conn = match db.connect() {
                    Ok(c) => c,
                    Err(_) => return (0usize, chunk.len()),
                };
                // весь кусок — одной транзакцией: построчные коммиты на HDD съедают всё время
                let tx = match conn.transaction() {
                    Ok(t) => t,
                    Err(_) => return (0usize, chunk.len()),
                };
                let (mut ok, mut err) = (0usize, 0usize);
                for path in chunk {
                    let rel = path
                        .strip_prefix(root_ref)
                        .unwrap_or(path)
                        .to_string_lossy()
                        .replace('\\', "/");
                    let mtime_ms = std::fs::metadata(path)
                        .and_then(|m| m.modified())
                        .ok()
                        .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
                        .map(|d| d.as_millis() as i64)
                        .unwrap_or(0);
                    if let Some(ts) = updated_at(&tx, &rel) {
                        if ts >= mtime_ms {
                            ok += 1;
                            continue;
                        }
                    }
                    match tags::read_tags(path).and_then(|t| put_scanned(&tx, &rel, &t).map(|_| t)) {
                        Ok(_) => ok += 1,
                        Err(_) => err += 1,
                    }
                }
                match tx.commit() {
                    Ok(()) => (ok, err),
                    Err(_) => (0, chunk.len()),
                }
            }));
        }
        handles.into_iter().map(|h| h.join().unwrap_or((0, 0))).collect()
    });
    Ok((
        totals.iter().map(|(ok, _)| *ok).sum(),
        totals.iter().map(|(_, err)| *err).sum(),
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Замер сканирования на образце с сервера: LIBRA_SCAN_SAMPLE=/путь/к/библиотеке cargo test scan_timing_sample -- --ignored --nocapture
    #[test]
    #[ignore]
    fn scan_timing_sample() {
        let Some(root) = std::env::var_os("LIBRA_SCAN_SAMPLE") else { return };
        let tmp = tempfile::tempdir().unwrap();
        let db = Db::open(&tmp.path().join("libra.db")).unwrap();
        let start = std::time::Instant::now();
        let (ok, err) = scan_library(&db, Path::new(&root)).unwrap();
        println!("scanned ok={ok} err={err} in {:?}", start.elapsed());
        assert!(ok > 0);
    }
}

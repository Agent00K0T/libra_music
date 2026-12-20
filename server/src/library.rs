//! Пути к файлам библиотеки по данным Navidrome (порт `Library` из library.py, MIT).
//! Общее для маршрутов, которые меняют треки и альбомы.

use std::path::{Path, PathBuf};

use serde_json::Value;

use crate::{
    art_registry::Registry,
    error::{ApiError, ApiResult},
    nd::Credentials,
    state::AppState,
};

pub const AUDIO_EXTS: [&str; 8] = [".mp3", ".m4a", ".mp4", ".aac", ".opus", ".ogg", ".oga", ".flac"];

fn nd_error(message: impl Into<String>) -> ApiError {
    ApiError::Navidrome { message: message.into(), code: None }
}

/// Путь файла относительно библиотеки, с «/» (Navidrome отдаёт его, если включён `ReportRealPath`).
pub fn relative_path(music_root: &str, raw: &str) -> ApiResult<String> {
    if raw.is_empty() {
        return Err(nd_error("Navidrome не отдал путь файла (включите DefaultReportRealPath)"));
    }
    let trimmed = raw.strip_prefix(&format!("{music_root}/")).unwrap_or(raw);
    let parts: Vec<&str> = trimmed
        .trim_start_matches('/')
        .split('/')
        .filter(|s| !s.is_empty() && *s != ".")
        .collect();
    if parts.contains(&"..") {
        return Err(nd_error(format!("подозрительный путь: {raw}")));
    }
    Ok(parts.join("/"))
}

pub fn raw_path(song: &Value) -> String {
    song.get("path").and_then(Value::as_str).unwrap_or("").to_string()
}

pub async fn song(state: &AppState, creds: &Credentials, id: &str) -> ApiResult<Value> {
    let reply = state.nd.call(creds, "getSong", &[("id", id.to_owned())]).await?;
    reply.get("song").cloned().ok_or_else(|| nd_error("Navidrome не вернул song"))
}

pub async fn album(state: &AppState, creds: &Credentials, id: &str) -> ApiResult<Value> {
    let reply = state.nd.call(creds, "getAlbum", &[("id", id.to_owned())]).await?;
    reply.get("album").cloned().ok_or_else(|| nd_error("Navidrome не вернул album"))
}

/// Файл трека по относительному пути. Блокирующий: вызывай из `spawn_blocking`.
/// Возвращает настоящий путь и путь относительно библиотеки. Ссылки и `..` за пределы библиотеки не выводят.
pub fn file_of(root: &Path, rel: &str, raw: &str) -> ApiResult<(PathBuf, String)> {
    let not_found = || ApiError::NotFound(format!("файл трека не найден: {raw}"));
    let root = root.canonicalize().map_err(|_| not_found())?;
    let path = root.join(rel).canonicalize().map_err(|_| not_found())?;
    if !path.starts_with(&root) || !path.is_file() {
        return Err(not_found());
    }
    let shown = path
        .strip_prefix(&root)
        .map_err(|_| not_found())?
        .to_string_lossy()
        .replace('\\', "/");
    Ok((path, shown))
}

/// Остальные треки того же альбома: явная группа обложки, а без неё — аудиофайлы той же папки.
/// Блокирующий. `rel` и `file` — путь трека относительно библиотеки и на диске (из `file_of`).
pub fn siblings(root: &Path, reg: &Registry, rel: &str, file: &Path) -> ApiResult<Vec<String>> {
    let root = root.canonicalize().map_err(|e| ApiError::Internal(e.to_string()))?;
    let mapped = reg.paths_in_group(&reg.group(rel)?)?;
    if !mapped.is_empty() {
        return Ok(mapped.into_iter().filter(|p| root.join(p).is_file()).collect());
    }
    let Some(parent) = file.parent() else {
        return Ok(Vec::new());
    };
    let mut out = Vec::new();
    for entry in std::fs::read_dir(parent).map_err(|e| ApiError::Internal(e.to_string()))?.flatten() {
        let path = entry.path();
        let ext = path.extension().and_then(|e| e.to_str()).map(|e| format!(".{}", e.to_lowercase()));
        if path.is_file() && ext.is_some_and(|e| AUDIO_EXTS.contains(&e.as_str())) {
            if let Ok(rel) = path.strip_prefix(&root) {
                out.push(rel.to_string_lossy().replace('\\', "/"));
            }
        }
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn relative_path_rules() {
        let rel = |p: &str| relative_path("/music", p);
        assert_eq!(rel("/music/A/B/01.mp3").unwrap(), "A/B/01.mp3");
        assert_eq!(rel("A//B/./01.mp3").unwrap(), "A/B/01.mp3");
        assert_eq!(rel("/A/01.mp3").unwrap(), "A/01.mp3");
        assert!(rel("/music/../etc/passwd").is_err());
        assert!(rel("").is_err());
    }

    #[test]
    fn file_of_stays_inside_the_library() {
        let tmp = tempfile::tempdir().unwrap();
        let root = tmp.path().join("lib");
        std::fs::create_dir_all(root.join("A/B")).unwrap();
        std::fs::write(root.join("A/B/01.mp3"), b"x").unwrap();
        std::fs::write(tmp.path().join("secret.txt"), b"x").unwrap();

        assert_eq!(file_of(&root, "A/B/01.mp3", "/music/A/B/01.mp3").unwrap().1, "A/B/01.mp3");
        for rel in ["A/B/none.mp3", "A/B", "../secret.txt"] {
            assert!(matches!(file_of(&root, rel, "p"), Err(ApiError::NotFound(_))), "{rel}");
        }
    }
}

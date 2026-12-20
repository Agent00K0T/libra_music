//! Раскладка файлов в библиотеке (порт `organize.py`, MIT):
//! `Исполнитель альбома/Альбом/[D-]NN Название.ext`.

use std::path::{Path, PathBuf};

use unicode_normalization::UnicodeNormalization;

use crate::{error::{ApiError, ApiResult}, tags::Tags};

/// Байт-безопасная длина одной части пути (ext4: 255 байт, кириллица — 2 байта).
const MAX_PART: usize = 120;

fn internal(e: impl std::fmt::Display) -> ApiError {
    ApiError::Internal(e.to_string())
}

pub fn safe_part(name: &str, fallback: &str) -> String {
    let mut cleaned = String::new();
    for c in name.trim().nfc() {
        if (c as u32) < 0x20 || "<>:\"/\\|?*".contains(c) {
            cleaned.push('_');
        } else {
            cleaned.push(c);
        }
    }
    // схлопнуть пробелы и обрезать края (пробелы и точки)
    let collapsed = cleaned.split_whitespace().collect::<Vec<_>>().join(" ");
    let mut name = collapsed.trim_matches([' ', '.']).to_owned();
    if name.is_empty() {
        name = fallback.to_owned();
    }
    while name.len() > MAX_PART {
        name.pop();
    }
    let trimmed = name.trim_end_matches([' ', '.']);
    if trimmed.is_empty() { fallback.to_owned() } else { trimmed.to_owned() }
}

pub fn target_relpath(tags: &Tags, ext: &str) -> PathBuf {
    let artist = if !tags.album_artist.is_empty() {
        tags.album_artist.clone()
    } else {
        tags.artists.first().cloned().unwrap_or_default()
    };
    let artist_dir = safe_part(&artist, "Неизвестный исполнитель");
    let album_dir = safe_part(&tags.album, "Без альбома");
    let title = safe_part(&tags.title, "Без названия");
    let mut prefix = String::new();
    if tags.track != 0 {
        prefix = format!("{:02} ", tags.track);
        if tags.disc > 1 {
            prefix = format!("{}-{}", tags.disc, prefix);
        }
    }
    Path::new(&artist_dir)
        .join(&album_dir)
        .join(format!("{prefix}{title}{}", ext.to_lowercase()))
}

/// Тот ли это файл (по настоящим путям, если получится их узнать).
fn same_path(a: &Path, b: &Path) -> bool {
    match (a.canonicalize(), b.canonicalize()) {
        (Ok(x), Ok(y)) => x == y,
        _ => a == b,
    }
}

/// Если файл уже занят другим файлом — добавить « (2)», « (3)»…
pub fn unique_path(path: &Path, current: Option<&Path>) -> PathBuf {
    if !path.exists() || current.is_some_and(|c| same_path(path, c)) {
        return path.to_path_buf();
    }
    let stem = path.file_stem().unwrap_or_default().to_string_lossy();
    let ext = path.extension().map(|e| format!(".{}", e.to_string_lossy())).unwrap_or_default();
    let parent = path.parent().unwrap_or(Path::new(""));
    let mut n = 2u32;
    loop {
        let cand = parent.join(format!("{stem} ({n}){ext}"));
        if !cand.exists() || current.is_some_and(|c| same_path(&cand, c)) {
            return cand;
        }
        n += 1;
    }
}

const FOLDER_ART: [&str; 4] = ["cover.jpg", "cover.png", "folder.jpg", "folder.png"];
const AUDIO_LOOSE: [&str; 5] = [".mp3", ".m4a", ".opus", ".ogg", ".flac"];

fn ext_of(path: &Path) -> String {
    path.extension()
        .map(|e| format!(".{}", e.to_string_lossy().to_lowercase()))
        .unwrap_or_default()
}

fn carry_folder_art(old: &Path, new: &Path) {
    if old == new || !old.is_dir() {
        return;
    }
    let Ok(entries) = std::fs::read_dir(old) else { return };
    let entries: Vec<PathBuf> = entries.flatten().map(|e| e.path()).collect();
    if entries.iter().any(|p| AUDIO_LOOSE.contains(&ext_of(p).as_str())) {
        return;
    }
    for p in entries {
        let name = p.file_name().unwrap_or_default().to_string_lossy().to_lowercase();
        if FOLDER_ART.contains(&name.as_str()) && !new.join(&name).exists() {
            let _ = std::fs::rename(&p, new.join(&name));
        }
    }
}

pub fn prune_empty(folder: &Path, stop: &Path) {
    let mut folder = folder.canonicalize().unwrap_or_else(|_| folder.to_path_buf());
    let stop = stop.canonicalize().unwrap_or_else(|_| stop.to_path_buf());
    while folder != stop && folder.starts_with(&stop) {
        let empty = std::fs::read_dir(&folder).map(|mut it| it.next().is_none()).unwrap_or(false);
        if !empty || std::fs::remove_dir(&folder).is_err() {
            return;
        }
        let Some(parent) = folder.parent() else { return };
        folder = parent.to_path_buf();
    }
}

/// Переместить файл на место по тегам; вернуть новый путь. Пустые папки за собой убирает.
pub fn move_into_library(src: &Path, library: &Path, tags: &Tags) -> ApiResult<PathBuf> {
    let ext = src
        .extension()
        .map(|e| format!(".{}", e.to_string_lossy()))
        .unwrap_or_default();
    let dest = unique_path(&library.join(target_relpath(tags, &ext)), Some(src));
    if same_path(&dest, src) {
        return Ok(src.to_path_buf());
    }
    if let Some(parent) = dest.parent() {
        std::fs::create_dir_all(parent).map_err(internal)?;
    }
    let old_parent = src.parent().unwrap_or(Path::new("")).to_path_buf();
    std::fs::rename(src, &dest).map_err(internal)?;
    if let Some(parent) = dest.parent() {
        carry_folder_art(&old_parent, parent);
    }
    prune_empty(&old_parent, library);
    Ok(dest)
}

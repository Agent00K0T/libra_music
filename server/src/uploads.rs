//! Загрузка своих файлов и архивов (порт `uploads.py`, MIT):
//! передача → разбор и предварительный список → подтверждение → библиотека.
//! Загрузки хранятся в памяти: до подтверждения в библиотеке ничего не меняется.

use std::{
    collections::HashMap,
    path::{Path, PathBuf},
    sync::Arc,
    time::{SystemTime, UNIX_EPOCH},
};

use serde_json::{json, Value};

use crate::{
    artists::Splitter,
    dedupe::LibraryIndex,
    error::ApiError,
    import::{ImportCtx, ImportError},
    library::AUDIO_EXTS,
    state::AppState,
    tags,
    transcode,
    util::random_hex,
};

const TAR_EXTS: [&str; 7] = [".tar", ".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tar.xz", ".txz"];
const ARCHIVE_EXTS: [&str; 10] = [".zip", ".7z", ".rar", ".tar", ".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tar.xz", ".txz"];
const KEEP_MS: i64 = 3 * 86_400_000;

#[derive(Clone)]
pub struct Upload {
    pub id: String,
    pub username: String,
    pub status: String,
    pub done: i64,
    pub total: i64,
    pub failed: i64,
    pub other: i64,
    pub duplicates: i64,
    pub current: String,
    pub error: String,
    pub created_at: i64,
    pub updated_at: i64,
    pub items: Vec<Value>,
    pub infos: HashMap<String, (Vec<String>, String, String)>,
}

impl Upload {
    fn public(&self) -> Value {
        json!({
            "id": self.id, "status": self.status, "done": self.done, "total": self.total,
            "failed": self.failed, "other": self.other, "duplicates": self.duplicates,
            "current": self.current, "error": self.error,
            "created_at": self.created_at, "updated_at": self.updated_at,
        })
    }
}

pub enum UploadError {
    NotFound,
    Conflict(String),
}

impl From<UploadError> for ApiError {
    fn from(e: UploadError) -> Self {
        match e {
            UploadError::NotFound => ApiError::NotFound("загрузка не найдена".into()),
            UploadError::Conflict(message) => ApiError::Conflict(message),
        }
    }
}

type UResult<T> = Result<T, UploadError>;

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

pub fn root_of(state: &AppState) -> PathBuf {
    state.cfg.dl_dir.join("uploads")
}

fn get_upload(state: &AppState, username: &str, uid: &str) -> UResult<Upload> {
    let map = state.uploads.lock().unwrap();
    match map.get(uid) {
        Some(u) if u.username == username => Ok(u.clone()),
        _ => Err(UploadError::NotFound),
    }
}

fn set_upload<F: FnOnce(&mut Upload)>(state: &AppState, uid: &str, f: F) {
    {
        let mut map = state.uploads.lock().unwrap();
        if let Some(u) = map.get_mut(uid) {
            f(u);
            u.updated_at = now_ms();
        }
    }
    state.activity.touch();
}

pub fn summaries(state: &AppState, username: &str) -> Vec<Value> {
    state
        .uploads
        .lock()
        .unwrap()
        .values()
        .filter(|u| u.username == username)
        .map(Upload::public)
        .collect()
}

pub async fn create(state: &AppState, username: &str) -> UResult<Value> {
    let uid = random_hex(16);
    tokio::fs::create_dir_all(root_of(state).join(&uid))
        .await
        .map_err(|e| UploadError::Conflict(e.to_string()))?;
    let now = now_ms();
    let upload = Upload {
        id: uid.clone(),
        username: username.to_owned(),
        status: "receiving".into(),
        done: 0,
        total: 0,
        failed: 0,
        other: 0,
        duplicates: 0,
        current: String::new(),
        error: String::new(),
        created_at: now,
        updated_at: now,
        items: Vec::new(),
        infos: HashMap::new(),
    };
    let public = upload.public();
    state.uploads.lock().unwrap().insert(uid, upload);
    state.activity.touch();
    Ok(public)
}

pub fn detail(state: &AppState, username: &str, uid: &str) -> UResult<Value> {
    let upload = get_upload(state, username, uid)?;
    let mut value = upload.public();
    if let Some(map) = value.as_object_mut() {
        map.insert("items".into(), Value::Array(upload.items.clone()));
    }
    Ok(value)
}

pub async fn file_path(state: &AppState, username: &str, uid: &str, name: &str) -> UResult<PathBuf> {
    let upload = get_upload(state, username, uid)?;
    if upload.status != "receiving" {
        return Err(UploadError::Conflict("файлы этой загрузки уже приняты".into()));
    }
    let base = name.replace('\\', "/").rsplit('/').next().unwrap_or("").trim().to_owned();
    if base.is_empty() || base == "." || base == ".." {
        return Err(UploadError::Conflict("пустое имя файла".into()));
    }
    let mut path = root_of(state).join(uid).join(&base);
    while path.exists() {
        path = path.with_file_name(format!("{}-{base}", random_hex(3)));
    }
    Ok(path)
}

fn is_archive(name: &str) -> bool {
    let lower = name.to_lowercase();
    ARCHIVE_EXTS.iter().any(|e| lower.ends_with(e))
}

fn is_tar(name: &str) -> bool {
    let lower = name.to_lowercase();
    TAR_EXTS.iter().any(|e| lower.ends_with(e))
}

/// Распаковать архив. Блокирующий: вызывается из `spawn_blocking`.
fn unpack(path: &Path, dest: &Path) -> Result<(), String> {
    let name = path.file_name().unwrap_or_default().to_string_lossy().into_owned();
    let fail = || format!("архив {name} не распакован (повреждён или с паролем)");
    std::fs::create_dir_all(dest).map_err(|e| e.to_string())?;
    if is_tar(&name) {
        // сначала проверить список: пути наружу и ссылки не принимаются (как фильтр `data` в Python)
        let listing = std::process::Command::new("tar").args(["-tf"]).arg(path).output().map_err(|_| fail())?;
        if !listing.status.success() {
            return Err(fail());
        }
        for line in String::from_utf8_lossy(&listing.stdout).lines() {
            let entry = Path::new(line);
            let unsafe_path = line.starts_with('/')
                || entry.components().any(|c| matches!(c, std::path::Component::ParentDir));
            if unsafe_path {
                return Err(fail());
            }
        }
        let verbose = std::process::Command::new("tar").args(["-tvf"]).arg(path).output().map_err(|_| fail())?;
        if verbose.status.success() {
            for line in String::from_utf8_lossy(&verbose.stdout).lines() {
                if line.starts_with('l') || line.starts_with('h') {
                    return Err(fail());
                }
            }
        }
        let status = std::process::Command::new("tar")
            .args(["-xf"])
            .arg(path)
            .args(["-C"])
            .arg(dest)
            .status()
            .map_err(|_| fail())?;
        if !status.success() {
            return Err(fail());
        }
        return Ok(());
    }
    // -p-: зашифрованный архив сразу даёт ошибку, а не ждёт пароль
    let status = std::process::Command::new("timeout")
        .args(["3600", "nice", "-n", "10", "7z", "x", "-y", "-p-", "-bd"])
        .arg(format!("-o{}", dest.display()))
        .arg(path)
        .stdin(std::process::Stdio::null())
        .status()
        .map_err(|_| fail())?;
    if !status.success() {
        return Err(fail());
    }
    Ok(())
}

/// Аудиофайлы и прочие файлы разбора (порт `_audio_files`): без `__MACOSX`, ссылок и `._*`.
fn audio_files(root: &Path) -> (Vec<PathBuf>, i64) {
    fn walk(dir: &Path, found: &mut Vec<PathBuf>, other: &mut i64) {
        let Ok(entries) = std::fs::read_dir(dir) else { return };
        for entry in entries.flatten() {
            let path = entry.path();
            let Ok(ft) = entry.file_type() else { continue };
            if ft.is_symlink() {
                continue;
            }
            if ft.is_dir() {
                if path.file_name().is_some_and(|n| n == "__MACOSX") {
                    continue;
                }
                walk(&path, found, other);
            } else if ft.is_file() {
                let name = path.file_name().unwrap_or_default().to_string_lossy();
                if name.starts_with("._") {
                    continue;
                }
                let ext = path
                    .extension()
                    .map(|e| format!(".{}", e.to_string_lossy().to_lowercase()))
                    .unwrap_or_default();
                if AUDIO_EXTS.contains(&ext.as_str()) {
                    found.push(path);
                } else {
                    *other += 1;
                }
            }
        }
    }
    let (mut found, mut other) = (Vec::new(), 0i64);
    walk(root, &mut found, &mut other);
    (found, other)
}

fn scan_items(
    _index: &LibraryIndex,
    root: &Path,
    files: &[PathBuf],
) -> (Vec<Value>, HashMap<String, (Vec<String>, String, String)>) {
    let mut infos: HashMap<String, (Vec<String>, String, String)> = HashMap::new();
    let mut items: Vec<Value> = Vec::new();
    for p in files {
        let rel = p.strip_prefix(root).unwrap_or(p).to_string_lossy().replace('\\', "/");
        match tags::read_tags(p) {
            Ok(t) => {
                let info = LibraryIndex::tags_info(&t);
                // проверка на дубликаты вынесена в личный плагин скачивания: основная загрузка просто загружает файлы
                infos.insert(rel.clone(), info);
                items.push(json!({
                    "file": rel,
                    "artist": if t.artists.is_empty() { t.album_artist.clone() } else { t.artists.join(", ") },
                    "album": t.album,
                    "title": if t.title.is_empty() { p.file_stem().unwrap_or_default().to_string_lossy().into_owned() } else { t.title },
                    "track": t.track, "disc": t.disc, "error": "", "duplicate": false,
                }));
            }
            Err(_) => {
                items.push(json!({
                    "file": rel, "artist": "", "album": "",
                    "title": p.file_stem().unwrap_or_default().to_string_lossy(),
                    "track": 0, "disc": 0, "duplicate": false, "error": "теги не прочитаны",
                }));
            }
        }
    }
    items.sort_by(|a, b| {
        let ka = (
            a["artist"].as_str().unwrap_or("").to_lowercase(),
            a["album"].as_str().unwrap_or("").to_lowercase(),
            a["disc"].as_u64().unwrap_or(0),
            a["track"].as_u64().unwrap_or(0),
            a["title"].as_str().unwrap_or("").to_lowercase(),
        );
        let kb = (
            b["artist"].as_str().unwrap_or("").to_lowercase(),
            b["album"].as_str().unwrap_or("").to_lowercase(),
            b["disc"].as_u64().unwrap_or(0),
            b["track"].as_u64().unwrap_or(0),
            b["title"].as_str().unwrap_or("").to_lowercase(),
        );
        ka.cmp(&kb)
    });
    (items, infos)
}

pub async fn scan(state: &AppState, username: &str, uid: &str) -> UResult<()> {
    let upload = get_upload(state, username, uid)?;
    if upload.status != "receiving" {
        return Ok(());
    }
    set_upload(state, uid, |u| u.status = "scanning".into());
    let bg = state.clone();
    let uid_owned = uid.to_owned();
    tokio::spawn(async move { scan_inner(&bg, &uid_owned).await });
    Ok(())
}

async fn scan_inner(state: &AppState, uid: &str) {
    let root = root_of(state).join(uid);
    let run = scan_inner_steps(state, uid, &root).await;
    if let Err(message) = run {
        tracing::error!("загрузка {uid}: {message}");
        let _ = tokio::fs::remove_dir_all(&root).await;
        let truncated: String = message.chars().take(400).collect();
        set_upload(state, uid, |u| {
            u.status = "failed".into();
            u.current = String::new();
            u.error = truncated;
        });
    }
}

async fn scan_inner_steps(state: &AppState, uid: &str, root: &Path) -> Result<(), String> {
    let mut problems: Vec<String> = Vec::new();
    let mut archives: Vec<PathBuf> = Vec::new();
    if let Ok(entries) = std::fs::read_dir(root) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_file() && is_archive(&p.file_name().unwrap_or_default().to_string_lossy()) {
                archives.push(p);
            }
        }
    }
    archives.sort();
    for archive in &archives {
        let name = archive.file_name().unwrap_or_default().to_string_lossy().into_owned();
        set_upload(state, uid, |u| u.current = name.clone());
        let dest = root.join(format!("{name}.d"));
        let (archive2, dest2) = (archive.clone(), dest.clone());
        let unpacked = tokio::task::spawn_blocking(move || unpack(&archive2, &dest2)).await;
        match unpacked {
            Ok(Ok(())) => {}
            Ok(Err(e)) => problems.push(e),
            Err(e) => problems.push(e.to_string()),
        }
        let _ = std::fs::remove_file(archive);
    }
    let _username = {
        let map = state.uploads.lock().unwrap();
        map.get(uid).map(|u| u.username.clone()).unwrap_or_default()
    };
    let (files, other) = audio_files(root);
    let root_buf = root.to_path_buf();
    let state2 = state.clone();
    let (items, infos, duplicates) = tokio::task::spawn_blocking(move || {
        let (items, infos) = scan_items(&state2.index, &root_buf, &files);
        (items, infos, 0i64)
    })
    .await
    .map_err(|e| e.to_string())?;

    if items.is_empty() {
        let error = if problems.is_empty() {
            "аудиофайлов не найдено".to_string()
        } else {
            problems.join("; ")
        };
        set_upload(state, uid, |u| {
            u.status = "failed".into();
            u.current = String::new();
            u.other = other;
            u.error = error;
        });
        let _ = tokio::fs::remove_dir_all(root).await;
        return Ok(());
    }
    let total = items.len() as i64;
    let joined = problems.join("; ");
    set_upload(state, uid, |u| {
        u.status = "ready".into();
        u.current = String::new();
        u.items = items;
        u.infos = infos;
        u.total = total;
        u.other = other;
        u.error = joined;
        u.duplicates = duplicates;
    });
    Ok(())
}

pub async fn commit(state: &AppState, username: &str, uid: &str, compress: bool) -> UResult<()> {
    let upload = get_upload(state, username, uid)?;
    if upload.status != "ready" {
        return Err(UploadError::Conflict("загрузка не готова".into()));
    }
    set_upload(state, uid, |u| {
        u.status = "importing".into();
        u.done = 0;
        u.failed = 0;
    });
    let bg = state.clone();
    let uid_owned = uid.to_owned();
    tokio::spawn(async move { commit_inner(&bg, &uid_owned, compress).await });
    Ok(())
}

async fn commit_inner(state: &AppState, uid: &str, compress: bool) {
    let root = root_of(state).join(uid);
    let (items, infos, username) = {
        let map = state.uploads.lock().unwrap();
        match map.get(uid) {
            Some(u) => (u.items.clone(), u.infos.clone(), u.username.clone()),
            None => return,
        }
    };
    let files: Vec<PathBuf> = items
        .iter()
        .filter_map(|i| i["file"].as_str().map(|f| root.join(f)))
        .collect();

    // общий исполнитель альбома решается по исходным файлам, до сжатия
    let (db, library_root, upload_dir, artwork_dir, layout) = (
        state.db.clone(),
        state.cfg.library_dir.clone(),
        state.cfg.upload_dir.clone(),
        state.cfg.artwork_dir.clone(),
        state.cfg.storage_layout.clone(),
    );
    let splitter = Splitter::load(&state.cfg.artist_exceptions, &state.cfg.artist_splits);
    let fixes_files = files.clone();
    let fixes = tokio::task::spawn_blocking({
        let (db, library_root, upload_dir, artwork_dir, layout, splitter) =
            (db.clone(), library_root.clone(), upload_dir.clone(), artwork_dir.clone(), layout.clone(), splitter.clone());
        move || {
            let ctx = ImportCtx {
                db: &db,
                root: &library_root,
                upload_dir: &upload_dir,
                artwork_dir: &artwork_dir,
                layout: &layout,
                splitter: &splitter,
            };
            ctx.album_artist_fixes(&fixes_files, None)
        }
    })
    .await
    .unwrap_or_default();

    // перекодирование — не больше двух файлов сразу, раскладка строго по порядку списка
    let semaphore = Arc::new(tokio::sync::Semaphore::new(2));
    let mut transcode_handles: Vec<Option<tokio::task::JoinHandle<Result<PathBuf, String>>>> = Vec::new();
    if compress {
        for file in &files {
            let semaphore = semaphore.clone();
            let ffmpeg = state.cfg.ffmpeg.clone();
            let file = file.clone();
            transcode_handles.push(Some(tokio::spawn(async move {
                let _permit = semaphore.acquire_owned().await.expect("семафор закрыт");
                tokio::task::spawn_blocking(move || transcode::to_library_format(&file, &ffmpeg))
                    .await
                    .map_err(|e| e.to_string())?
                    .map_err(|e| e.to_string())
            })));
        }
    } else {
        transcode_handles = files.iter().map(|_| None).collect();
    }

    let mut transcode_handles = transcode_handles;
    let mut errors: Vec<String> = Vec::new();
    let (mut done, mut failed) = (0i64, 0i64);
    for (position, item) in items.iter().enumerate() {
        let title = item["title"].as_str().unwrap_or("").to_owned();
        let file_rel = item["file"].as_str().unwrap_or("").to_owned();
        set_upload(state, uid, |u| u.current = title.clone());
        let attempt: Result<(), String> = async {
            let mut src = root.join(&file_rel);
            let info = infos.get(&file_rel).cloned().or_else(|| state.index.file_info(&src));
            let extra = fixes.get(&src).cloned();
            if let Some(handle) = transcode_handles.get_mut(position).and_then(|o| o.as_mut()) {
                src = handle.await.map_err(|e| e.to_string())??;
            }
            let (db, library_root, upload_dir, artwork_dir, layout) =
                (state.db.clone(), state.cfg.library_dir.clone(), state.cfg.upload_dir.clone(), state.cfg.artwork_dir.clone(), state.cfg.storage_layout.clone());
            let splitter = Splitter::load(&state.cfg.artist_exceptions, &state.cfg.artist_splits);
            let extra2 = extra.clone();
            let result = tokio::task::spawn_blocking(move || {
                let ctx = ImportCtx {
                    db: &db,
                    root: &library_root,
                    upload_dir: &upload_dir,
                    artwork_dir: &artwork_dir,
                    layout: &layout,
                    splitter: &splitter,
                };
                ctx.import_file(&src, true, false, false, extra2.as_ref(), None)
            })
            .await
            .map_err(|e| e.to_string())?;
            match result {
                Ok(_) => {
                    if let Some(info) = &info {
                        state.index.add(&info.0, &info.1, &info.2);
                    }
                    Ok(())
                }
                Err(ImportError::AlreadyThere) => Err("уже есть".to_string()),
                Err(ImportError::Failed(e)) => Err(e.to_string()),
            }
        }
        .await;
        match attempt {
            Ok(()) => {
                done += 1;
                set_upload(state, uid, |u| u.done = done);
            }
            Err(e) => {
                tracing::warn!("загрузка {uid}: {file_rel}: {e}");
                errors.push(format!("{title}: {e}"));
                failed += 1;
                set_upload(state, uid, |u| u.failed = failed);
            }
        }
    }

    let _ = tokio::fs::remove_dir_all(&root).await;
    if done > 0 {
        if let Some(creds) = state.activity.creds(&username).await {
            crate::routes::tag_edit::rescan(state, &creds).await;
        }
    }
    let joined: String = errors.join("; ").chars().take(400).collect();
    let final_status = if done > 0 { "done" } else { "failed" };
    set_upload(state, uid, |u| {
        u.status = final_status.into();
        u.current = String::new();
        u.items = Vec::new();
        u.infos = HashMap::new();
        u.error = joined;
    });
}

pub async fn cancel(state: &AppState, username: &str, uid: &str) -> UResult<()> {
    let upload = get_upload(state, username, uid)?;
    if upload.status == "scanning" || upload.status == "importing" {
        return Err(UploadError::Conflict("сейчас загрузку нельзя отменить".into()));
    }
    state.uploads.lock().unwrap().shift_remove(uid);
    let _ = tokio::fs::remove_dir_all(root_of(state).join(uid)).await;
    state.activity.touch();
    Ok(())
}

pub fn clear_finished(state: &AppState, username: &str) {
    let mut map = state.uploads.lock().unwrap();
    map.retain(|_, u| !(u.username == username && (u.status == "done" || u.status == "failed")));
    drop(map);
    state.activity.touch();
}

/// Брошенные загрузки занимают место на диске: через 3 дня они удаляются.
pub async fn purge_abandoned(state: &AppState) -> i64 {
    let limit = now_ms() - KEEP_MS;
    let old: Vec<String> = {
        let map = state.uploads.lock().unwrap();
        map.values()
            .filter(|u| u.updated_at < limit && u.status != "scanning" && u.status != "importing")
            .map(|u| u.id.clone())
            .collect()
    };
    for uid in &old {
        state.uploads.lock().unwrap().shift_remove(uid);
        let _ = tokio::fs::remove_dir_all(root_of(state).join(uid)).await;
    }
    if !old.is_empty() {
        state.activity.touch();
    }
    old.len() as i64
}

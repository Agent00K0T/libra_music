//! Скачивание по ссылке и подписки на авторов (порт личного обработчика `libra_musicdl`).
//!
//! Это приватная связка только для своего сервера: качает и пополняет свой архив
//! внешний бот music-dl, сюда приходят ответы по callback, затем файлы раскладываются
//! по библиотеке. Публичным плагином это не является и не планируется.

use std::{
    collections::HashSet,
    path::{Path, PathBuf},
    sync::OnceLock,
    time::{Duration, SystemTime, UNIX_EPOCH},
};

use chrono::{DateTime, NaiveDate};
use regex::Regex;
use rusqlite::{params, OptionalExtension as _};
use serde_json::{json, Map, Value};

use crate::{
    artists::Splitter,
    config::Config,
    error::{ApiError, ApiResult},
    import::ImportCtx,
    library::AUDIO_EXTS,
    musicdl::{MusicDl, MusicDlError},
    state::AppState,
    tags,
    transcode,
    util::{now_secs, random_hex, token_urlsafe},
};

const KEEP_JOBS: i64 = 100;
const NEW_RELEASE_DAYS: i64 = 7;
const RETRY_AFTER_SEC: u64 = 3600;
const RETRIES: i64 = 3;
const HOSTS: [&str; 7] = [
    "youtube.com", "youtu.be", "soundcloud.com", "bandcamp.com", "vk.com", "vk.ru", "apple.com",
];

#[derive(Clone)]
pub struct DownloadsCfg {
    pub stage: PathBuf,
    pub core_url: String,
    pub ffmpeg: String,
    pub api: MusicDl,
}

impl DownloadsCfg {
    pub fn new(cfg: &Config) -> Result<Self, MusicDlError> {
        let stage = cfg.dl_dir.join("stage");
        std::fs::create_dir_all(&stage).map_err(|e| MusicDlError(e.to_string()))?;
        Ok(DownloadsCfg {
            stage,
            core_url: cfg.core_url.trim_end_matches('/').to_string(),
            ffmpeg: cfg.ffmpeg.clone(),
            api: MusicDl::new(&cfg.musicdl_url, &cfg.musicdl_token)?,
        })
    }
}

fn bad(message: &str) -> ApiError {
    ApiError::BadRequest(message.to_string())
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

fn host_of(url: &str) -> String {
    url::Url::parse(url)
        .ok()
        .and_then(|u| u.host_str().map(str::to_owned))
        .unwrap_or_default()
        .to_lowercase()
}

pub fn check_url(url: &str) -> ApiResult<String> {
    let url = url.trim();
    let parsed = url::Url::parse(url).map_err(|_| bad("нужна ссылка, начинающаяся с https://"))?;
    if parsed.scheme() != "http" && parsed.scheme() != "https" {
        return Err(bad("нужна ссылка, начинающаяся с https://"));
    }
    let host = host_of(url);
    if !HOSTS.iter().any(|d| host == *d || host.ends_with(&format!(".{d}"))) {
        return Err(bad("поддерживаются YouTube, SoundCloud, Bandcamp, VK и Apple Music"));
    }
    Ok(url.to_owned())
}

pub fn check_subscription_url(url: &str) -> ApiResult<String> {
    let url = check_url(url)?;
    let parsed = url::Url::parse(&url).map_err(|_| bad("нужна ссылка, начинающаяся с https://"))?;
    let host = host_of(&url);
    let path = parsed.path();
    if host.ends_with("youtube.com") || host.ends_with("youtu.be") {
        static RE: OnceLock<Regex> = OnceLock::new();
        let re = RE.get_or_init(|| Regex::new(r"^/(channel|browse|c|user)/[\w.-]+/?$|^/@[\w.-]+/?$").unwrap());
        if !re.is_match(path) {
            return Err(bad(
                "на YouTube подписка — на канал или исполнителя: ссылка вида https://music.youtube.com/channel/… или https://youtube.com/@…",
            ));
        }
    }
    if host.ends_with("vk.com") || host.ends_with("vk.ru") {
        static RE: OnceLock<Regex> = OnceLock::new();
        let re = RE.get_or_init(|| Regex::new(r"^/(music/)?artist/[\w.-]+/?$").unwrap());
        if !re.is_match(path) {
            return Err(bad("в VK подписка — на официального автора: ссылка вида https://vk.com/artist/…"));
        }
    }
    Ok(url)
}

fn is_apple(url: &str) -> bool {
    host_of(url).ends_with("apple.com")
}

#[derive(Clone)]
struct Job {
    id: String,
    username: String,
    url: String,
    remote_id: String,
    subscription: String,
    status: String,
    title: String,
    done: i64,
    total: i64,
    error: String,
    skipped: i64,
    attempts: i64,
    retry_at: i64,
    token: String,
    created_at: i64,
    updated_at: i64,
}

impl Job {
    fn public(&self) -> Value {
        json!({
            "id": self.id, "url": self.url, "status": self.status, "title": self.title,
            "done": self.done, "total": self.total, "skipped": self.skipped,
            "error": self.error, "created_at": self.created_at, "updated_at": self.updated_at,
        })
    }
}

const JOB_COLUMNS: &str = "id, username, url, remote_id, subscription, status, title, done, total, \
    error, skipped, attempts, retry_at, token, created_at, updated_at";

fn job_from_row(r: &rusqlite::Row<'_>) -> rusqlite::Result<Job> {
    Ok(Job {
        id: r.get(0)?,
        username: r.get(1)?,
        url: r.get(2)?,
        remote_id: r.get(3)?,
        subscription: r.get(4)?,
        status: r.get(5)?,
        title: r.get(6)?,
        done: r.get(7)?,
        total: r.get(8)?,
        error: r.get(9)?,
        skipped: r.get(10)?,
        attempts: r.get(11)?,
        retry_at: r.get(12)?,
        token: r.get(13)?,
        created_at: r.get(14)?,
        updated_at: r.get(15)?,
    })
}

async fn read_job(state: &AppState, jid: &str) -> ApiResult<Option<Job>> {
    let jid = jid.to_owned();
    state
        .db
        .call(move |c| {
            c.query_row(&format!("SELECT {JOB_COLUMNS} FROM dl_jobs WHERE id=?1"), [&jid], job_from_row)
                .optional()
        })
        .await
}

#[derive(Clone)]
enum DbVal {
    S(String),
    I(i64),
}

async fn set_job(state: &AppState, jid: &str, fields: Vec<(&'static str, DbVal)>) -> ApiResult<()> {
    let assignments: Vec<String> = fields.iter().map(|(name, _)| format!("{name}=?")).collect();
    let sql = format!("UPDATE dl_jobs SET {}, updated_at=? WHERE id=?", assignments.join(", "));
    let jid = jid.to_owned();
    state
        .db
        .call(move |c| {
            let mut values: Vec<rusqlite::types::Value> = fields
                .into_iter()
                .map(|(_, v)| match v {
                    DbVal::S(s) => rusqlite::types::Value::Text(s),
                    DbVal::I(i) => rusqlite::types::Value::Integer(i),
                })
                .collect();
            values.push(rusqlite::types::Value::Integer(now_ms()));
            values.push(rusqlite::types::Value::Text(jid));
            let params: Vec<&dyn rusqlite::ToSql> = values.iter().map(|v| v as &dyn rusqlite::ToSql).collect();
            c.execute(&sql, params.as_slice())?;
            Ok(())
        })
        .await?;
    state.activity.touch();
    Ok(())
}

fn cfg_of(state: &AppState) -> ApiResult<DownloadsCfg> {
    state
        .downloads
        .clone()
        .ok_or_else(|| ApiError::Unavailable("Скачивание по ссылкам не настроено на сервере".into()))
}

async fn submit(state: &AppState, jid: String, url: String, token: String) {
    let Ok(cfg) = cfg_of(state) else { return };
    match cfg
        .api
        .submit(&url, &format!("{}/api/internal/downloads/{jid}", cfg.core_url), &token)
        .await
    {
        Ok(remote) => {
            let _ = set_job(state, &jid, vec![("remote_id", DbVal::S(remote))]).await;
        }
        Err(e) => fail(state, &jid, &format!("music-dl недоступен: {e}")).await,
    }
}

async fn retry_later(state: &AppState, jid: &str) -> bool {
    let Some(job) = read_job(state, jid).await.ok().flatten() else { return false };
    if job.attempts >= RETRIES {
        return false;
    }
    let at = now_ms() + (RETRY_AFTER_SEC * 1000) as i64;
    let jid_owned = jid.to_owned();
    let _ = state
        .db
        .call(move |c| {
            c.execute("UPDATE dl_jobs SET retry_at=?1 WHERE id=?2", params![at, jid_owned])?;
            Ok(())
        })
        .await;
    let bg = state.clone();
    let jid_owned = jid.to_owned();
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_secs(RETRY_AFTER_SEC)).await;
        retry_job_boxed(bg, jid_owned).await;
    });
    true
}

/// Повтор задания в коробке: разрывает цикл типов между взаимно вызывающими async-функциями.
fn retry_job_boxed(state: AppState, jid: String) -> std::pin::Pin<Box<dyn std::future::Future<Output = ()> + Send>> {
    Box::pin(async move { retry_job(&state, &jid).await })
}

async fn retry_note(state: &AppState, jid: &str) -> String {
    let attempts = read_job(state, jid).await.ok().flatten().map(|j| j.attempts).unwrap_or(0);
    format!("повтор через час (попытка {} из {RETRIES})", attempts + 1)
}

async fn fail(state: &AppState, jid: &str, error: &str) {
    let mut message = error.to_owned();
    if retry_later(state, jid).await {
        message = format!("{error} — {}", retry_note(state, jid).await);
    }
    let truncated: String = message.chars().take(400).collect();
    let _ = set_job(
        state,
        jid,
        vec![("status", DbVal::S("failed".into())), ("error", DbVal::S(truncated))],
    )
    .await;
}

async fn retry_job(state: &AppState, jid: &str) {
    let Some(job) = read_job(state, jid).await.ok().flatten() else { return };
    if job.retry_at == 0 {
        return;
    }
    let jid_owned = jid.to_owned();
    let _ = state
        .db
        .call(move |c| {
            c.execute(
                "UPDATE dl_jobs SET retry_at=0, attempts=attempts+1, remote_id='' WHERE id=?1",
                [&jid_owned],
            )?;
            Ok(())
        })
        .await;
    let _ = set_job(state, jid, vec![("status", DbVal::S("queued".into())), ("error", DbVal::S(String::new()))]).await;
    let bg = state.clone();
    let url = job.url.clone();
    let token = job.token.clone();
    let jid2 = jid.to_owned();
    tokio::spawn(async move { submit(&bg, jid2, url, token).await });
}

pub async fn enqueue(state: &AppState, username: &str, url: &str, subscription: &str, title: &str) -> ApiResult<Value> {
    let _ = cfg_of(state)?;
    let jid = random_hex(16);
    let token = token_urlsafe(24);
    let now = now_ms();
    let (j, u, url_owned, sub, ttl, tok) = (
        jid.clone(),
        username.to_owned(),
        url.to_owned(),
        subscription.to_owned(),
        title.to_owned(),
        token.clone(),
    );
    state
        .db
        .call(move |c| {
            c.execute(
                "INSERT INTO dl_jobs(id, username, url, kind, subscription, status, title, done, total, error, token, created_at, updated_at) \
                 VALUES (?1,?2,?3,'download',?4,'queued',?5,0,0,'',?6,?7,?7)",
                params![j, u, url_owned, sub, ttl, tok, now],
            )?;
            Ok(())
        })
        .await?;
    state.activity.touch();
    let bg = state.clone();
    let (jid_bg, url_bg) = (jid.clone(), url.to_owned());
    tokio::spawn(async move { submit(&bg, jid_bg, url_bg, token).await });
    let job = read_job(state, &jid).await?;
    job.map(|j| j.public())
        .ok_or_else(|| ApiError::Internal("задание не найдено".into()))
}

pub async fn jobs(state: &AppState, username: &str) -> ApiResult<Vec<Value>> {
    let username = username.to_owned();
    state
        .db
        .call(move |c| {
            let mut stmt = c.prepare(
                &format!(
                    "SELECT {JOB_COLUMNS} FROM dl_jobs WHERE username=?1 ORDER BY \
                     CASE status WHEN 'running' THEN 0 WHEN 'importing' THEN 1 WHEN 'queued' THEN 2 ELSE 3 END, \
                     CASE WHEN status IN ('done','failed') THEN -updated_at ELSE created_at END, rowid LIMIT ?2"
                ),
            )?;
            let rows = stmt.query_map(params![username, KEEP_JOBS], job_from_row)?;
            Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?.iter().map(Job::public).collect())
        })
        .await
}

pub async fn job_counts(state: &AppState, username: &str) -> ApiResult<Map<String, Value>> {
    let username = username.to_owned();
    state
        .db
        .call(move |c| {
            let mut stmt = c.prepare("SELECT status, COUNT(*) FROM dl_jobs WHERE username=?1 GROUP BY status")?;
            let rows = stmt.query_map([&username], |r| Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?)))?;
            let mut out = Map::new();
            for row in rows {
                let (status, n) = row?;
                out.insert(status, json!(n));
            }
            Ok(out)
        })
        .await
}

pub async fn clear_finished(state: &AppState, username: &str) -> ApiResult<()> {
    let username = username.to_owned();
    state
        .db
        .call(move |c| {
            c.execute(
                "DELETE FROM dl_jobs WHERE username=?1 AND status IN ('done','failed') AND retry_at=0",
                [&username],
            )?;
            Ok(())
        })
        .await?;
    state.activity.touch();
    Ok(())
}

pub enum ReportError {
    BadToken,
    Api(ApiError),
}

fn constant_time_eq(a: &str, b: &str) -> bool {
    let (a, b) = (a.as_bytes(), b.as_bytes());
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for i in 0..a.len() {
        diff |= a[i] ^ b[i];
    }
    diff == 0
}

pub async fn report(state: &AppState, jid: &str, token: &str, body: &Value) -> Result<(), ReportError> {
    let cfg = cfg_of(state).map_err(ReportError::Api)?;
    let job = read_job(state, jid).await.map_err(ReportError::Api)?;
    let Some(job) = job else { return Err(ReportError::BadToken) };
    if !constant_time_eq(&job.token, token) {
        return Err(ReportError::BadToken);
    }
    if ["done", "failed", "importing"].contains(&job.status.as_str()) {
        return Ok(()); // повтор ответа: дважды разбирать файлы нельзя
    }
    let status = body.get("status").and_then(Value::as_str).unwrap_or("").to_owned();
    let title = body
        .get("title")
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .unwrap_or(&job.title)
        .to_owned();
    let remote = body
        .get("id")
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .unwrap_or(&job.remote_id)
        .to_owned();
    let done = body.get("done").and_then(Value::as_i64).unwrap_or(job.done);
    let total = body.get("total").and_then(Value::as_i64).unwrap_or(job.total);
    let error: String = body
        .get("error")
        .and_then(Value::as_str)
        .unwrap_or("")
        .chars()
        .take(500)
        .collect();
    match status.as_str() {
        "finished" => {
            set_job(
                state,
                jid,
                vec![
                    ("status", DbVal::S("importing".into())),
                    ("title", DbVal::S(title)),
                    ("done", DbVal::I(done)),
                    ("total", DbVal::I(total)),
                    ("error", DbVal::S(error.clone())),
                    ("remote_id", DbVal::S(remote.clone())),
                ],
            )
            .await
            .map_err(ReportError::Api)?;
            let bg = state.clone();
            let (jid, remote, username, url) = (jid.to_owned(), remote, job.username.clone(), job.url.clone());
            let skip_owned = !job.subscription.is_empty();
            tokio::spawn(async move {
                take_files(&bg, jid, remote, username, error, skip_owned, url, total).await;
            });
        }
        "failed" => {
            set_job(
                state,
                jid,
                vec![("title", DbVal::S(title)), ("remote_id", DbVal::S(remote.clone()))],
            )
            .await
            .map_err(ReportError::Api)?;
            fail(state, jid, if error.is_empty() { "не удалось скачать" } else { &error }).await;
            let api = cfg.api.clone();
            tokio::spawn(async move { api.delete(&remote).await });
        }
        "running" => {
            set_job(
                state,
                jid,
                vec![
                    ("status", DbVal::S("running".into())),
                    ("title", DbVal::S(title)),
                    ("done", DbVal::I(done)),
                    ("total", DbVal::I(total)),
                    ("remote_id", DbVal::S(remote)),
                ],
            )
            .await
            .map_err(ReportError::Api)?;
        }
        _ => {}
    }
    Ok(())
}

fn name_singles(stage: &Path) {
    let Ok(entries) = std::fs::read_dir(stage) else { return };
    for entry in entries.flatten() {
        let path = entry.path();
        if !path.is_file() {
            continue;
        }
        let ext = path
            .extension()
            .map(|e| format!(".{}", e.to_string_lossy().to_lowercase()))
            .unwrap_or_default();
        if !AUDIO_EXTS.contains(&ext.as_str()) {
            continue;
        }
        if let Ok(t) = tags::read_tags(&path) {
            let name = if !t.title.trim().is_empty() {
                t.title.trim().to_owned()
            } else {
                path.file_stem().unwrap_or_default().to_string_lossy().into_owned()
            };
            if t.album.trim().is_empty() && !name.trim().is_empty() {
                let mut changes = Map::new();
                changes.insert("album".into(), json!(name));
                if let Err(e) = tags::write_tags(&path, &changes) {
                    tracing::info!("альбом сингла {}: {e}", path.file_name().unwrap_or_default().to_string_lossy());
                }
            }
        }
    }
}

fn soundcloud_profile_singles(stage: &Path, url: &str, title: &str) -> ApiResult<()> {
    let host = host_of(url);
    if !(host == "soundcloud.com" || host.ends_with(".soundcloud.com")) || !title.ends_with(" (All)") {
        return Ok(());
    }
    for entry in std::fs::read_dir(stage).map_err(|e| ApiError::Internal(e.to_string()))?.flatten() {
        let path = entry.path();
        if !path.is_file() {
            continue;
        }
        let ext = path
            .extension()
            .map(|e| format!(".{}", e.to_string_lossy().to_lowercase()))
            .unwrap_or_default();
        if !AUDIO_EXTS.contains(&ext.as_str()) {
            continue;
        }
        let t = tags::read_tags(&path)?;
        let name = if !t.title.trim().is_empty() {
            t.title.trim().to_owned()
        } else {
            path.file_stem().unwrap_or_default().to_string_lossy().into_owned()
        };
        if t.album == title && !name.is_empty() {
            let mut changes = Map::new();
            changes.insert("album".into(), json!(name));
            changes.insert("track".into(), json!(1));
            changes.insert("disc".into(), json!(0));
            tags::write_tags(&path, &changes)?;
        }
    }
    Ok(())
}

async fn release_tracks(state: &AppState, cfg: &DownloadsCfg, url: &str) -> (Vec<Value>, u32) {
    if !is_apple(url) {
        return (Vec::new(), 0);
    }
    let _ = state;
    match cfg.api.release_info(url).await {
        Ok(info) => {
            let year = parse_date(info.get("date"))
                .map(|d| d.format("%Y").to_string().parse::<u32>().unwrap_or(0))
                .unwrap_or(0);
            let tracks = info
                .get("tracks")
                .and_then(Value::as_array)
                .cloned()
                .unwrap_or_default();
            (tracks, year)
        }
        Err(e) => {
            tracing::info!("релиз {url}: {e}");
            (Vec::new(), 0)
        }
    }
}

fn fill_missing_year(stage: &Path, year: u32) {
    if year == 0 {
        return;
    }
    let Ok(entries) = std::fs::read_dir(stage) else { return };
    for entry in entries.flatten() {
        let path = entry.path();
        if !path.is_file() {
            continue;
        }
        let ext = path
            .extension()
            .map(|e| format!(".{}", e.to_string_lossy().to_lowercase()))
            .unwrap_or_default();
        if !AUDIO_EXTS.contains(&ext.as_str()) {
            continue;
        }
        if let Ok(t) = tags::read_tags(&path) {
            if t.year == 0 {
                let mut changes = Map::new();
                changes.insert("year".into(), json!(year));
                if let Err(e) = tags::write_tags(&path, &changes) {
                    tracing::info!("дата релиза {}: {e}", path.file_name().unwrap_or_default().to_string_lossy());
                }
            }
        }
    }
}

async fn take_files(
    state: &AppState,
    jid: String,
    remote: String,
    username: String,
    partial: String,
    skip_owned: bool,
    url: String,
    total: i64,
) {
    let Ok(cfg) = cfg_of(state) else { return };
    let stage = cfg.stage.join(&jid);
    match take_files_inner(state, &cfg, &jid, &remote, &username, &partial, skip_owned, &url, total, &stage).await {
        Ok(()) => {}
        Err(message) => {
            let _ = std::fs::remove_dir_all(&stage);
            fail(state, &jid, &message).await;
        }
    }
}

#[allow(clippy::too_many_arguments)]
async fn take_files_inner(
    state: &AppState,
    cfg: &DownloadsCfg,
    jid: &str,
    remote: &str,
    username: &str,
    partial: &str,
    skip_owned: bool,
    url: &str,
    total: i64,
    stage: &Path,
) -> Result<(), String> {
    let not_received = |e: String| format!("файлы не получены: {e}");
    std::fs::create_dir_all(stage).map_err(|e| not_received(e.to_string()))?;
    let mut skipped: i64 = 0;
    let mut added: Vec<(Vec<String>, String, String)> = Vec::new();
    if skip_owned {
        state.index.refresh(state, username).await;
    }
    let names = cfg.api.files(remote).await.map_err(|e| not_received(e.to_string()))?;
    for name in &names {
        let file_name = Path::new(name).file_name().unwrap_or_default().to_string_lossy().into_owned();
        let dest = stage.join(&file_name);
        cfg.api.fetch(remote, name, &dest).await.map_err(|e| not_received(e.to_string()))?;
        let ext = dest
            .extension()
            .map(|e| format!(".{}", e.to_string_lossy().to_lowercase()))
            .unwrap_or_default();
        if AUDIO_EXTS.contains(&ext.as_str()) || ext == ".mka" || ext == ".webm" {
            let info = if skip_owned { state.index.file_info(&dest) } else { None };
            if let Some(info) = &info {
                if state.index.has(&info.0, &info.1, &info.2) {
                    let _ = std::fs::remove_file(&dest);
                    skipped += 1;
                    continue;
                }
                added.push(info.clone());
            }
            let ffmpeg = cfg.ffmpeg.clone();
            let dest_clone = dest.clone();
            let converted = tokio::task::spawn_blocking(move || transcode::to_library_format(&dest_clone, &ffmpeg)).await;
            match converted {
                Ok(Ok(_)) => {}
                Ok(Err(e)) => return Err(not_received(e.to_string())),
                Err(e) => return Err(not_received(e.to_string())),
            }
        }
    }
    // Для любых одиночных треков без названия альбома подставляем название самого трека.
    name_singles(stage);
    let job_title = read_job(state, jid)
        .await
        .ok()
        .flatten()
        .map(|j| j.title)
        .unwrap_or_default();
    soundcloud_profile_singles(stage, url, &job_title).map_err(|e| e.to_string())?;

    let (tracks, release_year) = release_tracks(state, cfg, url).await;
    fill_missing_year(stage, release_year);
    let release: Vec<String> = tracks
        .iter()
        .filter_map(|t| t.get("artist").and_then(Value::as_str).filter(|s| !s.is_empty()).map(str::to_owned))
        .collect();

    let (db, root, upload_dir, artwork_dir, layout) = (
        state.db.clone(),
        state.cfg.library_dir.clone(),
        state.cfg.upload_dir.clone(),
        state.cfg.artwork_dir.clone(),
        state.cfg.storage_layout.clone(),
    );
    let splitter = Splitter::load(&state.cfg.artist_exceptions, &state.cfg.artist_splits);
    let stage_owned = stage.to_path_buf();
    let release_opt = if release.is_empty() { None } else { Some(release) };
    let results = tokio::task::spawn_blocking(move || {
        let ctx = ImportCtx {
            db: &db,
            root: &root,
            upload_dir: &upload_dir,
            artwork_dir: &artwork_dir,
            layout: &layout,
            splitter: &splitter,
        };
        ctx.import_dir(&stage_owned, true, release_opt.as_deref())
    })
    .await
    .map_err(|e| e.to_string())?;

    if let Some(creds) = state.activity.creds(username).await {
        crate::routes::tag_edit::rescan(state, &creds).await;
    }
    // В фоне сверяем скачанные альбомы со страницей Apple Music и забираем анимированную обложку
    let mut seen_albums: HashSet<(String, String)> = HashSet::new();
    for r in &results {
        if !r.get("ok").and_then(Value::as_bool).unwrap_or(false) {
            continue;
        }
        let Some(rel) = r.get("path").and_then(Value::as_str) else { continue };
        let abs = state.cfg.library_dir.join(rel);
        let Ok(t) = tags::read_tags(&abs) else { continue };
        if t.album.trim().is_empty() {
            continue;
        }
        let artist = if !t.album_artist.trim().is_empty() {
            t.album_artist.trim().to_owned()
        } else {
            t.artists.first().cloned().unwrap_or_default()
        };
        seen_albums.insert((artist, t.album.trim().to_owned()));
    }
    if !seen_albums.is_empty() {
        let bg = state.clone();
        let user_bg = username.to_owned();
        let url_bg = url.to_owned();
        tokio::spawn(async move {
            for (artist, album) in seen_albums {
                if let Err(e) = crate::routes::apple::try_import_animated_cover(&bg, &user_bg, &url_bg, &artist, &album).await {
                    tracing::debug!("анимированная обложка для «{artist} — {album}» пропущена: {e}");
                }
            }
        });
    }
    let good = results.iter().filter(|r| r.get("ok").and_then(Value::as_bool).unwrap_or(false)).count() as i64;
    skipped += results.iter().filter(|r| r.get("dup").and_then(Value::as_bool).unwrap_or(false)).count() as i64;
    for info in &added {
        state.index.add(&info.0, &info.1, &info.2);
    }
    let have = good + skipped;
    let expected = (tracks.len() as i64).max(total).max(have);
    if good > 0 || skipped > 0 {
        let missing = expected > have || (!partial.is_empty() && tracks.is_empty());
        let error = if missing {
            if retry_later(state, jid).await {
                format!("скачалось не всё, {}", retry_note(state, jid).await)
            } else {
                "скачалось не всё".to_string()
            }
        } else {
            String::new()
        };
        set_job(
            state,
            jid,
            vec![
                ("status", DbVal::S("done".into())),
                ("done", DbVal::I(if missing { have } else { good })),
                ("total", DbVal::I(expected)),
                ("skipped", DbVal::I(skipped)),
                ("error", DbVal::S(error)),
            ],
        )
        .await
        .map_err(|e| e.to_string())?;
    } else {
        let first_error = results.first().and_then(|r| r.get("error")).and_then(Value::as_str).unwrap_or("");
        let message = if first_error.is_empty() { "файлов не получено" } else { first_error };
        fail(state, jid, message).await;
    }
    cfg.api.delete(remote).await;
    Ok(())
}

/// Повторы и прерванная раскладка после перезапуска службы.
pub async fn resume(state: &AppState) {
    if cfg_of(state).is_err() {
        return;
    }
    let now = now_ms();
    let retries: Vec<(String, i64)> = state
        .db
        .call(|c| {
            let mut stmt = c.prepare("SELECT id, retry_at FROM dl_jobs WHERE retry_at>0")?;
            let rows = stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?)))?;
            rows.collect::<rusqlite::Result<Vec<_>>>()
        })
        .await
        .unwrap_or_default();
    for (jid, retry_at) in retries {
        let delay = ((retry_at - now).max(0) as u64) / 1000;
        let bg = state.clone();
        tokio::spawn(async move {
            tokio::time::sleep(Duration::from_secs(delay)).await;
            retry_job(&bg, &jid).await;
        });
    }
    let importing: Vec<Job> = state
        .db
        .call(|c| {
            let mut stmt = c.prepare(&format!(
                "SELECT {JOB_COLUMNS} FROM dl_jobs WHERE status='importing' AND remote_id<>''"
            ))?;
            let rows = stmt.query_map([], job_from_row)?;
            rows.collect::<rusqlite::Result<Vec<_>>>()
        })
        .await
        .unwrap_or_default();
    for job in importing {
        tracing::info!("задание {}: раскладка прервана перезапуском — заново", job.id);
        let bg = state.clone();
        let (jid, remote, username, error, skip_owned, url, total) = (
            job.id.clone(),
            job.remote_id.clone(),
            job.username.clone(),
            job.error.clone(),
            !job.subscription.is_empty(),
            job.url.clone(),
            job.total,
        );
        tokio::spawn(async move {
            take_files(&bg, jid, remote, username, error, skip_owned, url, total).await;
        });
    }
}

// ------------------------------------------------------------ подписки

#[derive(Clone)]
struct Sub {
    id: String,
    username: String,
    url: String,
    title: String,
    seen: String,
    last_checked: i64,
    new_total: i64,
    baseline_done: i64,
    artist_id: String,
    backfill: i64,
    error: String,
}

impl Sub {
    fn public(&self) -> Value {
        let known = serde_json::from_str::<Value>(&self.seen)
            .ok()
            .and_then(|v| v.as_array().map(|a| a.len() as i64))
            .unwrap_or(0);
        json!({
            "id": self.id, "url": self.url, "title": self.title, "artist_id": self.artist_id,
            "last_checked": self.last_checked, "known": known, "new_total": self.new_total,
            "ready": self.baseline_done != 0, "backfill": self.backfill != 0, "error": self.error,
        })
    }
}

const SUB_COLUMNS: &str =
    "id, username, url, title, seen, last_checked, new_total, baseline_done, artist_id, backfill, error";

fn sub_from_row(r: &rusqlite::Row<'_>) -> rusqlite::Result<Sub> {
    Ok(Sub {
        id: r.get(0)?,
        username: r.get(1)?,
        url: r.get(2)?,
        title: r.get(3)?,
        seen: r.get(4)?,
        last_checked: r.get(5)?,
        new_total: r.get(6)?,
        baseline_done: r.get(7)?,
        artist_id: r.get(8)?,
        backfill: r.get(9)?,
        error: r.get(10)?,
    })
}

async fn read_subs(state: &AppState, username: &str) -> ApiResult<Vec<Sub>> {
    let username = username.to_owned();
    state
        .db
        .call(move |c| {
            let mut stmt = c.prepare(&format!("SELECT {SUB_COLUMNS} FROM subscriptions WHERE username=?1 ORDER BY created_at DESC"))?;
            let rows = stmt.query_map([&username], sub_from_row)?;
            rows.collect::<rusqlite::Result<Vec<_>>>()
        })
        .await
}

pub async fn subscriptions_list(state: &AppState, username: &str) -> ApiResult<Vec<Value>> {
    Ok(read_subs(state, username).await?.iter().map(Sub::public).collect())
}

async fn taken(state: &AppState, username: &str, url: &str, except_sid: &str) -> ApiResult<bool> {
    let (username, url, except_sid) = (username.to_owned(), url.to_owned(), except_sid.to_owned());
    state
        .db
        .call(move |c| {
            Ok(c.query_row(
                "SELECT id FROM subscriptions WHERE username=?1 AND url=?2 AND id<>?3",
                params![username, url, except_sid],
                |r| r.get::<_, String>(0),
            )
            .optional()?
            .is_some())
        })
        .await
}

pub async fn subscribe(
    state: &AppState,
    username: &str,
    url: &str,
    backfill: bool,
    artist_id: &str,
    title: &str,
) -> ApiResult<Value> {
    let _ = cfg_of(state)?;
    let url = check_subscription_url(url)?;
    if taken(state, username, &url, "").await? {
        return Err(bad("такая подписка уже есть"));
    }
    let sid = random_hex(16);
    let now = now_ms();
    let (sid2, username2, title2) = (sid.clone(), username.to_owned(), if title.is_empty() { url.clone() } else { title.to_owned() });
    let artist2 = artist_id.to_owned();
    state
        .db
        .call(move |c| {
            c.execute(
                "INSERT INTO subscriptions(id, username, url, title, seen, last_checked, new_total, baseline_done, artist_id, backfill, created_at) \
                 VALUES (?1,?2,?3,?4,'[]',0,0,0,?5,?6,?7)",
                params![sid2, username2, url, title2, artist2, i64::from(backfill), now],
            )?;
            Ok(())
        })
        .await?;
    spawn_check(state.clone(), sid.clone());
    state.activity.touch();
    let list = subscriptions_list(state, username).await?;
    list.into_iter()
        .find(|s| s["id"] == sid)
        .ok_or_else(|| ApiError::Internal("подписка не найдена".into()))
}

pub enum SubError {
    NotFound,
    Api(ApiError),
}

impl From<ApiError> for SubError {
    fn from(e: ApiError) -> Self {
        SubError::Api(e)
    }
}

impl From<SubError> for ApiError {
    fn from(e: SubError) -> Self {
        match e {
            SubError::NotFound => ApiError::NotFound("подписка не найдена".into()),
            SubError::Api(e) => e,
        }
    }
}

pub async fn update_subscription(
    state: &AppState,
    username: &str,
    sid: &str,
    url: &str,
    backfill: bool,
) -> Result<Value, SubError> {
    let _ = cfg_of(state)?;
    let url = check_subscription_url(url)?;
    if taken(state, username, &url, sid).await? {
        return Err(SubError::Api(bad("такая подписка уже есть")));
    }
    let (username2, sid2) = (username.to_owned(), sid.to_owned());
    let existing_title: Option<String> = state
        .db
        .call(move |c| {
            c.query_row(
                "SELECT title FROM subscriptions WHERE username=?1 AND id=?2",
                params![username2, sid2],
                |r| r.get::<_, String>(0),
            )
            .optional()
        })
        .await?;
    let Some(existing_title) = existing_title else {
        return Err(SubError::NotFound);
    };
    let has_artist = read_subs(state, username)
        .await
        .map_err(SubError::Api)?
        .iter()
        .find(|s| s.id == sid)
        .is_some_and(|s| !s.artist_id.is_empty());
    let new_title = if has_artist { existing_title } else { url.clone() };
    let (username3, sid3) = (username.to_owned(), sid.to_owned());
    state
        .db
        .call(move |c| {
            c.execute(
                "UPDATE subscriptions SET url=?1, title=?2, seen='[]', baseline_done=0, backfill=?3, error='' WHERE id=?4",
                params![url, new_title, i64::from(backfill), sid3],
            )?;
            let _ = username3;
            Ok(())
        })
        .await?;
    spawn_check(state.clone(), sid.to_owned());
    state.activity.touch();
    let list = subscriptions_list(state, username).await.map_err(SubError::Api)?;
    list.into_iter()
        .find(|s| s["id"] == sid)
        .ok_or(SubError::NotFound)
}

pub async fn unsubscribe(state: &AppState, username: &str, sid: &str) -> ApiResult<()> {
    let _ = cfg_of(state)?;
    let (username, sid) = (username.to_owned(), sid.to_owned());
    state
        .db
        .call(move |c| {
            c.execute("DELETE FROM subscriptions WHERE username=?1 AND id=?2", params![username, sid])?;
            Ok(())
        })
        .await?;
    state.activity.touch();
    Ok(())
}

pub async fn poll(state: &AppState, username: Option<&str>, sid: Option<&str>) -> ApiResult<i64> {
    let _ = cfg_of(state)?;
    let ids: Vec<String> = {
        let (username, sid) = (username.map(str::to_owned), sid.map(str::to_owned));
        state
            .db
            .call(move |c| {
                let mut sql = "SELECT id FROM subscriptions WHERE 1=1".to_string();
                let mut values: Vec<rusqlite::types::Value> = Vec::new();
                if let Some(u) = &username {
                    sql.push_str(" AND username=?");
                    values.push(rusqlite::types::Value::Text(u.clone()));
                }
                if let Some(s) = &sid {
                    sql.push_str(" AND id=?");
                    values.push(rusqlite::types::Value::Text(s.clone()));
                }
                let mut stmt = c.prepare(&sql)?;
                let params: Vec<&dyn rusqlite::ToSql> = values.iter().map(|v| v as &dyn rusqlite::ToSql).collect();
                let rows = stmt.query_map(params.as_slice(), |r| r.get::<_, String>(0))?;
                rows.collect::<rusqlite::Result<Vec<_>>>()
            })
            .await?
    };
    let count = ids.len() as i64;
    let bg = state.clone();
    tokio::spawn(async move {
        for one in ids {
            check_one(&bg, &one).await;
        }
    });
    Ok(count)
}

fn spawn_check(state: AppState, sid: String) {
    tokio::spawn(async move { check_one(&state, &sid).await });
}

fn py_str_id(value: &Value) -> String {
    match value {
        Value::String(s) => s.clone(),
        Value::Bool(b) => if *b { "True" } else { "False" }.to_string(),
        Value::Null => "None".to_string(),
        other => other.to_string(),
    }
}

fn today_in(state: &AppState) -> NaiveDate {
    let ts = now_secs();
    let Some(dt) = DateTime::from_timestamp(ts, 0) else {
        return NaiveDate::from_ymd_opt(1970, 1, 1).unwrap();
    };
    match state.cfg.timezone.parse::<chrono_tz::Tz>() {
        Ok(tz) => dt.with_timezone(&tz).date_naive(),
        Err(_) => dt.date_naive(),
    }
}

fn parse_date(value: Option<&Value>) -> Option<NaiveDate> {
    let text: String = value
        .map(|v| match v {
            Value::String(s) => s.chars().take(10).collect(),
            Value::Null => "None".to_string(),
            other => other.to_string().chars().take(10).collect(),
        })
        .unwrap_or_default();
    NaiveDate::parse_from_str(&text, "%Y-%m-%d").ok()
}

fn without_artist(title: &str, artist: &str) -> String {
    if let Some((head, tail)) = title.split_once(" - ") {
        if head.trim().to_lowercase() == artist.trim().to_lowercase() {
            return tail.to_owned();
        }
    }
    title.to_owned()
}

async fn verdict(state: &AppState, cfg: &DownloadsCfg, entry: &Value, author: &str, backfill: bool) -> String {
    let entry_url = entry.get("url").and_then(Value::as_str).unwrap_or("");
    let info = match cfg.api.release_info(entry_url).await {
        Ok(v) => v,
        Err(e) => {
            tracing::info!("релиз {entry_url}: {e}");
            Value::Null
        }
    };
    let released = parse_date(info.get("date"));
    let today = today_in(state);
    if let Some(released) = released {
        if released > today {
            return "later".into();
        }
    }
    if !backfill {
        if let Some(released) = released {
            if released < today - chrono::Duration::days(NEW_RELEASE_DAYS) {
                return "skip".into();
            }
        }
    }
    let tracks = info.get("tracks").and_then(Value::as_array).cloned().unwrap_or_default();
    let album = entry.get("title").and_then(Value::as_str).unwrap_or("");
    if !tracks.is_empty()
        && tracks.iter().all(|t| {
            let artist = t.get("artist").and_then(Value::as_str).filter(|s| !s.is_empty()).unwrap_or(author);
            let title = t.get("title").and_then(Value::as_str).unwrap_or("");
            state.index.has(&[artist.to_owned(), author.to_owned()], &without_artist(title, artist), album)
        })
    {
        return "skip".into();
    }
    "get".into()
}

async fn check_one(state: &AppState, sid: &str) {
    let Ok(cfg) = cfg_of(state) else { return };
    let sub: Option<Sub> = {
        let sid = sid.to_owned();
        let result = state
            .db
            .call(move |c| {
                c.query_row(
                    &format!("SELECT {SUB_COLUMNS} FROM subscriptions WHERE id=?1"),
                    [&sid],
                    sub_from_row,
                )
                .optional()
            })
            .await;
        match result {
            Ok(s) => s,
            Err(_) => None,
        }
    };
    let Some(sub) = sub else { return };
    let now = now_ms();
    let found = match cfg.api.releases(&sub.url).await {
        Ok(v) => v,
        Err(e) => {
            let message: String = e.to_string().chars().take(300).collect();
            let sid_owned = sid.to_owned();
            let _ = state
                .db
                .call(move |c| {
                    c.execute(
                        "UPDATE subscriptions SET error=?1, last_checked=?2 WHERE id=?3",
                        params![message, now, sid_owned],
                    )?;
                    Ok(())
                })
                .await;
            state.activity.touch();
            return;
        }
    };
    let seen: HashSet<String> = serde_json::from_str::<Vec<Value>>(&sub.seen)
        .map(|list| list.iter().map(py_str_id).collect())
        .unwrap_or_default();
    let mut current: Vec<(String, Value)> = Vec::new();
    if let Some(entries) = found.get("entries").and_then(Value::as_array) {
        for entry in entries {
            let id = entry.get("id");
            let url = entry.get("url").and_then(Value::as_str).unwrap_or("");
            if id.is_some_and(|v| !v.is_null()) && !url.is_empty() {
                current.push((py_str_id(id.unwrap()), entry.clone()));
            }
        }
    }
    let name = if !sub.artist_id.is_empty() {
        sub.title.clone()
    } else {
        found
            .get("title")
            .and_then(Value::as_str)
            .filter(|s| !s.is_empty())
            .unwrap_or(&sub.title)
            .to_owned()
    };
    let first = sub.baseline_done == 0;
    let mut later: HashSet<String> = HashSet::new();
    let mut queued: i64 = 0;
    if !first || sub.backfill != 0 {
        state.index.refresh(state, &sub.username).await;
        for (id, entry) in &current {
            if seen.contains(id) {
                continue;
            }
            match verdict(state, &cfg, entry, &name, first).await.as_str() {
                "later" => {
                    later.insert(id.clone());
                }
                "get" => {
                    let entry_url = entry.get("url").and_then(Value::as_str).unwrap_or("").to_owned();
                    let entry_title = entry.get("title").and_then(Value::as_str).unwrap_or("").to_owned();
                    if enqueue(state, &sub.username, &entry_url, sid, &entry_title).await.is_ok() {
                        queued += 1;
                    }
                }
                _ => {}
            }
        }
    }
    let mut new_seen: Vec<String> = seen
        .iter()
        .cloned()
        .chain(current.iter().map(|(id, _)| id.clone()))
        .collect::<HashSet<_>>()
        .into_iter()
        .filter(|id| !later.contains(id))
        .collect();
    new_seen.sort();
    let sid_owned = sid.to_owned();
    let seen_json = serde_json::to_string(&new_seen).unwrap_or_else(|_| "[]".into());
    let _ = state
        .db
        .call(move |c| {
            c.execute(
                "UPDATE subscriptions SET seen=?1, title=?2, last_checked=?3, new_total=new_total+?4, baseline_done=1, backfill=0, error='' WHERE id=?5",
                params![seen_json, name, now, queued, sid_owned],
            )?;
            Ok(())
        })
        .await;
    state.activity.touch();
}


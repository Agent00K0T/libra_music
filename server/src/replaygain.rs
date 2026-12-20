//! Выравнивание громкости (ReplayGain): чтение готовых тегов из аудиофайла
//! или расчёт громкости через `ffmpeg -af ebur128=peak=true`. Сами аудиофайлы не меняются.

use std::{
    collections::HashSet,
    path::{Path, PathBuf},
    sync::{Mutex, OnceLock},
};

use lofty::{
    file::TaggedFileExt,
    probe::Probe,
    tag::ItemKey,
};
use regex::Regex;
use rusqlite::{params, OptionalExtension};
use serde::{Deserialize, Serialize};
use tokio::sync::Semaphore;

use crate::{db::Db, error::ApiResult};

/// Целевая громкость ReplayGain 2.0 (дБ LUFS).
const TARGET_LUFS: f64 = -18.0;

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GainInfo {
    pub track_gain: Option<f64>,
    pub track_peak: Option<f64>,
    pub album_gain: Option<f64>,
    pub album_peak: Option<f64>,
}

impl GainInfo {
    pub fn has_any(&self) -> bool {
        self.track_gain.is_some() || self.album_gain.is_some()
    }
}

fn in_flight() -> &'static Mutex<HashSet<String>> {
    static SET: OnceLock<Mutex<HashSet<String>>> = OnceLock::new();
    SET.get_or_init(|| Mutex::new(HashSet::new()))
}

fn calc_semaphore() -> &'static Semaphore {
    static SEM: OnceLock<Semaphore> = OnceLock::new();
    SEM.get_or_init(|| Semaphore::new(1))
}

fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// Читает сохранённые данные ReplayGain из базы.
pub async fn load(db: &Db, rel_path: &str) -> ApiResult<Option<GainInfo>> {
    let key = rel_path.to_string();
    db.call(move |c| {
        c.query_row(
            "SELECT track_gain, track_peak, album_gain, album_peak FROM replaygain WHERE rel_path = ?1",
            [key],
            |r| {
                Ok(GainInfo {
                    track_gain: r.get(0)?,
                    track_peak: r.get(1)?,
                    album_gain: r.get(2)?,
                    album_peak: r.get(3)?,
                })
            },
        )
        .optional()
    })
    .await
}

/// Сохраняет вычисленные данные ReplayGain в базу.
pub async fn store(db: &Db, rel_path: &str, info: &GainInfo) -> ApiResult<()> {
    let key = rel_path.to_string();
    let info = info.clone();
    let ts = now_ms();
    db.call(move |c| {
        c.execute(
            "INSERT INTO replaygain (rel_path, track_gain, track_peak, album_gain, album_peak, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)
             ON CONFLICT(rel_path) DO UPDATE SET
               track_gain = excluded.track_gain,
               track_peak = excluded.track_peak,
               album_gain = excluded.album_gain,
               album_peak = excluded.album_peak,
               updated_at = excluded.updated_at",
            params![key, info.track_gain, info.track_peak, info.album_gain, info.album_peak, ts],
        )?;
        Ok(())
    })
    .await
}

/// Парсит строку вида `-5.23 dB` или `+1.5`.
fn parse_db(raw: &str) -> Option<f64> {
    let s = raw.trim();
    let token = s.split_whitespace().next()?;
    let val: f64 = token.trim_end_matches("dB").trim_end_matches("db").parse().ok()?;
    if val.is_finite() && (-60.0..=60.0).contains(&val) { Some(val) } else { None }
}

/// Парсит строку пика вида `0.981234`.
fn parse_peak(raw: &str) -> Option<f64> {
    let token = raw.split_whitespace().next()?;
    let val: f64 = token.parse().ok()?;
    if val.is_finite() && (0.0..=10.0).contains(&val) { Some(val) } else { None }
}

/// Парсит тег R128_TRACK_GAIN / R128_ALBUM_GAIN (RFC 7845: целое в 1/256 дБ относительно -23 LUFS).
fn parse_r128_gain(raw: &str) -> Option<f64> {
    let val: f64 = raw.trim().parse().ok()?;
    // Пересчитываем с -23 LUFS (EBU R128) на -18 LUFS (ReplayGain 2.0): +5 дБ.
    let db = val / 256.0 + 5.0;
    if db.is_finite() && (-60.0..=60.0).contains(&db) { Some(db) } else { None }
}

/// Пытается быстро прочитать готовые теги ReplayGain из файла через lofty.
pub fn read_tags(path: &Path) -> GainInfo {
    let mut info = GainInfo::default();
    let Ok(tagged) = Probe::open(path).and_then(|p| p.read()) else { return info };
    for tag in tagged.tags() {
        for item in tag.items() {
            let Some(val) = item.value().text() else { continue };
            match item.key() {
                ItemKey::ReplayGainTrackGain if info.track_gain.is_none() => info.track_gain = parse_db(val),
                ItemKey::ReplayGainTrackPeak if info.track_peak.is_none() => info.track_peak = parse_peak(val),
                ItemKey::ReplayGainAlbumGain if info.album_gain.is_none() => info.album_gain = parse_db(val),
                ItemKey::ReplayGainAlbumPeak if info.album_peak.is_none() => info.album_peak = parse_peak(val),
                _ => {
                    // Для нестандартных или Opus R128 ключей сверяем текстовое имя через map_key.
                    if let Some(k) = item.key().map_key(tag.tag_type()) {
                        let up = k.to_ascii_uppercase();
                        if up == "R128_TRACK_GAIN" && info.track_gain.is_none() {
                            info.track_gain = parse_r128_gain(val);
                        } else if up == "R128_ALBUM_GAIN" && info.album_gain.is_none() {
                            info.album_gain = parse_r128_gain(val);
                        }
                    }
                }
            }
        }
    }
    info
}

/// Измеряет интегрированную громкость и истинный пик через `ffmpeg ebur128`.
pub async fn measure_with_ffmpeg(path: &Path) -> Option<GainInfo> {
    let out = tokio::process::Command::new("ffmpeg")
        .args(["-nostdin", "-hide_banner", "-i"])
        .arg(path)
        .args(["-vn", "-af", "ebur128=peak=true", "-f", "null", "-"])
        .output()
        .await
        .ok()?;
    let stderr = String::from_utf8_lossy(&out.stderr);
    let re_i = Regex::new(r"Summary:[\s\S]*?I:\s*(-?\d+(?:\.\d+)?)\s*LUFS").ok()?;
    let re_peak = Regex::new(r"True peak:[\s\S]*?Peak:\s*(-?\d+(?:\.\d+)?)\s*dBFS").ok()?;
    let i_lufs: f64 = re_i.captures(&stderr)?.get(1)?.as_str().parse().ok()?;
    if !i_lufs.is_finite() || i_lufs <= -70.0 {
        return None;
    }
    let track_gain = ((TARGET_LUFS - i_lufs) * 100.0).round() / 100.0;
    let track_peak = re_peak
        .captures(&stderr)
        .and_then(|c| c.get(1)?.as_str().parse::<f64>().ok())
        .filter(|v| v.is_finite())
        .map(|db| (10f64.powf(db / 20.0) * 10000.0).round() / 10000.0);
    Some(GainInfo {
        track_gain: Some(track_gain),
        track_peak,
        album_gain: None,
        album_peak: None,
    })
}

/// Ставит фоновый расчёт громкости в очередь (не более одного ffmpeg одновременно,
/// без повторного запуска для уже считающегося файла).
pub fn spawn_measure(db: Db, rel_path: String, abs_path: PathBuf) {
    {
        let mut set = in_flight().lock().unwrap_or_else(|e| e.into_inner());
        if !set.insert(rel_path.clone()) {
            return;
        }
    }
    tokio::spawn(async move {
        let _permit = calc_semaphore().acquire().await;
        if let Some(info) = measure_with_ffmpeg(&abs_path).await {
            let _ = store(&db, &rel_path, &info).await;
        }
        let mut set = in_flight().lock().unwrap_or_else(|e| e.into_inner());
        set.remove(&rel_path);
    });
}

//! Формат хранения (порт `transcode.py`, MIT): lossless и высокий битрейт → Opus 160;
//! Opus, Vorbis и низкий битрейт — как есть, чужие контейнеры переупаковываются без перекодирования.

use std::{
    path::{Path, PathBuf},
    process::Command,
};

use serde_json::Value;

use crate::{
    error::{ApiError, ApiResult},
    library::AUDIO_EXTS,
    tags,
};

const OPUS_BITRATE: &str = "160k";
const KEEP_CODECS: [&str; 2] = ["opus", "vorbis"];
const KEEP_MAX_BITRATE: i64 = 128_000;
const TIMEOUT_SECS: &str = "1800";
const SHORT_TIMEOUT_SECS: &str = "120";

fn bad(e: impl std::fmt::Display) -> ApiError {
    ApiError::BadRequest(e.to_string())
}

pub fn needs_opus(codec: &str, bitrate: i64) -> bool {
    !KEEP_CODECS.contains(&codec) && bitrate > KEEP_MAX_BITRATE
}

fn probe_program(ffmpeg: &str) -> String {
    if ffmpeg.contains('/') {
        Path::new(ffmpeg)
            .with_file_name("ffprobe")
            .to_string_lossy()
            .into_owned()
    } else {
        "ffprobe".to_string()
    }
}

fn probe(path: &Path, ffmpeg: &str) -> ApiResult<(String, i64)> {
    let out = Command::new("timeout")
        .args([SHORT_TIMEOUT_SECS, &probe_program(ffmpeg)])
        .args([
            "-v", "error", "-select_streams", "a:0", "-show_entries",
            "stream=codec_name,bit_rate:format=bit_rate", "-of", "json",
        ])
        .arg(path)
        .output()
        .map_err(bad)?;
    if !out.status.success() {
        return Err(bad(format!("ffprobe завершился с кодом {:?}", out.status.code())));
    }
    let data: Value = serde_json::from_slice(&out.stdout).map_err(bad)?;
    let stream = data.get("streams").and_then(Value::as_array).and_then(|a| a.first()).cloned().unwrap_or(Value::Null);
    let rate = stream
        .get("bit_rate")
        .and_then(Value::as_i64)
        .or_else(|| data.get("format").and_then(|f| f.get("bit_rate")).and_then(Value::as_i64))
        .unwrap_or(0);
    let codec = stream.get("codec_name").and_then(Value::as_str).unwrap_or("").to_owned();
    Ok((codec, rate))
}

fn remux_ext(codec: &str) -> Option<&'static str> {
    match codec {
        "mp3" => Some(".mp3"),
        "aac" => Some(".m4a"),
        "alac" => Some(".m4a"),
        "flac" => Some(".flac"),
        "opus" => Some(".opus"),
        "vorbis" => Some(".ogg"),
        _ => None,
    }
}

fn convert(path: &Path, dest: &Path, codec_args: &[&str], ffmpeg: &str) -> ApiResult<PathBuf> {
    let dest = if dest == path {
        path.with_file_name(format!(
            "{}{}",
            path.file_stem().unwrap_or_default().to_string_lossy(),
            format!(".lib{}", path.extension().map(|e| format!(".{}", e.to_string_lossy())).unwrap_or_default())
        ))
    } else {
        dest.to_path_buf()
    };
    let status = Command::new("timeout")
        .args([TIMEOUT_SECS, "nice", "-n", "10"])
        .arg(ffmpeg)
        .args(["-y", "-loglevel", "error", "-i"])
        .arg(path)
        .args(["-map", "0:a:0", "-map_metadata", "0"])
        .args(codec_args)
        .arg(&dest)
        .status()
        .map_err(bad)?;
    if !status.success() {
        return Err(bad(format!("ffmpeg завершился с кодом {:?}", status.code())));
    }
    // ffmpeg не переносит обложку в другой контейнер: она пишется отдельно
    if let Ok(out) = Command::new("timeout").args([SHORT_TIMEOUT_SECS, ffmpeg])
        .args(["-loglevel", "error", "-i"])
        .arg(path)
        .args(["-an", "-frames:v", "1", "-c:v", "mjpeg", "-f", "image2pipe", "-"])
        .output()
    {
        if out.status.success() && !out.stdout.is_empty() {
            let _ = tags::write_cover(&dest, &out.stdout, "image/jpeg");
        }
    }
    std::fs::remove_file(path).map_err(bad)?;
    Ok(dest)
}

/// Файл, который пойдёт в библиотеку. Исходный файл на месте не сохраняется при конверсии.
pub fn to_library_format(path: &Path, ffmpeg: &str) -> ApiResult<PathBuf> {
    let (codec, bitrate) = probe(path, ffmpeg)?;
    if !needs_opus(&codec, bitrate) {
        let suffix = path
            .extension()
            .map(|e| format!(".{}", e.to_string_lossy().to_lowercase()))
            .unwrap_or_default();
        if AUDIO_EXTS.contains(&suffix.as_str()) {
            return Ok(path.to_path_buf());
        }
        if let Some(ext) = remux_ext(&codec) {
            return convert(path, &path.with_extension(ext.trim_start_matches('.')), &["-c:a", "copy"], ffmpeg);
        }
    }
    convert(
        path,
        &path.with_extension("opus"),
        &["-c:a", "libopus", "-b:a", OPUS_BITRATE, "-vbr", "on"],
        ffmpeg,
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn opus_rules() {
        assert!(needs_opus("flac", 1_000_000));
        assert!(needs_opus("mp3", 320_000));
        assert!(!needs_opus("mp3", 128_000));
        assert!(!needs_opus("opus", 320_000));
        assert!(!needs_opus("vorbis", 320_000));
    }
}

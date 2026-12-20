//! Дополнительные изображения и видео библиотеки.
use crate::{
    error::{ApiError, ApiJson, ApiResult},
    nd::Credentials,
    proxy,
    state::AppState,
};
use axum::{
    body::Body,
    extract::{DefaultBodyLimit, Multipart, Path, Query, State},
    http::{header, Response},
    routing::{get, put},
    Json, Router,
};
use rusqlite::params;
use serde::Deserialize;
use serde_json::{json, Value};
use unicode_normalization::UnicodeNormalization;

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/media/{owner_type}", get(info).fallback(proxy::proxy))
        .route(
            "/api/media/{owner_type}/keys",
            get(keys).fallback(proxy::proxy),
        )
        .route(
            "/api/media/{owner_type}/{kind}/crop",
            put(crop).fallback(proxy::proxy),
        )
        .route(
            "/api/media/{owner_type}/{kind}/url",
            put(upload_url).fallback(proxy::proxy),
        )
        .route(
            "/api/media/{owner_type}/{kind}",
            get(file)
                .delete(remove)
                .put(upload)
                .fallback(proxy::proxy)
                .layer(DefaultBodyLimit::disable()),
        )
}

async fn upload(
    State(state): State<AppState>,
    _creds: Credentials,
    Path((owner, kind)): Path<(String, String)>,
    Query(query): Query<MediaKey>,
    mut multipart: Multipart,
) -> ApiResult<Json<Value>> {
    use tokio::io::AsyncWriteExt;
    let mut field = loop {
        let next = multipart
            .next_field()
            .await
            .map_err(|e| ApiError::Unprocessable(e.to_string()))?;
        match next {
            Some(field) if field.name() == Some("file") => break field,
            Some(_) => (),
            None => return Err(ApiError::Unprocessable("нужен файл".into())),
        }
    };
    let mime = field.content_type().unwrap_or("").to_owned();
    let video = mime.starts_with("video/") || matches!(kind.as_str(), "animated" | "header");
    let root = state.cfg.media_dir();
    if video {
        if !matches!(
            (owner.as_str(), kind.as_str()),
            ("album", "animated" | "background" | "banner")
                | ("artist", "logo" | "photo" | "header")
                | ("track", "animated")
        ) {
            return Err(ApiError::BadRequest(format!(
                "{owner} не поддерживает {kind}"
            )));
        }
        let input = tempfile::Builder::new()
            .prefix("upload-")
            .tempfile_in(&root)
            .map_err(|e| ApiError::Internal(e.to_string()))?
            .into_temp_path();
        let mut output = tokio::fs::File::create(&input)
            .await
            .map_err(|e| ApiError::Internal(e.to_string()))?;
        while let Some(chunk) = field
            .chunk()
            .await
            .map_err(|_| ApiError::BadRequest("передача оборвалась".into()))?
        {
            output
                .write_all(&chunk)
                .await
                .map_err(|e| ApiError::Internal(e.to_string()))?;
        }
        output
            .flush()
            .await
            .map_err(|e| ApiError::Internal(e.to_string()))?;
        drop(output);
        let result = transcode_and_store(
            &state,
            owner,
            query.key,
            kind,
            &input.to_string_lossy(),
            "upload".into(),
        )
        .await?;
        Ok(Json(result))
    } else {
        let mut data = Vec::new();
        while let Some(chunk) = field
            .chunk()
            .await
            .map_err(|_| ApiError::BadRequest("передача оборвалась".into()))?
        {
            data.extend_from_slice(&chunk);
        }
        let mime = crate::image_download::sniff(&data);
        let (data, mime) = match mime {
            Some(m @ ("image/jpeg" | "image/png" | "image/webp")) => (data, m),
            _ => crate::image_download::normalize(data, &state.cfg.ffmpeg).await?,
        };
        let db = state.db.clone();
        let result = tokio::task::spawn_blocking(move || {
            store_image(&db, &root, &owner, &query.key, &kind, &data, mime, "upload")
        })
        .await??;
        Ok(Json(result))
    }
}

pub(crate) async fn transcode_and_store(
    state: &AppState,
    owner: String,
    key: String,
    kind: String,
    input: &str,
    source: String,
) -> ApiResult<Value> {
    let root = state.cfg.media_dir();
    let transcoded = tempfile::Builder::new()
        .prefix("video-")
        .suffix(".mp4")
        .tempfile_in(&root)
        .map_err(|e| ApiError::Internal(e.to_string()))?
        .into_temp_path();
    transcode_video(&state.cfg.ffmpeg, input, &transcoded).await?;
    let db = state.db.clone();
    tokio::task::spawn_blocking(move || {
        store_file(
            &db,
            &root,
            &owner,
            &key,
            &kind,
            transcoded,
            "video/mp4",
            &source,
        )
    })
    .await?
}

pub(crate) async fn transcode_video(
    ffmpeg: &str,
    input: &str,
    output: &std::path::Path,
) -> ApiResult<()> {
    let process = tokio::process::Command::new(ffmpeg)
        .arg("-y")
        .args([
            "-loglevel",
            "error",
            "-i",
            input,
            "-t",
            "60",
            "-an",
            "-vf",
            "scale='min(1080,iw)':-2",
            "-c:v",
            "libx264",
            "-preset",
            "veryfast",
            "-crf",
            "23",
            "-pix_fmt",
            "yuv420p",
            "-movflags",
            "+faststart",
        ])
        .arg(output)
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::piped())
        .kill_on_drop(true)
        .output();
    let result = tokio::time::timeout(std::time::Duration::from_secs(600), process)
        .await
        .map_err(|_| ApiError::BadRequest("превышено время обработки видео".into()))?
        .map_err(|e| ApiError::BadRequest(format!("ffmpeg не смог обработать видео: {e}")))?;
    if !result.status.success()
        || tokio::fs::metadata(output)
            .await
            .map(|m| m.len() == 0)
            .unwrap_or(true)
    {
        let err = String::from_utf8_lossy(&result.stderr);
        return Err(ApiError::BadRequest(format!(
            "ffmpeg не смог обработать видео: {}",
            err.chars()
                .rev()
                .take(300)
                .collect::<String>()
                .chars()
                .rev()
                .collect::<String>()
        )));
    }
    Ok(())
}

#[derive(Deserialize)]
struct ImageUrl {
    url: String,
}

async fn upload_url(
    State(state): State<AppState>,
    _creds: Credentials,
    Path((owner, kind)): Path<(String, String)>,
    Query(query): Query<MediaKey>,
    ApiJson(input): ApiJson<ImageUrl>,
) -> ApiResult<Json<Value>> {
    if matches!(kind.as_str(), "animated" | "header") {
        let parsed = url::Url::parse(&input.url)
            .map_err(|_| ApiError::BadRequest("неверная ссылка".into()))?;
        if !matches!(parsed.scheme(), "http" | "https") {
            return Err(ApiError::BadRequest("поддерживаются только http/https ссылки".into()));
        }
        let client = reqwest::Client::builder()
            .timeout(std::time::Duration::from_secs(60))
            .build()
            .map_err(|e| ApiError::Internal(e.to_string()))?;
        let resp = client
            .get(parsed)
            .send()
            .await
            .map_err(|e| ApiError::BadRequest(format!("не удалось скачать медиа: {e}")))?;
        if !resp.status().is_success() {
            return Err(ApiError::BadRequest(format!(
                "сервер вернул {} при скачивании медиа",
                resp.status()
            )));
        }
        let bytes = resp
            .bytes()
            .await
            .map_err(|e| ApiError::BadRequest(format!("ошибка чтения медиа: {e}")))?;
        if bytes.is_empty() || bytes.len() > 256 * 1024 * 1024 {
            return Err(ApiError::BadRequest("неверный размер медиа".into()));
        }
        let root = state.cfg.media_dir();
        let input_file = tempfile::Builder::new()
            .prefix("url-video-")
            .tempfile_in(&root)
            .map_err(|e| ApiError::Internal(e.to_string()))?
            .into_temp_path();
        tokio::fs::write(&input_file, &bytes)
            .await
            .map_err(|e| ApiError::Internal(e.to_string()))?;
        let result = transcode_and_store(
            &state,
            owner,
            query.key,
            kind,
            &input_file.to_string_lossy(),
            input.url,
        )
        .await?;
        return Ok(Json(result));
    }
    let (data, mime) = crate::image_download::fetch(&input.url, &state.cfg.ffmpeg).await?;
    let db = state.db.clone();
    let root = state.cfg.media_dir();
    let source = input.url;
    let result = tokio::task::spawn_blocking(move || {
        store_image(&db, &root, &owner, &query.key, &kind, &data, mime, &source)
    })
    .await??;
    Ok(Json(result))
}

pub(crate) fn store_image(
    db: &crate::db::Db,
    root: &std::path::Path,
    owner: &str,
    key: &str,
    kind: &str,
    data: &[u8],
    mime: &str,
    source: &str,
) -> ApiResult<Value> {
    use std::io::Write;
    let allowed = matches!(
        (owner, kind),
        ("album", "animated" | "background" | "banner")
                | ("artist", "logo" | "photo" | "header")
                | ("track", "animated")
    );
    if !allowed {
        return Err(ApiError::BadRequest(format!(
            "{owner} не поддерживает {kind}"
        )));
    }
    if !matches!(mime, "image/jpeg" | "image/png" | "image/webp") {
        return Err(ApiError::BadRequest(
            "картинка должна быть JPEG, PNG или WebP".into(),
        ));
    }
    image::load_from_memory(data)
        .map_err(|_| ApiError::BadRequest("не удалось прочитать картинку".into()))?;
    std::fs::create_dir_all(root).map_err(|e| ApiError::Internal(e.to_string()))?;
    let mut temp =
        tempfile::NamedTempFile::new_in(root).map_err(|e| ApiError::Internal(e.to_string()))?;
    temp.write_all(data)
        .map_err(|e| ApiError::Internal(e.to_string()))?;
    store_file(
        db,
        root,
        owner,
        key,
        kind,
        temp.into_temp_path(),
        mime,
        source,
    )
}

pub(crate) fn store_video_file(
    db: &crate::db::Db,
    root: &std::path::Path,
    owner: &str,
    key: &str,
    kind: &str,
    path: &std::path::Path,
    source: &str,
) -> ApiResult<Value> {
    let mut input = std::fs::File::open(path).map_err(|e| ApiError::Internal(e.to_string()))?;
    let mut temp = tempfile::Builder::new()
        .suffix(".mp4")
        .tempfile_in(root)
        .map_err(|e| ApiError::Internal(e.to_string()))?;
    std::io::copy(&mut input, &mut temp).map_err(|e| ApiError::Internal(e.to_string()))?;
    let saved = store_file(
        db,
        root,
        owner,
        key,
        kind,
        temp.into_temp_path(),
        "video/mp4",
        source,
    )?;
    if let Some(rel) = saved.get("path").and_then(Value::as_str) {
        let _ = ensure_poster(&root.join(rel));
    }
    Ok(saved)
}

/// Извлекает первый кадр видео в `poster.jpg` рядом с файлом (если его ещё нет).
fn ensure_poster(video: &std::path::Path) -> ApiResult<std::path::PathBuf> {
    let poster = video.with_file_name("poster.jpg");
    if poster.is_file() {
        return Ok(poster);
    }
    let tmp = video.with_file_name("poster.tmp.jpg");
    let status = std::process::Command::new("ffmpeg")
        .args(["-loglevel", "error", "-y", "-i"])
        .arg(video)
        .args(["-vframes", "1", "-q:v", "2"])
        .arg(&tmp)
        .status()
        .map_err(|e| ApiError::Internal(format!("ffmpeg poster: {e}")))?;
    if !status.success() || !tmp.is_file() {
        let _ = std::fs::remove_file(&tmp);
        return Err(ApiError::Internal("не удалось извлечь первый кадр видео".into()));
    }
    std::fs::rename(&tmp, &poster).map_err(|e| ApiError::Internal(e.to_string()))?;
    Ok(poster)
}

/// Возвращает первый кадр видео нужного размера (ступень 96..1536), кэшируя уменьшенные копии рядом.
fn poster_file(video: &std::path::Path, size: Option<u32>) -> ApiResult<std::path::PathBuf> {
    let full = ensure_poster(video)?;
    let Some(requested) = size else { return Ok(full) };
    let clamped = requested.clamp(32, 4096);
    let step = [96u32, 192, 320, 512, 768, 1024, 1536]
        .into_iter()
        .find(|s| *s >= clamped)
        .unwrap_or(1536);
    let scaled_path = video.with_file_name(format!("poster-{step}.jpg"));
    if scaled_path.is_file() {
        return Ok(scaled_path);
    }
    let img = image::open(&full).map_err(|e| ApiError::Internal(format!("poster open: {e}")))?;
    let resized = img.resize(step, step, image::imageops::FilterType::Triangle);
    let tmp = video.with_file_name(format!("poster-{step}.tmp.jpg"));
    resized
        .save_with_format(&tmp, image::ImageFormat::Jpeg)
        .map_err(|e| ApiError::Internal(format!("poster save: {e}")))?;
    std::fs::rename(&tmp, &scaled_path).map_err(|e| ApiError::Internal(e.to_string()))?;
    Ok(scaled_path)
}

pub(crate) fn store_file(
    db: &crate::db::Db,
    root: &std::path::Path,
    owner: &str,
    key: &str,
    kind: &str,
    temp: tempfile::TempPath,
    mime: &str,
    source: &str,
) -> ApiResult<Value> {
    use sha1::{Digest, Sha1};
    let allowed = matches!(
        (owner, kind),
        ("album", "animated" | "background" | "banner")
                | ("artist", "logo" | "photo" | "header")
                | ("track", "animated")
    );
    if !allowed {
        return Err(ApiError::BadRequest(format!(
            "{owner} не поддерживает {kind}"
        )));
    }
    let ext = match mime {
        "image/jpeg" => "jpg",
        "image/png" => "png",
        "image/webp" => "webp",
        "video/mp4" => "mp4",
        _ => return Err(ApiError::BadRequest("неподдерживаемый тип медиа".into())),
    };
    let digest = format!("{:x}", Sha1::digest(key.as_bytes()));
    let relative = std::path::PathBuf::from(owner)
        .join(&digest[..2])
        .join(&digest)
        .join(format!("{kind}.{ext}"));
    let destination = root.join(&relative);
    let parent = destination
        .parent()
        .ok_or_else(|| ApiError::Internal("нет каталога медиа".into()))?;
    std::fs::create_dir_all(parent).map_err(|e| ApiError::Internal(e.to_string()))?;
    let conn = db.connect()?;
    conn.execute_batch("BEGIN IMMEDIATE")?;
    let result = (|| -> ApiResult<i64> {
        temp.persist(&destination)
            .map_err(|e| ApiError::Internal(e.error.to_string()))?;
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_err(|e| ApiError::Internal(e.to_string()))?
            .as_millis() as i64;
        conn.execute("INSERT INTO media(owner_type,owner_key,kind,file,mime,source,updated_at) VALUES (?,?,?,?,?,?,?) ON CONFLICT(owner_type,owner_key,kind) DO UPDATE SET file=excluded.file,mime=excluded.mime,source=excluded.source,updated_at=excluded.updated_at,crop=NULL", params![owner,key,kind,relative.to_string_lossy(),mime,source,now])?;
        conn.execute_batch("COMMIT")?;
        Ok(now)
    })();
    let now = match result {
        Ok(now) => now,
        Err(e) => {
            let _ = conn.execute_batch("ROLLBACK");
            return Err(e);
        }
    };
    for extension in ["jpg", "png", "webp", "mp4", "bin"] {
        if extension != ext {
            let _ = std::fs::remove_file(parent.join(format!("{kind}.{extension}")));
        }
    }
    Ok(json!({"kind":kind,"mime":mime,"source":source,"updated_at":now}))
}

#[cfg(test)]
mod store_tests {
    use super::*;

    #[test]
    fn stores_and_replaces_image_clearing_old_crop() {
        let tmp = tempfile::tempdir().unwrap();
        let db = crate::db::Db::open(&tmp.path().join("db.sqlite")).unwrap();
        let root = tmp.path().join("media");
        let mut png = std::io::Cursor::new(Vec::new());
        image::DynamicImage::ImageRgb8(image::RgbImage::from_pixel(2, 2, image::Rgb([1, 2, 3])))
            .write_to(&mut png, image::ImageFormat::Png)
            .unwrap();
        let png = png.into_inner();
        let first = store_image(
            &db,
            &root,
            "artist",
            "Test",
            "photo",
            &png,
            "image/png",
            "first",
        )
        .unwrap();
        assert_eq!(first["kind"], "photo");
        let conn = db.connect().unwrap();
        conn.execute("UPDATE media SET crop='{\"x\":0.5}'", [])
            .unwrap();
        let row: String = conn
            .query_row("SELECT file FROM media", [], |r| r.get(0))
            .unwrap();
        assert_eq!(std::fs::read(root.join(&row)).unwrap(), png);
        store_image(
            &db,
            &root,
            "artist",
            "Test",
            "photo",
            &png,
            "image/png",
            "second",
        )
        .unwrap();
        let (source, crop): (String, Option<String>) = conn
            .query_row("SELECT source,crop FROM media", [], |r| {
                Ok((r.get(0)?, r.get(1)?))
            })
            .unwrap();
        assert_eq!(source, "second");
        assert_eq!(crop, None);
        assert!(store_image(
            &db,
            &root,
            "artist",
            "Test",
            "photo",
            b"broken",
            "image/png",
            "bad"
        )
        .is_err());
        assert!(store_image(
            &db,
            &root,
            "artist",
            "Test",
            "unknown",
            &png,
            "image/png",
            "bad"
        )
        .is_err());
        assert_eq!(std::fs::read(root.join(row)).unwrap(), png);
    }
}

#[derive(Deserialize)]
struct InfoQuery {
    key: Option<String>,
    #[serde(default)]
    album_artist: String,
    #[serde(default)]
    album: String,
    #[serde(default)]
    artist: String,
}

pub(crate) fn norm_key(value: &str) -> String {
    let normalized: String = value.nfkc().collect();
    let folded = icu_casemap::CaseMapper::new().fold_string(&normalized);
    folded.split_whitespace().collect::<Vec<_>>().join(" ")
}

async fn info(
    State(state): State<AppState>,
    _creds: Credentials,
    Path(owner_type): Path<String>,
    Query(query): Query<InfoQuery>,
) -> ApiResult<Json<Value>> {
    let key = match query.key.filter(|k| !k.is_empty()) {
        Some(key) => key,
        None if owner_type == "album" => format!(
            "{}|{}",
            norm_key(&query.album_artist),
            norm_key(&query.album)
        ),
        None if owner_type == "artist" => norm_key(&query.artist),
        None => return Err(ApiError::BadRequest("owner_type: album | artist".into())),
    };
    let lookup = key.clone();
    let rows = state.db.call(move |conn| {
        let mut stmt = conn.prepare("SELECT kind,mime,source,updated_at,crop FROM media WHERE owner_type=? AND owner_key=?")?;
        let rows = stmt.query_map(params![owner_type,lookup], |r| Ok((r.get::<_,String>(0)?,r.get::<_,String>(1)?,r.get::<_,String>(2)?,r.get::<_,i64>(3)?,r.get::<_,Option<String>>(4)?)))?;
        rows.collect::<rusqlite::Result<Vec<_>>>()
    }).await?;
    let mut media = serde_json::Map::new();
    for (kind, mime, source, updated_at, crop) in rows {
        let crop: Value = match crop.filter(|s| !s.is_empty()) {
            Some(s) => serde_json::from_str(&s).map_err(|e| ApiError::Internal(e.to_string()))?,
            None => Value::Null,
        };
        media.insert(
            kind,
            json!({"mime":mime,"source":source,"updated_at":updated_at,"crop":crop}),
        );
    }
    Ok(Json(json!({"key":key,"media":media})))
}

async fn remove(
    State(state): State<AppState>,
    _creds: Credentials,
    Path((owner_type, kind)): Path<(String, String)>,
    Query(query): Query<MediaKey>,
) -> ApiResult<Json<Value>> {
    use rusqlite::OptionalExtension;
    let root = state.cfg.media_dir();
    let result = tokio::task::spawn_blocking(move || -> ApiResult<bool> {
        let conn = state.db.connect()?;
        let path: Option<String> = conn
            .query_row(
                "SELECT file FROM media WHERE owner_type=? AND owner_key=? AND kind=?",
                params![owner_type, query.key, kind],
                |r| r.get(0),
            )
            .optional()?;
        let Some(path) = path else {
            return Ok(false);
        };
        match std::fs::remove_file(root.join(path)) {
            Ok(()) => (),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => (),
            Err(e) => return Err(ApiError::Internal(format!("удаление медиа: {e}"))),
        }
        conn.execute(
            "DELETE FROM media WHERE owner_type=? AND owner_key=? AND kind=?",
            params![owner_type, query.key, kind],
        )?;
        Ok(true)
    })
    .await??;
    if !result {
        return Err(ApiError::NotFound("нет медиа".into()));
    }
    Ok(Json(json!({"ok":true})))
}

fn parse_byte_range(header: &str, total: u64) -> Option<(u64, u64)> {
    let spec = header.trim().strip_prefix("bytes=")?;
    if spec.contains(',') || total == 0 {
        return None;
    }
    let (start_s, end_s) = spec.split_once('-')?;
    if start_s.is_empty() {
        let suffix: u64 = end_s.parse().ok()?;
        if suffix == 0 {
            return None;
        }
        let len = suffix.min(total);
        Some((total - len, total - 1))
    } else {
        let start: u64 = start_s.parse().ok()?;
        if start >= total {
            return None;
        }
        let end = if end_s.is_empty() {
            total - 1
        } else {
            end_s.parse::<u64>().ok()?.min(total - 1)
        };
        if end < start {
            return None;
        }
        Some((start, end))
    }
}

async fn file(
    State(state): State<AppState>,
    _creds: Credentials,
    headers: axum::http::HeaderMap,
    Path((owner_type, kind)): Path<(String, String)>,
    Query(query): Query<MediaKey>,
) -> ApiResult<Response<Body>> {
    use rusqlite::OptionalExtension;
    use tokio::io::{AsyncReadExt, AsyncSeekExt};
    let row = state
        .db
        .call(move |conn| {
            conn.query_row(
                "SELECT file,mime FROM media WHERE owner_type=? AND owner_key=? AND kind=?",
                params![owner_type, query.key, kind],
                |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)),
            )
            .optional()
        })
        .await?;
    let (path, mime) = row.ok_or_else(|| ApiError::NotFound("нет медиа".into()))?;
    let full_path = state.cfg.media_dir().join(&path);
    let (serve_path, serve_mime) = if query.poster.as_deref() == Some("1") && mime == "video/mp4" {
        let size = query.size;
        let p = tokio::task::spawn_blocking(move || poster_file(&full_path, size)).await??;
        (p, "image/jpeg".to_owned())
    } else {
        (full_path, mime)
    };
    let mut file = tokio::fs::File::open(&serve_path)
        .await
        .map_err(|_| ApiError::NotFound("нет медиа".into()))?;
    let meta = file
        .metadata()
        .await
        .map_err(|_| ApiError::NotFound("нет медиа".into()))?;
    if !meta.is_file() {
        return Err(ApiError::NotFound("нет медиа".into()));
    }
    let total = meta.len();
    let cache = if query.poster.as_deref() == Some("1") {
        "private, max-age=604800"
    } else {
        "private, max-age=86400"
    };
    if let Some(range_val) = headers.get(header::RANGE).and_then(|v| v.to_str().ok()) {
        let Some((start, end)) = parse_byte_range(range_val, total) else {
            return Response::builder()
                .status(axum::http::StatusCode::RANGE_NOT_SATISFIABLE)
                .header(header::ACCEPT_RANGES, "bytes")
                .header(header::CONTENT_RANGE, format!("bytes */{total}"))
                .body(Body::empty())
                .map_err(|e| ApiError::Internal(e.to_string()));
        };
        let len = end - start + 1;
        file.seek(std::io::SeekFrom::Start(start))
            .await
            .map_err(|e| ApiError::Internal(e.to_string()))?;
        return Response::builder()
            .status(axum::http::StatusCode::PARTIAL_CONTENT)
            .header(header::CONTENT_TYPE, serve_mime)
            .header(header::CACHE_CONTROL, cache)
            .header(header::ACCEPT_RANGES, "bytes")
            .header(header::CONTENT_LENGTH, len.to_string())
            .header(header::CONTENT_RANGE, format!("bytes {start}-{end}/{total}"))
            .body(Body::from_stream(tokio_util::io::ReaderStream::new(file.take(len))))
            .map_err(|e| ApiError::Internal(e.to_string()));
    }
    Response::builder()
        .header(header::CONTENT_TYPE, serve_mime)
        .header(header::CACHE_CONTROL, cache)
        .header(header::ACCEPT_RANGES, "bytes")
        .header(header::CONTENT_LENGTH, total.to_string())
        .body(Body::from_stream(tokio_util::io::ReaderStream::new(file)))
        .map_err(|e| ApiError::Internal(e.to_string()))
}

#[derive(Deserialize)]
struct MediaKey {
    key: String,
    poster: Option<String>,
    size: Option<u32>,
}

#[derive(Deserialize, serde::Serialize)]
struct Crop {
    x: f64,
    y: f64,
    w: f64,
    h: f64,
}

async fn crop(
    State(state): State<AppState>,
    _creds: Credentials,
    Path((owner_type, kind)): Path<(String, String)>,
    Query(query): Query<MediaKey>,
    ApiJson(crop): ApiJson<Crop>,
) -> ApiResult<Json<Value>> {
    if [crop.x, crop.y, crop.w, crop.h]
        .iter()
        .any(|v| !(0.0..=1.0).contains(v))
    {
        return Err(ApiError::Unprocessable("неверный кадр".into()));
    }
    if crop.x + crop.w > 1.001 || crop.y + crop.h > 1.001 {
        return Err(ApiError::BadRequest("кадр выходит за картинку".into()));
    }
    let value = serde_json::to_string(&crop).map_err(|e| ApiError::Internal(e.to_string()))?;
    let updated = state
        .db
        .call(move |conn| {
            conn.execute(
                "UPDATE media SET crop=? WHERE owner_type=? AND owner_key=? AND kind=?",
                params![value, owner_type, query.key, kind],
            )
        })
        .await?;
    if updated == 0 {
        return Err(ApiError::NotFound("нет медиа".into()));
    }
    Ok(Json(json!({"ok":true})))
}

#[derive(Deserialize)]
struct KeysQuery {
    kind: Option<String>,
}

async fn keys(
    State(state): State<AppState>,
    _creds: Credentials,
    Path(owner_type): Path<String>,
    Query(query): Query<KeysQuery>,
) -> ApiResult<Json<Value>> {
    let kind = query.kind.unwrap_or_else(|| "animated".into());
    let keys = state
        .db
        .call(move |conn| {
            let mut stmt =
                conn.prepare("SELECT owner_key FROM media WHERE owner_type=? AND kind=?")?;
            let rows = stmt.query_map(params![owner_type, kind], |row| row.get::<_, String>(0))?;
            rows.collect::<rusqlite::Result<Vec<_>>>()
        })
        .await?;
    Ok(Json(json!(keys)))
}

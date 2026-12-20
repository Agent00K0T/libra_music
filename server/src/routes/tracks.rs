//! Работа с музыкальными файлами. Чтение тегов основано на адаптере server/lofty_adapter (MIT).
use crate::{
    error::{ApiError, ApiResult},
    nd::Credentials,
    proxy,
    state::AppState,
};
use axum::{
    extract::{Path, Request, State},
    http::{header, HeaderValue},
    response::{IntoResponse, Response},
    routing::get,
    Json, Router,
};
use lofty::{
    config::WriteOptions,
    file::{AudioFile, FileType, TaggedFileExt},
    ogg::tag::VorbisComments,
    picture::{MimeType, Picture, PictureType},
    probe::Probe,
    tag::{ItemKey, TagExt},
};
use serde_json::{json, Value};
use tower::ServiceExt;
use unicode_normalization::UnicodeNormalization;

pub fn router() -> Router<AppState> {
    Router::new()
        .route(
            "/api/tracks/{song_id}/tags",
            get(tags).patch(super::tag_edit::edit_track_route).fallback(proxy::proxy),
        )
        .route(
            "/api/tracks/{song_id}/file",
            get(file).fallback(proxy::proxy),
        )
}

/// Пока сохраняется Python, файлы с обложкой или особым именем передаются ему.
async fn file(
    State(state): State<AppState>,
    creds: Credentials,
    Path(song_id): Path<String>,
    request: Request,
) -> ApiResult<Response> {
    let path = song_path(&state, &creds, song_id).await?;
    let root = tokio::fs::canonicalize(&state.cfg.library_dir)
        .await
        .map_err(|e| ApiError::NotFound(e.to_string()))?;
    let relative = path
        .strip_prefix(root)
        .map_err(|e| ApiError::Internal(e.to_string()))?
        .to_string_lossy()
        .to_string();
    let art = state
        .db
        .call(move |conn| crate::artwork::resolve_track(conn, &relative))
        .await?;
    let filename = if art.managed {
        let path = path.clone();
        tokio::task::spawn_blocking(move || managed_filename(&path)).await??
    } else {
        path.file_name()
            .unwrap_or_default()
            .to_string_lossy()
            .to_string()
    };
    let encoded = filename
        .as_bytes()
        .iter()
        .map(|b| {
            if b.is_ascii_alphanumeric() || b"!#$&+-.^_`|~".contains(b) {
                (*b as char).to_string()
            } else {
                format!("%{b:02X}")
            }
        })
        .collect::<String>();
    let disposition = HeaderValue::from_str(&format!("attachment; filename*=UTF-8''{encoded}"))
        .map_err(|e| ApiError::Internal(e.to_string()))?;
    // если обложка уже вшита в файл (фоновая запись), отдаём файл как есть, без пересборки;
    // пересборка копии — только запасной вариант для файлов, куда фон ещё не дошёл
    let already_embedded = if art.art.is_empty() {
        false
    } else {
        let source = path.clone();
        tokio::task::spawn_blocking(move || {
            crate::tags::read_embedded_cover(&source).map(|o| o.is_some()).unwrap_or(false)
        })
        .await
        .unwrap_or(false)
    };
    let temp_path = if art.art.is_empty() || already_embedded {
        None
    } else {
        let source = path.clone();
        let artwork_dir = state.cfg.artwork_dir.clone();
        let tmp_dir = state.cfg.data_dir.join("tmp");
        Some(
            tokio::task::spawn_blocking(move || {
                copy_with_cover(&source, &artwork_dir, &art.art, &tmp_dir)
            })
            .await??,
        )
        .flatten()
    };
    let served_path = temp_path
        .as_ref()
        .map(|p| p.as_ref())
        .unwrap_or(path.as_path());
    let mut response = tower_http::services::ServeFile::new(served_path)
        .oneshot(request)
        .await
        .unwrap_or_else(|e| match e {})
        .into_response();
    response
        .headers_mut()
        .insert(header::CONTENT_DISPOSITION, disposition);
    // ServeFile уже открыл файл; в Linux его можно удалить, не прерывая поток.
    drop(temp_path);
    Ok(response)
}

fn managed_filename(path: &std::path::Path) -> ApiResult<String> {
    let file = Probe::open(path)
        .map_err(|e| ApiError::BadRequest(e.to_string()))?
        .guess_file_type()
        .map_err(|e| ApiError::BadRequest(e.to_string()))?
        .read()
        .map_err(|e| ApiError::BadRequest(e.to_string()))?;
    let tag = file.primary_tag().or_else(|| file.first_tag());
    let first = |key| {
        tag.and_then(|t| t.get_strings(key).next())
            .unwrap_or("")
            .trim()
            .to_owned()
    };
    let number = |key, total| -> u32 {
        let mut s = first(key);
        if s.is_empty() {
            let t = first(total);
            if t.ends_with('/') {
                s = t.trim_end_matches('/').to_owned();
            }
        }
        s.split('/')
            .next()
            .unwrap_or("")
            .chars()
            .take(4)
            .filter(|c| c.is_ascii_digit())
            .collect::<String>()
            .parse()
            .unwrap_or(0)
    };
    let title: String = first(ItemKey::TrackTitle)
        .nfc()
        .map(|c| {
            if (c as u32) < 32 || "<>:\"/\\|?*".contains(c) {
                '_'
            } else {
                c
            }
        })
        .collect();
    let title = title.split_whitespace().collect::<Vec<_>>().join(" ");
    let mut title = title.trim_matches([' ', '.']).to_owned();
    if title.is_empty() {
        title = "Без названия".into();
    }
    while title.len() > 120 {
        title.pop();
    }
    title = title.trim_end_matches([' ', '.']).to_owned();
    if title.is_empty() {
        title = "Без названия".into();
    }
    let track = number(ItemKey::TrackNumber, ItemKey::TrackTotal);
    let disc = number(ItemKey::DiscNumber, ItemKey::DiscTotal);
    let prefix = if track == 0 {
        String::new()
    } else if disc > 1 {
        format!("{disc}-{track:02} ")
    } else {
        format!("{track:02} ")
    };
    let ext = path
        .extension()
        .map(|v| format!(".{}", v.to_string_lossy().to_lowercase()))
        .unwrap_or_default();
    Ok(format!("{prefix}{title}{ext}"))
}

pub(crate) fn copy_with_cover(
    source: &std::path::Path,
    artwork_dir: &std::path::Path,
    art: &str,
    tmp_dir: &std::path::Path,
) -> ApiResult<Option<tempfile::TempPath>> {
    let pic = crate::artwork::embed(artwork_dir, art)
        .map_err(|e| ApiError::Internal(format!("обложка: {e}")))?;
    let Some((bytes, mime)) = pic else {
        return Ok(None);
    };
    std::fs::create_dir_all(tmp_dir).map_err(|e| ApiError::Internal(e.to_string()))?;
    let suffix = source
        .extension()
        .map(|s| format!(".{}", s.to_string_lossy()))
        .unwrap_or_default();
    let file = tempfile::Builder::new()
        .prefix("libra-")
        .suffix(&suffix)
        .tempfile_in(tmp_dir)
        .map_err(|e| ApiError::Internal(e.to_string()))?;
    std::fs::copy(source, file.path()).map_err(|e| ApiError::Internal(e.to_string()))?;
    if let Err(e) = write_cover(file.path(), bytes, mime) {
        tracing::warn!("обложка не вшита: {e}");
    }
    Ok(Some(file.into_temp_path()))
}

fn write_cover(
    path: &std::path::Path,
    bytes: Vec<u8>,
    mime: &str,
) -> Result<(), Box<dyn std::error::Error + Send + Sync>> {
    let mut file = Probe::open(path)?.guess_file_type()?.read()?;
    if file.primary_tag().is_none() {
        file.insert_tag(lofty::tag::Tag::new(file.primary_tag_type()));
    }
    let tag = file
        .primary_tag_mut()
        .ok_or("нет тега для записи обложки")?;
    while !tag.pictures().is_empty() {
        tag.remove_picture(0);
    }
    tag.push_picture(
        Picture::unchecked(bytes)
            .pic_type(PictureType::CoverFront)
            .mime_type(MimeType::from_str(mime))
            .build(),
    );
    if matches!(
        file.file_type(),
        FileType::Flac | FileType::Opus | FileType::Vorbis
    ) {
        let tag = file.primary_tag().ok_or("нет тега")?.clone();
        let concrete: VorbisComments = tag.into();
        concrete.save_to_path(path, WriteOptions::default())?;
    } else {
        file.save_to_path(path, WriteOptions::default())?;
    }
    Ok(())
}

async fn song_path(
    state: &AppState,
    creds: &Credentials,
    song_id: String,
) -> ApiResult<std::path::PathBuf> {
    let response = state.nd.call(creds, "getSong", &[("id", song_id)]).await?;
    let raw = response
        .get("song")
        .and_then(|s| s.get("path"))
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| ApiError::Navidrome {
            message: "Navidrome не отдал путь файла (включите DefaultReportRealPath)".into(),
            code: None,
        })?;
    let prefix = format!("{}/", state.nd.music_root());
    let relative = raw
        .strip_prefix(&prefix)
        .unwrap_or(raw)
        .trim_start_matches('/');
    let rel = std::path::Path::new(relative);
    if rel
        .components()
        .any(|c| matches!(c, std::path::Component::ParentDir))
    {
        return Err(ApiError::Navidrome {
            message: format!("подозрительный путь: {raw}"),
            code: None,
        });
    }
    let root = tokio::fs::canonicalize(&state.cfg.library_dir)
        .await
        .map_err(|e| ApiError::NotFound(e.to_string()))?;
    let path = tokio::fs::canonicalize(root.join(rel))
        .await
        .map_err(|e| ApiError::NotFound(e.to_string()))?;
    if !path.starts_with(&root)
        || !tokio::fs::metadata(&path)
            .await
            .map(|m| m.is_file())
            .unwrap_or(false)
    {
        return Err(ApiError::NotFound("файл трека не найден".into()));
    }
    Ok(path)
}

async fn tags(
    State(state): State<AppState>,
    creds: Credentials,
    Path(song_id): Path<String>,
) -> ApiResult<Json<Value>> {
    let response = state.nd.call(&creds, "getSong", &[("id", song_id)]).await?;
    let raw = response
        .get("song")
        .and_then(|s| s.get("path"))
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| ApiError::Navidrome {
            message: "Navidrome не отдал путь файла (включите DefaultReportRealPath)".into(),
            code: None,
        })?;
    let prefix = format!("{}/", state.nd.music_root());
    let relative = raw
        .strip_prefix(&prefix)
        .unwrap_or(raw)
        .trim_start_matches('/');
    let rel = std::path::Path::new(relative);
    if rel
        .components()
        .any(|c| matches!(c, std::path::Component::ParentDir))
    {
        return Err(ApiError::Navidrome {
            message: format!("подозрительный путь: {raw}"),
            code: None,
        });
    }
    let root = state.cfg.library_dir.clone();
    let db = state.db.clone();
    let rel = rel.to_path_buf();
    let result = tokio::task::spawn_blocking(move || -> ApiResult<Value> {
        let root = root.canonicalize().map_err(|e| ApiError::NotFound(e.to_string()))?;
        let path = root.join(rel).canonicalize().map_err(|e| ApiError::NotFound(e.to_string()))?;
        if !path.starts_with(&root) || !path.is_file() { return Err(ApiError::NotFound("файл трека не найден".into())); }
        // внешние метаданные важнее тегов в файле и читаются без открытия аудиофайла
        let shown = path.strip_prefix(&root).expect("путь внутри библиотеки").to_string_lossy().replace('\\', "/");
        if let Ok(conn) = db.connect() {
            if let Some(external) = crate::exttags::get(&conn, &shown) {
                return Ok(json!({"path": shown, "tags": external.to_dict()}));
            }
        }
        let file = Probe::open(&path).map_err(|e| ApiError::BadRequest(e.to_string()))?.guess_file_type().map_err(|e| ApiError::BadRequest(e.to_string()))?
            .read().map_err(|e| ApiError::BadRequest(e.to_string()))?;
        let tag = file.primary_tag().or_else(|| file.first_tag());
        let values = |key: ItemKey| -> Vec<String> { tag.map(|t| t.get_strings(key).map(str::to_owned).collect()).unwrap_or_default() };
        let first = |key: ItemKey| values(key).first().cloned().unwrap_or_default().trim().to_owned();
        let num = |key: ItemKey, total: Option<ItemKey>| -> u32 {
            let mut s = first(key);
            if s.is_empty() { if let Some(total) = total { let t = first(total); if t.ends_with('/') { s = t.trim_end_matches('/').to_owned(); } } }
            s.split('/').next().unwrap_or("").chars().take(4).filter(|c| c.is_ascii_digit()).collect::<String>().parse().unwrap_or(0)
        };
        let mut artists = values(ItemKey::TrackArtists);
        if artists.is_empty() { artists = values(ItemKey::TrackArtist); }
        Ok(json!({"path":path.strip_prefix(&root).expect("путь внутри библиотеки").to_string_lossy(), "tags":{
            "title":first(ItemKey::TrackTitle), "artists":artists,"album":first(ItemKey::AlbumTitle),
            "album_artist":first(ItemKey::AlbumArtist),"album_artists":values(ItemKey::AlbumArtists),
            "track":num(ItemKey::TrackNumber,Some(ItemKey::TrackTotal)),"disc":num(ItemKey::DiscNumber,Some(ItemKey::DiscTotal)),
            "year":num(ItemKey::RecordingDate,None),"genre":first(ItemKey::Genre),
            "has_cover":tag.map(|t| !t.pictures().is_empty()).unwrap_or(false),"duration_ms":file.properties().duration().as_millis() as u64
        }}))
    }).await??;
    Ok(Json(result))
}

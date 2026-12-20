//! Каталог, настройки, значки, установка (ZIP / GitHub) и вызов серверных плагинов.
use crate::{
    error::{ApiError, ApiJson, ApiResult},
    nd::Credentials,
    plugins, proxy,
    state::AppState,
};
use axum::{
    extract::{Path, State},
    http::{header, StatusCode},
    response::IntoResponse,
    routing::{delete, get, post},
    Json, Router,
};

fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
use rusqlite::{params, OptionalExtension};
use serde::Deserialize;
use serde_json::{json, Value};
use std::path::{Path as StdPath, PathBuf};

const MAX_PLUGIN_ZIP_BYTES: usize = 25 * 1024 * 1024;
const INSTALLED_KEY: &str = "installed_plugins";

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/plugins", get(catalog).fallback(proxy::proxy))
        .route(
            "/api/plugins/install/zip",
            post(install_zip).fallback(proxy::proxy),
        )
        .route(
            "/api/plugins/install/github",
            post(install_github).fallback(proxy::proxy),
        )
        .route(
            "/api/plugins/{plugin_id}",
            delete(uninstall).fallback(proxy::proxy),
        )
        .route(
            "/api/plugins/{plugin_id}/icon",
            get(icon).fallback(proxy::proxy),
        )
        .route(
            "/api/plugins/{plugin_id}/settings",
            get(get_settings).put(put_settings).fallback(proxy::proxy),
        )
        .route(
            "/api/plugins/{plugin_id}/{method}",
            post(call).fallback(proxy::proxy),
        )
}

/// Проверка прав владельца для установки/удаления плагинов.
/// Заранее подготовлено для профилей пользователей (раздел 18): если задан LIBRA_OWNER_USERNAME,
/// менять плагины может только он.
fn require_owner(creds: &Credentials) -> ApiResult<()> {
    if let Ok(owner) = std::env::var("LIBRA_OWNER_USERNAME") {
        let owner = owner.trim();
        if !owner.is_empty() && creds.username != owner {
            return Err(ApiError::Forbidden(
                "устанавливать и удалять плагины может только владелец".into(),
            ));
        }
    }
    Ok(())
}

async fn installed_ids(state: &AppState) -> Vec<String> {
    let raw: Option<String> = state
        .db
        .call(|c| {
            c.query_row(
                "SELECT value FROM user_settings WHERE username='' AND key=?1",
                [INSTALLED_KEY],
                |r| r.get(0),
            )
            .optional()
        })
        .await
        .ok()
        .flatten();
    raw.and_then(|s| serde_json::from_str::<Vec<String>>(&s).ok())
        .unwrap_or_default()
}

async fn save_installed_ids(state: &AppState, ids: Vec<String>) -> ApiResult<()> {
    let json = serde_json::to_string(&ids).unwrap_or_else(|_| "[]".into());
    let now = now_ms();
    state
        .db
        .call(move |c| {
            c.execute(
                "INSERT INTO user_settings(username, key, value, updated_at) VALUES ('', ?1, ?2, ?3) \
                 ON CONFLICT(username, key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at",
                params![INSTALLED_KEY, json, now],
            )?;
            Ok(())
        })
        .await?;
    Ok(())
}

async fn plugin_allowed(state: &AppState, id: &str) -> bool {
    if plugins::enabled(&state.cfg, id) {
        return true;
    }
    installed_ids(state).await.iter().any(|x| x == id)
}

async fn catalog(State(state): State<AppState>, _creds: Credentials) -> Json<Value> {
    let extra = installed_ids(&state).await;
    let mut list = plugins::catalog_with_extra(&state.cfg, &extra).await;
    if state.downloads.is_some()
        && !list
            .iter()
            .any(|p| p.get("id").and_then(Value::as_str) == Some("downloads"))
    {
        list.push(json!({
            "id": "downloads",
            "type": "server",
            "protocol": 1,
            "server": true,
            "clients": [],
            "name": "Загрузка по ссылкам",
            "description": "Загрузка музыки в библиотеку по ссылкам и подписки на авторов",
            "version": "",
            "has_icon": false,
            "permissions": ["network", "library.write"],
            "settings": [],
            "events": [],
            "ui": {},
            "removable": false,
            "i18n": {
                "ru": {
                    "name": "Загрузка по ссылкам",
                    "description": "Загрузка музыки в библиотеку по ссылкам и подписки на авторов"
                },
                "en": {
                    "name": "Link Downloader",
                    "description": "Download music to the library by link and subscribe to artists"
                }
            }
        }));
    }
    Json(json!({ "plugins": list }))
}

async fn icon(State(state): State<AppState>, Path(id): Path<String>) -> impl IntoResponse {
    let allowed = plugin_allowed(&state, &id).await;
    let Some((path, mime)) = plugins::icon_file_allowed(&state.cfg, &id, allowed).await else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let Ok(bytes) = tokio::fs::read(&path).await else {
        return StatusCode::NOT_FOUND.into_response();
    };
    ([(header::CONTENT_TYPE, mime)], bytes).into_response()
}

async fn get_settings(
    State(state): State<AppState>,
    creds: Credentials,
    Path(id): Path<String>,
) -> ApiResult<Json<Value>> {
    if !plugins::valid_plugin_id(&id) {
        return Err(ApiError::BadRequest("неверный id плагина".into()));
    }
    let key = format!("plugin_settings:{id}");
    let user = creds.username.clone();
    let raw: Option<String> = state
        .db
        .call(move |c| {
            c.query_row(
                "SELECT value FROM user_settings WHERE username=?1 AND key=?2",
                params![user, key],
                |r| r.get(0),
            )
            .optional()
        })
        .await?;
    let val = raw
        .and_then(|s| serde_json::from_str::<Value>(&s).ok())
        .filter(|v| v.is_object())
        .unwrap_or_else(|| json!({}));
    Ok(Json(json!({ "settings": val })))
}

async fn put_settings(
    State(state): State<AppState>,
    creds: Credentials,
    Path(id): Path<String>,
    ApiJson(body): ApiJson<Value>,
) -> ApiResult<Json<Value>> {
    if !plugins::valid_plugin_id(&id) {
        return Err(ApiError::BadRequest("неверный id плагина".into()));
    }
    let settings = body
        .get("settings")
        .filter(|v| v.is_object())
        .cloned()
        .unwrap_or_else(|| json!({}));
    let key = format!("plugin_settings:{id}");
    let user = creds.username.clone();
    let serialized = serde_json::to_string(&settings).unwrap_or_else(|_| "{}".into());
    let now = now_ms();
    state
        .db
        .call(move |c| {
            c.execute(
                "INSERT INTO user_settings(username, key, value, updated_at) VALUES (?1, ?2, ?3, ?4) \
                 ON CONFLICT(username, key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at",
                params![user, key, serialized, now],
            )?;
            Ok(())
        })
        .await?;
    Ok(Json(json!({ "ok": true, "settings": settings })))
}

async fn call(
    State(state): State<AppState>,
    creds: Credentials,
    Path((id, method)): Path<(String, String)>,
    ApiJson(input): ApiJson<Value>,
) -> ApiResult<Json<Value>> {
    if plugins::enabled(&state.cfg, &id) {
        Ok(Json(
            plugins::call_user(&state.cfg, &id, &method, &creds.username, input).await?,
        ))
    } else if installed_ids(&state).await.iter().any(|x| x == &id) {
        Ok(Json(
            plugins::call_user_dynamic(&state.cfg, &id, &method, &creds.username, input).await?,
        ))
    } else {
        Err(ApiError::Unavailable("плагин недоступен".into()))
    }
}

/// Найти корень плагина (сам каталог или единственная вложенная папка, как в архиве GitHub).
fn find_plugin_root(extract_dir: &StdPath) -> ApiResult<PathBuf> {
    if extract_dir.join("plugin.json").is_file() {
        return Ok(extract_dir.to_path_buf());
    }
    let dirs: Vec<PathBuf> = std::fs::read_dir(extract_dir)
        .map_err(|e| ApiError::Internal(e.to_string()))?
        .flatten()
        .map(|e| e.path())
        .filter(|p| p.is_dir())
        .collect();
    if dirs.len() == 1 && dirs[0].join("plugin.json").is_file() {
        return Ok(dirs[0].clone());
    }
    Err(ApiError::BadRequest(
        "в архиве не найден plugin.json (ожидается в корне или в одной папке)".into(),
    ))
}

fn copy_dir_safe(src: &StdPath, dst: &StdPath) -> ApiResult<()> {
    std::fs::create_dir_all(dst).map_err(|e| ApiError::Internal(e.to_string()))?;
    for entry in std::fs::read_dir(src).map_err(|e| ApiError::Internal(e.to_string()))? {
        let entry = entry.map_err(|e| ApiError::Internal(e.to_string()))?;
        let path = entry.path();
        let meta = std::fs::symlink_metadata(&path).map_err(|e| ApiError::Internal(e.to_string()))?;
        if meta.file_type().is_symlink() {
            return Err(ApiError::BadRequest(
                "архив плагина содержит запрещённые символические ссылки".into(),
            ));
        }
        let target = dst.join(entry.file_name());
        if meta.is_dir() {
            copy_dir_safe(&path, &target)?;
        } else if meta.is_file() {
            std::fs::copy(&path, &target).map_err(|e| ApiError::Internal(e.to_string()))?;
        }
    }
    Ok(())
}

async fn install_from_zip_bytes(state: &AppState, bytes: Vec<u8>) -> ApiResult<Json<Value>> {
    if bytes.is_empty() {
        return Err(ApiError::BadRequest("архив плагина пуст".into()));
    }
    if bytes.len() > MAX_PLUGIN_ZIP_BYTES {
        return Err(ApiError::BadRequest("архив плагина больше 25 МБ".into()));
    }
    let plugin_dir = state.cfg.plugin_dir.clone();
    let installed_id = tokio::task::spawn_blocking(move || -> ApiResult<String> {
        let tmp = tempfile::tempdir().map_err(|e| ApiError::Internal(e.to_string()))?;
        let zip_path = tmp.path().join("plugin.zip");
        let extract_dir = tmp.path().join("extract");
        std::fs::write(&zip_path, &bytes).map_err(|e| ApiError::Internal(e.to_string()))?;
        std::fs::create_dir_all(&extract_dir).map_err(|e| ApiError::Internal(e.to_string()))?;
        let status = std::process::Command::new("7z")
            .args(["x", "-y", "-p-", "-bd"])
            .arg(format!("-o{}", extract_dir.display()))
            .arg(&zip_path)
            .stdin(std::process::Stdio::null())
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::null())
            .status()
            .map_err(|e| ApiError::Internal(format!("не удалось запустить 7z: {e}")))?;
        if !status.success() {
            return Err(ApiError::BadRequest("не удалось распаковать ZIP-архив".into()));
        }
        let root = find_plugin_root(&extract_dir)?;
        let id = plugins::validate_plugin_dir(&root)?;
        std::fs::create_dir_all(&plugin_dir).map_err(|e| ApiError::Internal(e.to_string()))?;
        let dest = plugin_dir.join(&id);
        let staging = plugin_dir.join(format!(".tmp-{id}-{}", now_ms()));
        if let Err(e) = copy_dir_safe(&root, &staging) {
            let _ = std::fs::remove_dir_all(&staging);
            return Err(e);
        }
        if dest.exists() {
            let _ = std::fs::remove_dir_all(&dest);
        }
        std::fs::rename(&staging, &dest).map_err(|e| ApiError::Internal(e.to_string()))?;
        Ok(id)
    })
    .await
    .map_err(|e| ApiError::Internal(e.to_string()))??;

    if !plugins::enabled(&state.cfg, &installed_id) {
        let mut ids = installed_ids(state).await;
        if !ids.contains(&installed_id) {
            ids.push(installed_id.clone());
            save_installed_ids(state, ids).await?;
        }
    }
    let removable = !plugins::enabled(&state.cfg, &installed_id);
    let entry = plugins::manifest_entry(&state.cfg, &installed_id, removable)
        .await
        .unwrap_or_else(|| json!({ "id": installed_id }));
    Ok(Json(json!({ "ok": true, "plugin": entry })))
}

async fn install_zip(
    State(state): State<AppState>,
    creds: Credentials,
    request: axum::extract::Request,
) -> ApiResult<Json<Value>> {
    require_owner(&creds)?;
    let bytes = axum::body::to_bytes(request.into_body(), MAX_PLUGIN_ZIP_BYTES + 1)
        .await
        .map_err(|_| ApiError::BadRequest("архив плагина больше 25 МБ".into()))?;
    if bytes.len() > MAX_PLUGIN_ZIP_BYTES {
        return Err(ApiError::BadRequest("архив плагина больше 25 МБ".into()));
    }
    install_from_zip_bytes(&state, bytes.to_vec()).await
}

#[derive(Deserialize)]
struct GithubInstallIn {
    url: String,
}

fn github_zip_url(raw: &str) -> ApiResult<String> {
    let parsed = url::Url::parse(raw.trim())
        .map_err(|_| ApiError::BadRequest("укажите ссылку https://github.com/автор/репозиторий".into()))?;
    if parsed.scheme() != "https" || parsed.host_str() != Some("github.com") {
        return Err(ApiError::BadRequest(
            "поддерживаются только ссылки https://github.com/автор/репозиторий".into(),
        ));
    }
    let parts: Vec<&str> = parsed
        .path_segments()
        .map(|s| s.filter(|p| !p.is_empty()).collect())
        .unwrap_or_default();
    if parts.len() < 2 {
        return Err(ApiError::BadRequest(
            "в ссылке должны быть указаны автор и репозиторий GitHub".into(),
        ));
    }
    let owner = parts[0];
    let repo = parts[1].trim_end_matches(".git");
    if owner.is_empty() || repo.is_empty() || owner.contains("..") || repo.contains("..") {
        return Err(ApiError::BadRequest("неверная ссылка на репозиторий GitHub".into()));
    }
    Ok(format!("https://codeload.github.com/{owner}/{repo}/zip/HEAD"))
}

async fn install_github(
    State(state): State<AppState>,
    creds: Credentials,
    ApiJson(body): ApiJson<GithubInstallIn>,
) -> ApiResult<Json<Value>> {
    require_owner(&creds)?;
    let zip_url = github_zip_url(&body.url)?;
    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(45))
        .user_agent("libra-music-plugin-installer/1")
        .build()
        .map_err(|e| ApiError::Internal(e.to_string()))?;
    let resp = client
        .get(&zip_url)
        .send()
        .await
        .map_err(|e| ApiError::BadRequest(format!("не удалось скачать с GitHub: {e}")))?;
    if !resp.status().is_success() {
        return Err(ApiError::BadRequest(format!(
            "GitHub ответил ошибкой {}",
            resp.status().as_u16()
        )));
    }
    let bytes = resp
        .bytes()
        .await
        .map_err(|e| ApiError::BadRequest(format!("ошибка загрузки архива: {e}")))?;
    install_from_zip_bytes(&state, bytes.to_vec()).await
}

async fn uninstall(
    State(state): State<AppState>,
    creds: Credentials,
    Path(id): Path<String>,
) -> ApiResult<Json<Value>> {
    require_owner(&creds)?;
    if !plugins::valid_plugin_id(&id) {
        return Err(ApiError::BadRequest("неверный id плагина".into()));
    }
    if plugins::enabled(&state.cfg, &id) {
        return Err(ApiError::BadRequest(
            "системный плагин задан в настройках сервера и не удаляется из приложения".into(),
        ));
    }
    let mut ids = installed_ids(&state).await;
    if !ids.contains(&id) {
        return Err(ApiError::NotFound("плагин не найден".into()));
    }
    ids.retain(|x| x != &id);
    save_installed_ids(&state, ids).await?;
    let dir = state.cfg.plugin_dir.join(&id);
    if dir.exists() {
        let _ = tokio::fs::remove_dir_all(&dir).await;
    }
    Ok(Json(json!({ "ok": true })))
}

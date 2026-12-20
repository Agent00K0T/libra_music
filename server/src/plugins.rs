//! Независимый от языка вызов серверного компонента пакета плагина.
//! Протокол: один запрос JSON-RPC 2.0 и один ответ, каждый отдельной строкой UTF-8.
use crate::{
    config::Config,
    error::{ApiError, ApiResult},
};
use serde::Deserialize;
use serde_json::{json, Value};
use std::{collections::BTreeMap, path::PathBuf, process::Stdio, time::Duration};
use tokio::io::{AsyncReadExt, AsyncWriteExt};

const MAX_MESSAGE: u64 = 1024 * 1024;

#[derive(Debug, Deserialize, serde::Serialize, Clone)]
pub struct SettingField {
    pub key: String,
    #[serde(default)]
    pub label: String,
    #[serde(rename = "type", default = "default_setting_type")]
    pub field_type: String,
    #[serde(default)]
    pub default: Value,
    #[serde(default)]
    pub options: Vec<String>,
}

#[derive(Debug, Deserialize, serde::Serialize, Clone, Default)]
pub struct PluginLocale {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub description: Option<String>,
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub settings: BTreeMap<String, String>,
}

async fn load_plugin_i18n(dir: &std::path::Path) -> BTreeMap<String, PluginLocale> {
    let mut out = BTreeMap::new();
    let i18n_dir = dir.join("i18n");
    let Ok(mut entries) = tokio::fs::read_dir(&i18n_dir).await else { return out };
    while let Ok(Some(entry)) = entries.next_entry().await {
        let path = entry.path();
        if path.extension().and_then(|e| e.to_str()) != Some("json") { continue; }
        let Some(stem) = path.file_stem().and_then(|s| s.to_str()) else { continue };
        let lang = stem.to_ascii_lowercase();
        if lang.is_empty() || lang.len() > 16 || !lang.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-' || b == b'_') {
            continue;
        }
        let Ok(raw) = tokio::fs::read(&path).await else { continue };
        if raw.len() > MAX_MESSAGE as usize { continue; }
        if let Ok(locale) = serde_json::from_slice::<PluginLocale>(&raw) {
            out.insert(lang, locale);
        }
    }
    out
}

fn default_setting_type() -> String {
    "text".into()
}

#[derive(Debug, Deserialize)]
struct Manifest {
    id: String,
    #[serde(rename = "type")]
    plugin_type: String,
    protocol: u32,
    #[serde(default)]
    name: String,
    #[serde(default)]
    description: String,
    #[serde(default)]
    version: String,
    #[serde(default)]
    icon: String,
    #[serde(default)]
    permissions: Vec<String>,
    #[serde(default)]
    settings: Vec<SettingField>,
    #[serde(default)]
    events: Vec<String>,
    #[serde(default)]
    ui: Value,
    server: Option<ServerComponent>,
    #[serde(default)]
    clients: BTreeMap<String, Value>,
}

fn valid_icon_name(name: &str) -> bool {
    if name.is_empty() || name.len() > 64 || name.contains('/') || name.contains('\\') || name.contains("..") {
        return false;
    }
    let lower = name.to_ascii_lowercase();
    lower.ends_with(".svg")
        || lower.ends_with(".png")
        || lower.ends_with(".jpg")
        || lower.ends_with(".jpeg")
        || lower.ends_with(".webp")
}

pub fn valid_plugin_id(name: &str) -> bool {
    valid_name(name)
}

/// Файл значка плагина (проверенный и существующий) и его MIME-тип.
pub async fn icon_file(cfg: &Config, id: &str) -> Option<(PathBuf, &'static str)> {
    icon_file_allowed(cfg, id, enabled(cfg, id)).await
}

pub async fn icon_file_allowed(cfg: &Config, id: &str, allowed: bool) -> Option<(PathBuf, &'static str)> {
    if !valid_name(id) || !allowed {
        return None;
    }
    let dir = cfg.plugin_dir.join(id);
    let raw = tokio::fs::read(dir.join("plugin.json")).await.ok()?;
    if raw.len() > MAX_MESSAGE as usize {
        return None;
    }
    let manifest: Manifest = serde_json::from_slice(&raw).ok()?;
    if manifest.id != id || manifest.protocol != 1 || !valid_icon_name(&manifest.icon) {
        return None;
    }
    let path = dir.join(&manifest.icon);
    let meta = tokio::fs::metadata(&path).await.ok()?;
    if !meta.is_file() {
        return None;
    }
    let lower = manifest.icon.to_ascii_lowercase();
    let mime = if lower.ends_with(".svg") {
        "image/svg+xml"
    } else if lower.ends_with(".png") {
        "image/png"
    } else if lower.ends_with(".webp") {
        "image/webp"
    } else {
        "image/jpeg"
    };
    Some((path, mime))
}

#[derive(Debug, Deserialize)]
struct ServerComponent {
    command: Vec<String>,
    capabilities: Vec<String>,
    #[serde(default)]
    internal_capabilities: Vec<String>,
}

fn valid_name(name: &str) -> bool {
    !name.is_empty()
        && name.len() <= 64
        && name.as_bytes()[0].is_ascii_lowercase()
        && name
            .bytes()
            .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == b'_' || c == b'-')
}

fn unavailable() -> ApiError {
    ApiError::Unavailable("плагин недоступен".into())
}

pub fn enabled(cfg: &Config, plugin_id: &str) -> bool {
    cfg.server_plugins
        .split(',')
        .map(str::trim)
        .any(|s| s == plugin_id)
}

pub async fn manifest_entry(cfg: &Config, id: &str, removable: bool) -> Option<Value> {
    if !valid_name(id) {
        return None;
    }
    let raw = tokio::fs::read(cfg.plugin_dir.join(id).join("plugin.json")).await.ok()?;
    if raw.len() > MAX_MESSAGE as usize {
        return None;
    }
    let manifest = serde_json::from_slice::<Manifest>(&raw).ok()?;
    if manifest.id != id
        || manifest.protocol != 1
        || !matches!(manifest.plugin_type.as_str(), "server" | "common" | "platform")
    {
        return None;
    }
    let server = manifest.server.is_some()
        && matches!(manifest.plugin_type.as_str(), "server" | "common");
    let mut clients = Vec::new();
    if matches!(manifest.plugin_type.as_str(), "common" | "platform") {
        for platform in ["android", "linux"] {
            if manifest.clients.contains_key(platform) {
                clients.push(platform);
            }
        }
    }
    let has_icon = valid_icon_name(&manifest.icon)
        && tokio::fs::metadata(cfg.plugin_dir.join(id).join(&manifest.icon))
            .await
            .map(|m| m.is_file())
            .unwrap_or(false);
    let i18n = load_plugin_i18n(&cfg.plugin_dir.join(id)).await;
    Some(json!({
        "id": id,
        "type": manifest.plugin_type,
        "protocol": manifest.protocol,
        "server": server,
        "clients": clients,
        "name": manifest.name,
        "description": manifest.description,
        "version": manifest.version,
        "has_icon": has_icon,
        "permissions": manifest.permissions,
        "settings": manifest.settings,
        "events": manifest.events,
        "ui": manifest.ui,
        "removable": removable,
        "i18n": i18n,
    }))
}

/// Проверить `plugin.json` в произвольной папке перед установкой и вернуть его `id`.
pub fn validate_plugin_dir(dir: &std::path::Path) -> ApiResult<String> {
    let raw = std::fs::read(dir.join("plugin.json"))
        .map_err(|_| ApiError::BadRequest("в архиве не найден plugin.json".into()))?;
    if raw.len() > MAX_MESSAGE as usize {
        return Err(ApiError::BadRequest("файл plugin.json слишком большой".into()));
    }
    let manifest: Manifest = serde_json::from_slice(&raw)
        .map_err(|e| ApiError::BadRequest(format!("неверный plugin.json: {e}")))?;
    if !valid_name(&manifest.id) {
        return Err(ApiError::BadRequest("недопустимый id плагина в plugin.json".into()));
    }
    if manifest.protocol != 1 {
        return Err(ApiError::BadRequest("поддерживается только protocol: 1".into()));
    }
    if !matches!(manifest.plugin_type.as_str(), "server" | "common" | "platform") {
        return Err(ApiError::BadRequest("недопустимый type плагина в plugin.json".into()));
    }
    if !manifest.icon.is_empty() && !valid_icon_name(&manifest.icon) {
        return Err(ApiError::BadRequest("недопустимое имя файла значка".into()));
    }
    Ok(manifest.id)
}

/// Метаданные включённых пакетов без команд запуска и приватных настроек.
pub async fn catalog(cfg: &Config) -> Vec<Value> {
    catalog_with_extra(cfg, &[]).await
}

pub async fn catalog_with_extra(cfg: &Config, extra_ids: &[String]) -> Vec<Value> {
    let mut result = Vec::new();
    let mut seen = std::collections::HashSet::new();
    for id in cfg
        .server_plugins
        .split(',')
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        if !valid_name(id) || !seen.insert(id.to_owned()) {
            continue;
        }
        if let Some(entry) = manifest_entry(cfg, id, false).await {
            result.push(entry);
        }
    }
    for id in extra_ids {
        if !valid_name(id) || !seen.insert(id.clone()) {
            continue;
        }
        if let Some(entry) = manifest_entry(cfg, id, true).await {
            result.push(entry);
        }
    }
    result
}

/// Плагин выполняется отдельным процессом на один запрос; никакого опроса в фоне нет.
pub async fn call(
    cfg: &Config,
    plugin_id: &str,
    method: &str,
    user: &str,
    input: Value,
) -> ApiResult<Value> {
    call_inner(cfg, plugin_id, method, user, input, true, None, 65).await
}

/// Обычный вызов из клиентского API не может вызывать внутренние операции.
pub async fn call_user(
    cfg: &Config,
    plugin_id: &str,
    method: &str,
    user: &str,
    input: Value,
) -> ApiResult<Value> {
    call_inner(cfg, plugin_id, method, user, input, false, None, 65).await
}

/// Вызов плагина, установленного динамически через каталог (проверка уже сделана вызывающим).
pub async fn call_user_dynamic(
    cfg: &Config,
    plugin_id: &str,
    method: &str,
    user: &str,
    input: Value,
) -> ApiResult<Value> {
    let mut cfg_copy = cfg.clone();
    if !enabled(&cfg_copy, plugin_id) {
        if cfg_copy.server_plugins.trim().is_empty() {
            cfg_copy.server_plugins = plugin_id.to_owned();
        } else {
            cfg_copy.server_plugins = format!("{},{plugin_id}", cfg_copy.server_plugins);
        }
    }
    call_inner(&cfg_copy, plugin_id, method, user, input, false, None, 65).await
}

pub struct Artifact {
    pub result: Value,
    workspace: tempfile::TempDir,
}

impl Artifact {
    pub fn file(&self) -> ApiResult<PathBuf> {
        let name = self
            .result
            .get("file")
            .and_then(Value::as_str)
            .ok_or_else(unavailable)?;
        if name != "artifact.png"
            && name != "artifact.jpg"
            && name != "artifact.webp"
            && name != "artifact.mp4"
        {
            return Err(unavailable());
        }
        let path = self.workspace.path().join(name);
        let meta = std::fs::symlink_metadata(&path).map_err(|_| unavailable())?;
        if !meta.file_type().is_file() {
            return Err(unavailable());
        }
        Ok(path)
    }
}

/// Файлы плагина остаются в отдельной временной папке до обработки сервером.
pub async fn call_artifact(
    cfg: &Config,
    plugin_id: &str,
    method: &str,
    user: &str,
    input: Value,
    timeout: u64,
) -> ApiResult<Artifact> {
    let root = cfg.data_dir.join("tmp");
    tokio::fs::create_dir_all(&root)
        .await
        .map_err(|e| ApiError::Internal(e.to_string()))?;
    let workspace = tempfile::Builder::new()
        .prefix("plugin-")
        .tempdir_in(root)
        .map_err(|e| ApiError::Internal(e.to_string()))?;
    let result = call_inner(
        cfg,
        plugin_id,
        method,
        user,
        input,
        true,
        Some(workspace.path()),
        timeout,
    )
    .await?;
    Ok(Artifact { result, workspace })
}

async fn call_inner(
    cfg: &Config,
    plugin_id: &str,
    method: &str,
    user: &str,
    input: Value,
    internal: bool,
    workspace: Option<&std::path::Path>,
    timeout: u64,
) -> ApiResult<Value> {
    if !valid_name(plugin_id)
        || method.is_empty()
        || method.len() > 128
        || !method
            .bytes()
            .all(|c| c.is_ascii_alphanumeric() || b"._-".contains(&c))
    {
        return Err(unavailable());
    }
    if !enabled(cfg, plugin_id) {
        return Err(unavailable());
    }
    let root = cfg.plugin_dir.join(plugin_id);
    let raw = tokio::fs::read(root.join("plugin.json"))
        .await
        .map_err(|_| unavailable())?;
    if raw.len() > MAX_MESSAGE as usize {
        return Err(unavailable());
    }
    let manifest: Manifest = serde_json::from_slice(&raw).map_err(|_| unavailable())?;
    if manifest.id != plugin_id
        || manifest.protocol != 1
        || !matches!(manifest.plugin_type.as_str(), "server" | "common")
    {
        return Err(unavailable());
    }
    let component = manifest.server.ok_or_else(unavailable)?;
    if component.command.is_empty()
        || component.command[0].is_empty()
        || !(component.capabilities.iter().any(|c| c == method)
            || (internal && component.internal_capabilities.iter().any(|c| c == method)))
    {
        return Err(unavailable());
    }
    let cwd = tokio::fs::canonicalize(root)
        .await
        .map_err(|_| unavailable())?;
    let name = &component.command[0];
    let program = PathBuf::from(name);
    let program = if program.is_relative() && name.contains('/') {
        cwd.join(program)
    } else {
        program
    };
    let mut command = tokio::process::Command::new(program);
    command
        .args(&component.command[1..])
        .current_dir(cwd)
        .env_clear()
        .env("PATH", "/usr/local/bin:/usr/bin:/bin")
        .env("LANG", "C.UTF-8")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .kill_on_drop(true);
    if plugin_id == "apple" {
        command.env("LIBRA_ITUNES_SEARCH_URL", &cfg.itunes_search_url);
        command.env("LIBRA_FFMPEG", &cfg.ffmpeg);
    }
    if let Some(path) = workspace {
        command.env("LIBRA_PLUGIN_WORK_DIR", path);
    }
    let mut child = command.spawn().map_err(|e| {
        tracing::warn!("плагин {plugin_id}: запуск: {e}");
        unavailable()
    })?;
    let req = serde_json::to_vec(
        &json!({"jsonrpc":"2.0","id":1,"method":method,"params":{"user":user,"input":input}}),
    )
    .map_err(|e| ApiError::Internal(e.to_string()))?;
    if req.len() > MAX_MESSAGE as usize {
        return Err(ApiError::BadRequest(
            "слишком большой запрос к плагину".into(),
        ));
    }
    let mut stdin = child.stdin.take().ok_or_else(unavailable)?;
    let mut stdout = child
        .stdout
        .take()
        .ok_or_else(unavailable)?
        .take(MAX_MESSAGE + 1);
    let exchange = async {
        stdin.write_all(&req).await.map_err(|_| unavailable())?;
        stdin.write_all(b"\n").await.map_err(|_| unavailable())?;
        stdin.shutdown().await.map_err(|_| unavailable())?;
        drop(stdin);
        let mut bytes = Vec::new();
        stdout
            .read_to_end(&mut bytes)
            .await
            .map_err(|_| unavailable())?;
        if bytes.len() > MAX_MESSAGE as usize {
            return Err(unavailable());
        }
        let status = child.wait().await.map_err(|_| unavailable())?;
        if !status.success() {
            return Err(unavailable());
        }
        let value: Value = serde_json::from_slice(&bytes).map_err(|_| unavailable())?;
        if value.get("jsonrpc").and_then(Value::as_str) != Some("2.0")
            || value.get("id") != Some(&json!(1))
        {
            return Err(unavailable());
        }
        if let Some(error) = value.get("error") {
            let msg = error
                .get("message")
                .and_then(Value::as_str)
                .unwrap_or("ошибка плагина");
            let msg: String = msg.chars().take(500).collect();
            return Err(
                match error.pointer("/data/http_status").and_then(Value::as_u64) {
                    Some(404) => ApiError::NotFound(msg),
                    Some(409) => ApiError::Conflict(msg),
                    Some(422) => ApiError::Unprocessable(msg),
                    Some(502) => ApiError::Upstream(msg),
                    Some(503) => ApiError::Unavailable(msg),
                    _ => ApiError::BadRequest(msg),
                },
            );
        }
        value.get("result").cloned().ok_or_else(unavailable)
    };
    tokio::time::timeout(Duration::from_secs(timeout), exchange)
        .await
        .map_err(|_| ApiError::Unavailable("плагин не ответил вовремя".into()))?
}

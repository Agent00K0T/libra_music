//! Клиент Subsonic API Navidrome (порт navidrome.py; пока только вход и общий вызов).

use std::time::Duration;

use serde_json::Value;

use crate::util::random_hex;

pub const API_VERSION: &str = "1.16.1";
pub const CLIENT: &str = "libra-core";

#[derive(Debug, thiserror::Error)]
pub enum NdError {
    #[error("{message}")]
    Api { message: String, code: Option<i64> },
    #[error("Navidrome недоступен: {0}")]
    Http(#[from] reqwest::Error),
}

/// Учётка Subsonic: соль + md5(пароль+соль). Сам пароль не хранится.
#[derive(Debug, Clone)]
pub struct Credentials {
    pub username: String,
    pub salt: String,
    pub token: String,
}

impl Credentials {
    pub fn from_password(username: &str, password: &str) -> Self {
        let salt = random_hex(8);
        let token = format!("{:x}", md5::compute(format!("{password}{salt}")));
        Credentials { username: username.to_string(), salt, token }
    }

    pub fn params(&self) -> Vec<(String, String)> {
        vec![
            ("u".into(), self.username.clone()),
            ("s".into(), self.salt.clone()),
            ("t".into(), self.token.clone()),
            ("v".into(), API_VERSION.into()),
            ("c".into(), CLIENT.into()),
            ("f".into(), "json".into()),
        ]
    }
}

#[derive(Clone)]
pub struct Navidrome {
    base_url: String,
    music_root: String,
    http: reqwest::Client,
}

impl Navidrome {
    pub fn new(base_url: &str, music_root: &str) -> Result<Self, reqwest::Error> {
        let http = reqwest::Client::builder().timeout(Duration::from_secs(30)).build()?;
        Ok(Navidrome {
            base_url: base_url.trim_end_matches('/').to_string(),
            music_root: music_root.trim_end_matches('/').to_string(),
            http,
        })
    }

    /// Путь, под которым Navidrome видит библиотеку (понадобится для `relative_path`).
    pub fn music_root(&self) -> &str {
        &self.music_root
    }

    /// Вызов метода Subsonic. Возвращает содержимое `subsonic-response` при `status == "ok"`.
    pub async fn call(
        &self,
        creds: &Credentials,
        method: &str,
        params: &[(&str, String)],
    ) -> Result<Value, NdError> {
        let mut query = creds.params();
        query.extend(params.iter().map(|(k, v)| (k.to_string(), v.clone())));
        let url = format!("{}/rest/{}", self.base_url, method);
        let response = self.http.get(url).query(&query).send().await?.error_for_status()?;
        let body: Value = response.json().await?;
        let inner = body.get("subsonic-response").cloned().unwrap_or(Value::Null);
        if inner.get("status").and_then(Value::as_str) != Some("ok") {
            let error = inner.get("error");
            let message = error
                .and_then(|e| e.get("message"))
                .and_then(Value::as_str)
                .unwrap_or("ошибка Navidrome")
                .to_string();
            let code = error.and_then(|e| e.get("code")).and_then(Value::as_i64);
            return Err(NdError::Api { message, code });
        }
        Ok(inner)
    }

    /// `Ok(false)` — Navidrome ответил отказом; `Err` — до него не достучались.
    pub async fn ping(&self, creds: &Credentials) -> Result<bool, NdError> {
        match self.call(creds, "ping", &[]).await {
            Ok(_) => Ok(true),
            Err(NdError::Api { .. }) => Ok(false),
            Err(e) => Err(e),
        }
    }

    /// Оригинал изображения Subsonic без изменения размера.
    async fn cover_art(&self, creds: &Credentials, id: &str) -> Result<Vec<u8>, NdError> {
        let mut query = creds.params();
        query.push(("id".into(), id.into()));
        let response = self.http.get(format!("{}/rest/getCoverArt",self.base_url)).query(&query).send().await?.error_for_status()?;
        let mime = response.headers().get(reqwest::header::CONTENT_TYPE).and_then(|v| v.to_str().ok()).unwrap_or("image/jpeg");
        if !mime.starts_with("image/") { return Err(NdError::Api { message: "обложка недоступна".into(), code: None }); }
        Ok(response.bytes().await?.to_vec())
    }

    pub async fn cover_original(&self, creds: &Credentials, id: &str) -> Result<Vec<u8>, NdError> {
        let placeholder = self.cover_art(creds, "").await?;
        if let Some(album_id) = id.strip_prefix("al-") {
            let album_id = album_id.split('_').next().unwrap_or("");
            let album = self.call(creds, "getAlbum", &[("id",album_id.to_owned())]).await?;
            let mut songs = album.get("album").and_then(|a| a.get("song")).and_then(Value::as_array).cloned().unwrap_or_default();
            songs.sort_by_key(|s| (s.get("discNumber").and_then(Value::as_i64).unwrap_or(0), s.get("track").and_then(Value::as_i64).unwrap_or(0)));
            for song in songs.iter().take(50) {
                if let Some(cover) = song.get("coverArt").and_then(Value::as_str).filter(|s| !s.is_empty()) {
                    let candidate = self.cover_art(creds,cover).await?;
                    if candidate != placeholder { return Ok(candidate); }
                }
            }
        }
        let data = self.cover_art(creds,id).await?;
        if data == placeholder { return Err(NdError::Api { message: "нет обложки".into(), code: None }); }
        Ok(data)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn token_is_md5_of_password_plus_salt() {
        let c = Credentials::from_password("owner", "secret");
        assert_eq!(c.salt.len(), 16);
        assert_eq!(c.token, format!("{:x}", md5::compute(format!("secret{}", c.salt))));
        assert_eq!(c.params()[0], ("u".to_string(), "owner".to_string()));
    }
}

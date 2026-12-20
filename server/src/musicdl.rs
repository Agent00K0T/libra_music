//! Клиент HTTP API бота music-dl (порт `musicdl.py` из личного пакета загрузчика).
//! Качает и пополняет свой архив сам бот; отсюда только запросы.

use std::path::Path;

use serde_json::{json, Value};

#[derive(Debug, Clone)]
pub struct MusicDlError(pub String);

impl std::fmt::Display for MusicDlError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for MusicDlError {}

type Result<T> = std::result::Result<T, MusicDlError>;

fn err(e: impl std::fmt::Display) -> MusicDlError {
    MusicDlError(e.to_string())
}

#[derive(Clone)]
pub struct MusicDl {
    base_url: String,
    http: reqwest::Client,
}

fn quote(name: &str) -> String {
    let mut out = String::new();
    for b in name.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'_' | b'.' | b'-' | b'~') {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

impl MusicDl {
    pub fn new(base_url: &str, token: &str) -> Result<Self> {
        let mut headers = reqwest::header::HeaderMap::new();
        let auth = format!("Bearer {token}").parse().map_err(err)?;
        headers.insert(reqwest::header::AUTHORIZATION, auth);
        let http = reqwest::Client::builder()
            .timeout(std::time::Duration::from_secs(600))
            .default_headers(headers)
            .build()
            .map_err(err)?;
        Ok(MusicDl {
            base_url: format!("{}/api/v1", base_url.trim_end_matches('/')),
            http,
        })
    }

    async fn ok(&self, resp: reqwest::Response) -> Result<Value> {
        if resp.status().as_u16() >= 400 {
            let status = resp.status();
            let detail = match resp.json::<Value>().await {
                Ok(v) => v.get("error").and_then(Value::as_str).unwrap_or("").to_owned(),
                Err(_) => String::new(),
            };
            let detail = if detail.is_empty() {
                format!("music-dl ответил {status}")
            } else {
                detail.chars().take(400).collect::<String>()
            };
            return Err(MusicDlError(detail));
        }
        resp.json().await.map_err(err)
    }

    pub async fn submit(&self, url: &str, callback_url: &str, callback_token: &str) -> Result<String> {
        let resp = self
            .http
            .post(format!("{}/jobs", self.base_url))
            .json(&json!({ "url": url, "callback_url": callback_url, "callback_token": callback_token }))
            .send()
            .await
            .map_err(err)?;
        let body = self.ok(resp).await?;
        Ok(body.get("id").and_then(Value::as_str).unwrap_or("").to_owned())
    }

    pub async fn files(&self, job: &str) -> Result<Vec<String>> {
        let resp = self
            .http
            .get(format!("{}/jobs/{job}/files", self.base_url))
            .send()
            .await
            .map_err(err)?;
        let body = self.ok(resp).await?;
        Ok(body
            .get("files")
            .and_then(Value::as_array)
            .map(|list| list.iter().filter_map(Value::as_str).map(str::to_owned).collect())
            .unwrap_or_default())
    }

    pub async fn fetch(&self, job: &str, name: &str, dest: &Path) -> Result<()> {
        let mut resp = self
            .http
            .get(format!("{}/jobs/{job}/files/{}", self.base_url, quote(name)))
            .send()
            .await
            .map_err(err)?;
        if resp.status().as_u16() >= 400 {
            return Err(MusicDlError(format!("файл {name}: music-dl ответил {}", resp.status())));
        }
        let mut file = tokio::fs::File::create(dest).await.map_err(err)?;
        use tokio::io::AsyncWriteExt as _;
        while let Some(chunk) = resp.chunk().await.map_err(err)? {
            file.write_all(&chunk).await.map_err(err)?;
        }
        Ok(())
    }

    pub async fn delete(&self, job: &str) {
        let _ = self.http.delete(format!("{}/jobs/{job}", self.base_url)).send().await;
    }

    pub async fn releases(&self, url: &str) -> Result<Value> {
        let resp = self
            .http
            .post(format!("{}/releases", self.base_url))
            .json(&json!({ "url": url }))
            .send()
            .await
            .map_err(err)?;
        self.ok(resp).await
    }

    pub async fn release_info(&self, url: &str) -> Result<Value> {
        let resp = self
            .http
            .post(format!("{}/release-info", self.base_url))
            .json(&json!({ "url": url }))
            .send()
            .await
            .map_err(err)?;
        self.ok(resp).await
    }
}

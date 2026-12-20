//! Загрузка изображений по ссылке: проверка адресов, переходов и размера.
//! Правила и сообщения основаны на `libra_core/images.py` (MIT).
use crate::error::{ApiError, ApiResult};
use reqwest::{header, Url};
use std::{
    net::{IpAddr, SocketAddr},
    time::Duration,
};
use tokio::io::AsyncWriteExt;

const MAX_BYTES: usize = 25 * 1024 * 1024;
const AGENT: &str = "Mozilla/5.0 (X11; Linux x86_64) LibraMusic/0.1";

fn bad(s: impl Into<String>) -> ApiError {
    ApiError::BadRequest(s.into())
}

pub fn sniff(data: &[u8]) -> Option<&'static str> {
    if data.starts_with(b"\xff\xd8\xff") {
        Some("image/jpeg")
    } else if data.starts_with(b"\x89PNG\r\n\x1a\n") {
        Some("image/png")
    } else if data.starts_with(b"RIFF") && data.get(8..12) == Some(b"WEBP") {
        Some("image/webp")
    } else if data.starts_with(b"GIF87a") || data.starts_with(b"GIF89a") {
        Some("image/gif")
    } else if data.get(4..12).is_some_and(|s| {
        [b"ftypavif", b"ftypavis", b"ftypheic", b"ftypmif1"]
            .iter()
            .any(|v| v.as_slice() == s)
    }) {
        Some("image/avif")
    } else if data.starts_with(b"BM") {
        Some("image/bmp")
    } else {
        None
    }
}

async fn download(mut url: Url, check_public: bool) -> ApiResult<(Vec<u8>, String, Url)> {
    for redirects in 0..=5 {
        if !matches!(url.scheme(), "http" | "https") {
            return Err(bad("нужна ссылка http(s)://…"));
        }
        let host = url.host().ok_or_else(|| bad("нужна ссылка http(s)://…"))?;
        let port = url
            .port_or_known_default()
            .ok_or_else(|| bad("нужна ссылка http(s)://…"))?;
        let addresses: Vec<SocketAddr> = match host {
            url::Host::Ipv4(ip) => vec![SocketAddr::new(IpAddr::V4(ip), port)],
            url::Host::Ipv6(ip) => vec![SocketAddr::new(IpAddr::V6(ip), port)],
            url::Host::Domain(host) => tokio::net::lookup_host((host, port))
                .await
                .map_err(|_| bad("сайт не найден"))?
                .collect(),
        };
        if addresses.is_empty() {
            return Err(bad("сайт не найден"));
        }
        if check_public
            && addresses
                .iter()
                .any(|a| !rune_ip::is_global(a.ip()) || a.ip().is_multicast())
        {
            return Err(bad("ссылки на домашнюю сеть и сам сервер не принимаются"));
        }
        let mut builder = reqwest::Client::builder()
            .no_proxy()
            .redirect(reqwest::redirect::Policy::none())
            .timeout(Duration::from_secs(30));
        if let url::Host::Domain(host) = host {
            builder = builder.resolve_to_addrs(host, &addresses);
        }
        let client = builder
            .build()
            .map_err(|e| ApiError::Internal(e.to_string()))?;
        let mut response = client
            .get(url.clone())
            .header(header::USER_AGENT, AGENT)
            .header(header::ACCEPT, "image/*,*/*;q=0.5")
            .send()
            .await
            .map_err(|_| bad("не удалось скачать картинку"))?;
        if response.status().is_redirection() {
            if redirects == 5 {
                return Err(bad("слишком много перенаправлений"));
            }
            let location = response
                .headers()
                .get(header::LOCATION)
                .and_then(|v| v.to_str().ok())
                .unwrap_or("");
            url = url
                .join(location)
                .map_err(|_| bad("неверное перенаправление"))?;
            continue;
        }
        if !response.status().is_success() {
            return Err(bad(format!(
                "сайт ответил ошибкой {}",
                response.status().as_u16()
            )));
        }
        let content_type = response
            .headers()
            .get(header::CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .unwrap_or("")
            .to_owned();
        let mut body = Vec::new();
        while let Some(chunk) = response
            .chunk()
            .await
            .map_err(|_| bad("не удалось скачать картинку"))?
        {
            if body.len().saturating_add(chunk.len()) > MAX_BYTES {
                return Err(bad("картинка больше 25 МБ"));
            }
            body.extend_from_slice(&chunk);
        }
        return Ok((body, content_type, url));
    }
    Err(bad("слишком много перенаправлений"))
}

pub async fn fetch(url: &str, ffmpeg: &str) -> ApiResult<(Vec<u8>, &'static str)> {
    fetch_inner(url, ffmpeg, true).await
}

async fn fetch_inner(
    url: &str,
    ffmpeg: &str,
    check_public: bool,
) -> ApiResult<(Vec<u8>, &'static str)> {
    let url = Url::parse(url.trim()).map_err(|_| bad("нужна ссылка http(s)://…"))?;
    let (mut data, content_type, final_url) = download(url, check_public).await?;
    if sniff(&data).is_none() && content_type.to_ascii_lowercase().contains("html") {
        let html = String::from_utf8_lossy(&data[..data.len().min(500_000)]);
        let tags = regex::Regex::new(r#"(?i)<meta[^>]+(?:property|name)\s*=\s*["'](?:og:image(?::secure_url)?|twitter:image(?::src)?)["'][^>]*>"#).expect("постоянное выражение");
        let content = regex::Regex::new(r#"(?i)content\s*=\s*["']([^"']+)["']"#)
            .expect("постоянное выражение");
        let image = tags
            .find_iter(&html)
            .find_map(|m| {
                content
                    .captures(m.as_str())
                    .map(|c| c[1].replace("&amp;", "&"))
            })
            .ok_or_else(|| {
                bad("по ссылке страница без картинки — нужна ссылка на саму картинку")
            })?;
        let url = final_url
            .join(&image)
            .map_err(|_| bad("неверная ссылка на картинку"))?;
        data = download(url, check_public).await?.0;
    }
    normalize(data, ffmpeg).await
}

pub(crate) async fn normalize(data: Vec<u8>, ffmpeg: &str) -> ApiResult<(Vec<u8>, &'static str)> {
    match sniff(&data) {
        Some("image/jpeg") => return Ok((data, "image/jpeg")),
        Some("image/png") => return Ok((data, "image/png")),
        None => return Err(bad("это не картинка")),
        _ => (),
    }
    let mut child = tokio::process::Command::new(ffmpeg)
        .args([
            "-loglevel",
            "error",
            "-i",
            "pipe:0",
            "-frames:v",
            "1",
            "-q:v",
            "2",
            "-f",
            "image2",
            "-c:v",
            "mjpeg",
            "pipe:1",
        ])
        .stdin(std::process::Stdio::piped())
        .stdout(std::process::Stdio::piped())
        .stderr(std::process::Stdio::null())
        .kill_on_drop(true)
        .spawn()
        .map_err(|_| bad("не удалось прочитать картинку"))?;
    let mut stdin = child
        .stdin
        .take()
        .ok_or_else(|| bad("не удалось прочитать картинку"))?;
    let writer = tokio::spawn(async move { stdin.write_all(&data).await });
    let output = tokio::time::timeout(Duration::from_secs(60), child.wait_with_output())
        .await
        .map_err(|_| bad("не удалось прочитать картинку"))?
        .map_err(|_| bad("не удалось прочитать картинку"))?;
    let _ = writer.await;
    if !output.status.success() || sniff(&output.stdout) != Some("image/jpeg") {
        return Err(bad("не удалось прочитать картинку"));
    }
    Ok((output.stdout, "image/jpeg"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{routing::get, Router};

    #[tokio::test]
    async fn rejects_local_and_special_addresses() {
        for value in [
            "http://127.0.0.1/a",
            "http://10.1.2.3/a",
            "http://[::1]/a",
            "http://[::ffff:127.0.0.1]/a",
            "file:///etc/passwd",
        ] {
            assert!(fetch(value, "ffmpeg").await.is_err(), "{value}");
        }
    }

    #[tokio::test]
    async fn follows_html_image_and_checks_redirects() {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let app = Router::new()
            .route(
                "/page",
                get(|| async {
                    (
                        [(header::CONTENT_TYPE, "text/html")],
                        "<meta property='og:image' content='/image'>",
                    )
                }),
            )
            .route(
                "/image",
                get(|| async {
                    (
                        [(header::CONTENT_TYPE, "image/png")],
                        b"\x89PNG\r\n\x1a\nexample".to_vec(),
                    )
                }),
            )
            .route(
                "/redirect",
                get(|| async {
                    (
                        axum::http::StatusCode::FOUND,
                        [(header::LOCATION, "http://127.0.0.1/private")],
                    )
                }),
            );
        tokio::spawn(async move {
            axum::serve(listener, app).await.unwrap();
        });
        let (body, mime) = fetch_inner(&format!("http://{addr}/page"), "ffmpeg", false)
            .await
            .unwrap();
        assert_eq!(mime, "image/png");
        assert!(body.starts_with(b"\x89PNG"));
        assert!(
            fetch_inner(&format!("http://{addr}/redirect"), "ffmpeg", true)
                .await
                .is_err()
        );
        assert!(normalize(b"not an image".to_vec(), "ffmpeg").await.is_err());
    }
}

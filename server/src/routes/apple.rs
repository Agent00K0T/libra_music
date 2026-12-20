//! Поиск Apple Music по запросу пользователя.
use crate::{
    error::{ApiError, ApiJson, ApiResult},
    nd::Credentials,
    plugins, proxy,
    state::AppState,
};
use axum::{
    extract::{Query, State},
    routing::{get, post},
    Json, Router,
};
use serde::Deserialize;
use serde_json::{json, Value};
use std::{collections::HashSet, time::Duration};

pub fn router() -> Router<AppState> {
    Router::new()
        .route("/api/apple/page", post(page).fallback(proxy::proxy))
        .route("/api/apple/import", post(import).fallback(proxy::proxy))
        .route(
            "/api/apple/search/artists",
            get(artists).fallback(proxy::proxy),
        )
        .route(
            "/api/apple/search/albums",
            get(albums).fallback(proxy::proxy),
        )
}

#[derive(Deserialize)]
struct PageInput {
    url: String,
}

#[derive(Deserialize)]
struct ImportInput {
    owner_type: String,
    key: Option<String>,
    #[serde(default)]
    album_artist: String,
    #[serde(default)]
    album: String,
    #[serde(default)]
    artist: String,
    url: String,
    #[serde(default)]
    kinds: Vec<String>,
}

async fn import(
    State(state): State<AppState>,
    creds: Credentials,
    ApiJson(input): ApiJson<ImportInput>,
) -> ApiResult<Json<Value>> {
    if input.key.as_ref().is_none_or(|k| k.is_empty())
        && !matches!(input.owner_type.as_str(), "album" | "artist" | "track")
    {
        return Err(ApiError::BadRequest("owner_type: album | artist | track".into()));
    }
    let url = apple_url(&input.url)?;
    let page = provider_page(&state, &creds, url.as_str()).await?;
    Ok(Json(
        import_page(&state, &creds.username, input, page).await?,
    ))
}

async fn import_page(
    state: &AppState,
    user: &str,
    input: ImportInput,
    page: Value,
) -> ApiResult<Value> {
    let key = match input.key.filter(|k| !k.is_empty()) {
        Some(k) => k,
        None if input.owner_type == "album" => format!(
            "{}|{}",
            super::media::norm_key(&input.album_artist),
            super::media::norm_key(&input.album)
        ),
        None if input.owner_type == "artist" => super::media::norm_key(&input.artist),
        None => return Err(ApiError::BadRequest("owner_type: album | artist | track".into())),
    };
    let kinds = if input.kinds.is_empty() {
        if input.owner_type == "album" || input.owner_type == "track" {
            vec!["animated".to_owned()]
        } else {
            vec!["photo".to_owned(), "header".to_owned()]
        }
    } else {
        input.kinds
    };
    let mut done = serde_json::Map::new();
    for kind in kinds {
        if kind == "animated" || kind == "header" {
            let preferred: &[&str] = if kind == "animated" {
                &["square", "detail"]
            } else {
                &["fullscreen", "16x9", "wide"]
            };
            if let Some(link) = page
                .get("videos")
                .and_then(Value::as_object)
                .and_then(|v| pick_motion(v, preferred))
            {
                let artifact = plugins::call_artifact(
                    &state.cfg,
                    "apple",
                    "apple.video",
                    user,
                    json!({"url":link}),
                    650,
                )
                .await?;
                if artifact.result.get("mime").and_then(Value::as_str) != Some("video/mp4") {
                    return Err(ApiError::Unavailable("плагин вернул неверное видео".into()));
                }
                let path = artifact.file()?;
                let metadata = tokio::fs::metadata(&path)
                    .await
                    .map_err(|_| ApiError::Unavailable("плагин не вернул видео".into()))?;
                if metadata.len() == 0 || metadata.len() > 512 * 1024 * 1024 {
                    return Err(ApiError::Unavailable(
                        "неверный размер видео плагина".into(),
                    ));
                }
                let db = state.db.clone();
                let root = state.cfg.media_dir();
                let owner = input.owner_type.clone();
                let saved_key = key.clone();
                let saved_kind = kind.clone();
                let source = input.url.clone();
                let saved = tokio::task::spawn_blocking(move || {
                    super::media::store_video_file(
                        &db,
                        &root,
                        &owner,
                        &saved_key,
                        &saved_kind,
                        &path,
                        &source,
                    )
                })
                .await??;
                done.insert(kind, saved);
            }
        } else if kind == "photo" || kind == "logo" {
            let link = if kind == "photo" {
                page.get("photo")
                    .and_then(Value::as_str)
                    .filter(|s| !s.is_empty())
                    .or_else(|| page.get("image").and_then(Value::as_str))
            } else {
                page.get("logo").and_then(Value::as_str)
            };
            if let Some(link) = link.filter(|s| !s.is_empty()) {
                let artifact = plugins::call_artifact(
                    &state.cfg,
                    "apple",
                    "apple.image",
                    user,
                    json!({"url":link}),
                    65,
                )
                .await?;
                let mime = artifact
                    .result
                    .get("mime")
                    .and_then(Value::as_str)
                    .filter(|m| matches!(*m, "image/jpeg" | "image/png" | "image/webp"))
                    .ok_or_else(|| ApiError::Unavailable("плагин вернул неверную картинку".into()))?
                    .to_owned();
                let path = artifact.file()?;
                let metadata = tokio::fs::metadata(&path)
                    .await
                    .map_err(|_| ApiError::Unavailable("плагин не вернул картинку".into()))?;
                if metadata.len() > 25 * 1024 * 1024 {
                    return Err(ApiError::Unavailable(
                        "картинка плагина больше 25 МБ".into(),
                    ));
                }
                let bytes = tokio::fs::read(path)
                    .await
                    .map_err(|_| ApiError::Unavailable("плагин не вернул картинку".into()))?;
                let db = state.db.clone();
                let root = state.cfg.media_dir();
                let owner = input.owner_type.clone();
                let saved_key = key.clone();
                let saved_kind = kind.clone();
                let source = input.url.clone();
                let saved = tokio::task::spawn_blocking(move || {
                    super::media::store_image(
                        &db,
                        &root,
                        &owner,
                        &saved_key,
                        &saved_kind,
                        &bytes,
                        &mime,
                        &source,
                    )
                })
                .await??;
                done.insert(kind, saved);
            }
        }
    }
    if done.is_empty() {
        return Err(ApiError::NotFound(
            "на странице не нашлось подходящих картинок/видео".into(),
        ));
    }
    Ok(json!({"key":key,"imported":done}))
}

fn apple_url(value: &str) -> ApiResult<reqwest::Url> {
    let url = reqwest::Url::parse(value)
        .map_err(|_| ApiError::BadRequest("нужна ссылка https://music.apple.com/…".into()))?;
    if url.scheme() != "https"
        || !matches!(url.host_str(), Some("music.apple.com" | "itunes.apple.com"))
    {
        return Err(ApiError::BadRequest(
            "нужна ссылка https://music.apple.com/…".into(),
        ));
    }
    Ok(url)
}

async fn page(
    State(state): State<AppState>,
    creds: Credentials,
    ApiJson(input): ApiJson<PageInput>,
) -> ApiResult<Json<Value>> {
    let url = apple_url(&input.url)?;
    Ok(Json(provider_page(&state, &creds, url.as_str()).await?))
}

async fn provider_page(state: &AppState, creds: &Credentials, url: &str) -> ApiResult<Value> {
    plugins::call(
        &state.cfg,
        "apple",
        "apple.page",
        &creds.username,
        json!({"url":url}),
    )
    .await
}

async fn fetch_page(client: &reqwest::Client, url: &str) -> ApiResult<String> {
    let response = client
        .get(url)
        .header(
            "User-Agent",
            "Mozilla/5.0 (X11; Linux x86_64) LibraMusic/0.1",
        )
        .send()
        .await
        .and_then(reqwest::Response::error_for_status)
        .map_err(|e| ApiError::BadRequest(e.to_string()))?;
    response
        .text()
        .await
        .map_err(|e| ApiError::BadRequest(e.to_string()))
}

fn parse_page(html: &str) -> Value {
    let html = html.replace("\\u002F", "/").replace("\\/", "/");
    let re = |pattern: &str| regex::Regex::new(pattern).expect("постоянное выражение");
    let artwork = re(r"/\d+x\d+[a-z]{0,3}(-\d+)?\.(jpg|png|webp)$");
    let image = re(r#"<meta[^>]+property="og:image"[^>]+content="([^"]+)""#)
        .captures(&html)
        .map(|c| artwork.replace(&c[1], "/3000x3000bb.jpg").to_string())
        .unwrap_or_default();
    let mut videos = serde_json::Map::new();
    let motion = re(r#""(motion[A-Za-z0-9]*)"\s*:"#);
    for cap in re(r#""video"\s*:\s*"(https://[^"]+?\.m3u8)""#).captures_iter(&html) {
        let start = cap.get(0).expect("полное совпадение").start();
        let low = start.saturating_sub(3000);
        let name = motion
            .captures_iter(&html)
            .filter_map(|m| {
                let hit = m.get(0)?;
                (hit.start() >= low && hit.end() <= start).then(|| m[1].to_owned())
            })
            .last()
            .unwrap_or_else(|| format!("video{}", videos.len()));
        videos.entry(name).or_insert_with(|| json!(&cap[1]));
    }
    for cap in re(r#"<amp-ambient-video[^>]+src="(https://[^"]+?\.m3u8)""#).captures_iter(&html) {
        if !videos.values().any(|v| v.as_str() == Some(&cap[1])) {
            videos
                .entry("editorialCover".to_owned())
                .or_insert_with(|| json!(&cap[1]));
        }
    }
    let mut logo = String::new();
    if let Some(cap) =
        re(r#""artistLogo"\s*:\s*\{"dictionary"\s*:\s*\{(?P<d>.{0,2000}?)\}\s*,\s*"cropStyle""#)
            .captures(&html)
    {
        let dict = &cap["d"];
        let u = re(r#""url"\s*:\s*"([^"]+)""#)
            .captures(dict)
            .map(|c| c[1].to_owned());
        let w = re(r#""width"\s*:\s*(\d+)"#)
            .captures(dict)
            .and_then(|c| c[1].parse::<u64>().ok());
        let h = re(r#""height"\s*:\s*(\d+)"#)
            .captures(dict)
            .and_then(|c| c[1].parse::<u64>().ok());
        if let (Some(u), Some(w), Some(h)) = (u, w, h) {
            if w.max(h) > 0 {
                let scale = (1600.0 / w.max(h) as f64).min(1.0);
                logo = u
                    .replace(
                        "{w}",
                        &((w as f64 * scale).round_ties_even() as u64).to_string(),
                    )
                    .replace(
                        "{h}",
                        &((h as f64 * scale).round_ties_even() as u64).to_string(),
                    )
                    .replace("{c}", "bb")
                    .replace("{f}", "png");
            }
        }
    }
    let photo = artwork.replace(&image, "/1200x1200cc.jpg").to_string();
    json!({"image":image,"photo":photo,"logo":logo,"videos":videos})
}

/// Выбирает ролик нужной формы, сохраняя порядок вариантов Apple.
fn pick_motion<'a>(
    videos: &'a serde_json::Map<String, Value>,
    preferred: &[&str],
) -> Option<&'a str> {
    for wanted in preferred {
        if let Some(value) = videos
            .iter()
            .find(|(name, _)| name.to_lowercase().contains(wanted))
            .and_then(|(_, v)| v.as_str())
        {
            return Some(value);
        }
    }
    videos.values().find_map(Value::as_str)
}

/// Из мастер-плейлиста предпочитает H.264, затем большую пропускную способность.
fn best_hls_variant(master: &str, body: &str) -> Option<String> {
    let base = reqwest::Url::parse(master).ok()?;
    let bandwidth = regex::Regex::new(r"BANDWIDTH=(\d+)").ok()?;
    let codecs = regex::Regex::new(r#"CODECS="([^"]+)""#).ok()?;
    let lines: Vec<&str> = body.lines().collect();
    let mut best: Option<(u8, u64, String)> = None;
    for (i, line) in lines
        .iter()
        .enumerate()
        .filter(|(_, l)| l.starts_with("#EXT-X-STREAM-INF"))
    {
        let bw = bandwidth
            .captures(line)
            .and_then(|m| m[1].parse().ok())
            .unwrap_or(0);
        let avc = codecs.captures(line).is_some_and(|m| m[1].contains("avc1")) as u8;
        let uri = lines[i + 1..]
            .iter()
            .find(|l| !l.is_empty() && !l.starts_with('#'))
            .copied()
            .unwrap_or("");
        let target = base.join(uri).ok()?.to_string();
        if best.as_ref().is_none_or(|(a, b, _)| (avc, bw) > (*a, *b)) {
            best = Some((avc, bw, target));
        }
    }
    best.map(|(_, _, url)| url)
        .or_else(|| Some(master.to_owned()))
}

#[cfg(test)]
mod page_tests {
    use super::*;

    #[tokio::test]
    async fn downloads_and_parses_apple_page_content() {
        let html = r#"<meta property="og:image" content="https://cdn/a/100x100bb.jpg"><script>"motionSquare":{"video":"https://cdn/video.m3u8"},"artistLogo":{"dictionary":{"url":"https://cdn/{w}x{h}{c}.{f}","width":2000,"height":1000},"cropStyle":1}</script><amp-ambient-video src="https://cdn/wide.m3u8">"#;
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let address = listener.local_addr().unwrap();
        tokio::spawn(async move {
            axum::serve(
                listener,
                axum::Router::new().route("/", get(move || async move { html })),
            )
            .await
            .unwrap();
        });
        let content = fetch_page(&reqwest::Client::new(), &format!("http://{address}/"))
            .await
            .unwrap();
        assert_eq!(
            parse_page(&content),
            json!({"image":"https://cdn/a/3000x3000bb.jpg","photo":"https://cdn/a/1200x1200cc.jpg","logo":"https://cdn/1600x800bb.png","videos":{"motionSquare":"https://cdn/video.m3u8","editorialCover":"https://cdn/wide.m3u8"}})
        );
    }

    #[test]
    fn chooses_motion_shape_and_compatible_hls_quality() {
        let videos = json!({"motionWide":"https://x/wide", "motionSquare":"https://x/square"});
        assert_eq!(
            pick_motion(videos.as_object().unwrap(), &["square", "detail"]),
            Some("https://x/square")
        );
        let playlist = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=4000,CODECS=\"hvc1\"\nhevc.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=1000,CODECS=\"avc1\"\nlow.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=2000,CODECS=\"avc1\"\nhigh.m3u8\n";
        assert_eq!(
            best_hls_variant("https://cdn.example/a/master.m3u8", playlist).as_deref(),
            Some("https://cdn.example/a/high.m3u8")
        );
        assert_eq!(
            best_hls_variant(
                "https://cdn.example/a/clip.m3u8",
                "#EXTM3U\n#EXTINF:5\nfile.ts"
            )
            .as_deref(),
            Some("https://cdn.example/a/clip.m3u8")
        );
    }
}

#[derive(Deserialize)]
struct Search {
    q: String,
    #[serde(default = "default_country")]
    country: String,
}
fn default_country() -> String {
    "us".into()
}

async fn itunes(
    client: &reqwest::Client,
    endpoint: &str,
    query: &Search,
    entity: &str,
    limit: u32,
) -> ApiResult<Vec<Value>> {
    let response = client
        .get(endpoint)
        .query(&[
            ("term", query.q.as_str()),
            ("entity", entity),
            ("limit", &limit.to_string()),
            ("country", query.country.as_str()),
        ])
        .timeout(Duration::from_secs(20))
        .header(
            "User-Agent",
            "Mozilla/5.0 (X11; Linux x86_64) LibraMusic/0.1",
        )
        .send()
        .await
        .and_then(reqwest::Response::error_for_status)
        .map_err(|e| ApiError::Upstream(format!("Apple недоступен: {e}")))?;
    let data: Value = response
        .json()
        .await
        .map_err(|e| ApiError::Upstream(format!("Apple недоступен: {e}")))?;
    Ok(data
        .get("results")
        .and_then(Value::as_array)
        .cloned()
        .unwrap_or_default())
}

async fn artists(
    State(state): State<AppState>,
    creds: Credentials,
    Query(query): Query<Search>,
) -> ApiResult<Json<Value>> {
    Ok(Json(
        plugins::call(
            &state.cfg,
            "apple",
            "apple.search.artists",
            &creds.username,
            json!({"q":query.q,"country":query.country}),
        )
        .await?,
    ))
}

async fn search_artists(
    client: &reqwest::Client,
    endpoint: &str,
    query: &Search,
) -> ApiResult<Value> {
    let items = itunes(client, endpoint, query, "musicArtist", 15).await?;
    Ok(json!(items.into_iter().map(|it| json!({"artist": it.get("artistName").and_then(Value::as_str).unwrap_or(""), "url": it.get("artistLinkUrl").and_then(Value::as_str).unwrap_or("").split('?').next().unwrap_or("")})).collect::<Vec<_>>()))
}

async fn albums(
    State(state): State<AppState>,
    creds: Credentials,
    Query(query): Query<Search>,
) -> ApiResult<Json<Value>> {
    Ok(Json(
        plugins::call(
            &state.cfg,
            "apple",
            "apple.search.albums",
            &creds.username,
            json!({"q":query.q,"country":query.country}),
        )
        .await?,
    ))
}

async fn search_albums(
    client: &reqwest::Client,
    endpoint: &str,
    query: &Search,
) -> ApiResult<Value> {
    let mut items = itunes(client, endpoint, query, "album", 25).await?;
    if let Ok(songs) = itunes(client, endpoint, query, "song", 50).await {
        items.extend(songs);
    }
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    let pattern = regex::Regex::new(r"/\d+x\d+[a-z]{0,3}(-\d+)?\.(jpg|png|webp)$")
        .expect("постоянное выражение");
    for it in items {
        let Some(id) = it
            .get("collectionId")
            .filter(|v| !v.is_null() && *v != &json!(0) && *v != &json!(""))
        else {
            continue;
        };
        if !seen.insert(id.to_string()) {
            continue;
        }
        let art = it
            .get("artworkUrl100")
            .and_then(Value::as_str)
            .unwrap_or("");
        let year: String = it
            .get("releaseDate")
            .and_then(Value::as_str)
            .unwrap_or("")
            .chars()
            .take(4)
            .collect();
        let artist = it
            .get("collectionArtistName")
            .and_then(Value::as_str)
            .filter(|s| !s.is_empty())
            .or_else(|| it.get("artistName").and_then(Value::as_str))
            .unwrap_or("");
        out.push(json!({"artist":artist,"album":it.get("collectionName").cloned().unwrap_or(json!("")),"year":year,"tracks":it.get("trackCount").cloned().unwrap_or(json!(0)),"artwork_small":art,"artwork":pattern.replace(art,"/3000x3000bb.jpg").to_string(),"url":it.get("collectionViewUrl").and_then(Value::as_str).unwrap_or("").split('?').next().unwrap_or("")}));
        if out.len() == 40 {
            break;
        }
    }
    Ok(json!(out))
}

/// Проверяет, есть ли на странице альбома в Apple Music анимированная обложка, и сохраняет её.
/// Вызывается в фоне после загрузки треков по ссылке (ошибки плагина не ломают скачивание).
pub(crate) async fn try_import_animated_cover(
    state: &AppState,
    user: &str,
    source_url: &str,
    album_artist: &str,
    album: &str,
) -> ApiResult<bool> {
    let album_trimmed = album.trim();
    if album_trimmed.is_empty() {
        return Ok(false);
    }
    let artist_trimmed = album_artist.trim();
    let key = format!(
        "{}|{}",
        super::media::norm_key(artist_trimmed),
        super::media::norm_key(album_trimmed)
    );
    let key_check = key.clone();
    let exists = state
        .db
        .call(move |conn| {
            let found = conn
                .query_row(
                    "SELECT 1 FROM media WHERE owner_type='album' AND owner_key=?1 AND kind='animated' LIMIT 1",
                    [key_check],
                    |_| Ok(()),
                )
                .is_ok();
            Ok(found)
        })
        .await?;
    if exists {
        return Ok(false);
    }

    // Если скачивали напрямую со страницы альбома Apple Music — используем её без поиска
    let page_url = if let Ok(u) = apple_url(source_url) {
        u.as_str().to_owned()
    } else {
        let query = format!("{artist_trimmed} {album_trimmed}").trim().to_owned();
        let found = plugins::call(
            &state.cfg,
            "apple",
            "apple.search.albums",
            user,
            json!({ "q": query, "country": default_country() }),
        )
        .await?;
        let target_album = super::media::norm_key(album_trimmed);
        let target_artist = super::media::norm_key(artist_trimmed);
        let Some(matched_url) = found.as_array().and_then(|list| {
            list.iter()
                .find(|item| {
                    let it_album = super::media::norm_key(
                        item.get("album").and_then(Value::as_str).unwrap_or(""),
                    );
                    let it_artist = super::media::norm_key(
                        item.get("artist").and_then(Value::as_str).unwrap_or(""),
                    );
                    let url = item.get("url").and_then(Value::as_str).unwrap_or("");
                    !url.is_empty()
                        && it_album == target_album
                        && (target_artist.is_empty()
                            || it_artist == target_artist
                            || it_artist.contains(&target_artist)
                            || target_artist.contains(&it_artist))
                })
                .and_then(|item| item.get("url").and_then(Value::as_str))
                .map(str::to_owned)
        }) else {
            return Ok(false);
        };
        matched_url
    };

    let page = plugins::call(
        &state.cfg,
        "apple",
        "apple.page",
        user,
        json!({ "url": page_url }),
    )
    .await?;
    let has_motion = page
        .get("videos")
        .and_then(Value::as_object)
        .and_then(|v| pick_motion(v, &["square", "detail"]))
        .is_some();
    if !has_motion {
        return Ok(false);
    }

    let done = import_page(
        state,
        user,
        ImportInput {
            url: page_url,
            owner_type: "album".into(),
            key: Some(key),
            album_artist: artist_trimmed.into(),
            album: album_trimmed.into(),
            artist: String::new(),
            kinds: vec!["animated".into()],
        },
        page,
    )
    .await?;
    Ok(done.get("animated").is_some())
}

/// Реализация Apple для отдельного процесса; хранением и авторизацией владеет сервер.
pub async fn plugin_dispatch(method: &str, input: Value, endpoint: &str) -> ApiResult<Value> {
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(60))
        .build()
        .map_err(|e| ApiError::Internal(e.to_string()))?;
    match method {
        "apple.search.artists" | "apple.search.albums" => {
            let query: Search =
                serde_json::from_value(input).map_err(|e| ApiError::BadRequest(e.to_string()))?;
            if method == "apple.search.artists" {
                search_artists(&client, endpoint, &query).await
            } else {
                search_albums(&client, endpoint, &query).await
            }
        }
        "apple.page" => {
            let input: PageInput =
                serde_json::from_value(input).map_err(|e| ApiError::BadRequest(e.to_string()))?;
            let url = apple_url(&input.url)?;
            Ok(parse_page(&fetch_page(&client, url.as_str()).await?))
        }
        "apple.image" => {
            let url = input
                .get("url")
                .and_then(Value::as_str)
                .ok_or_else(|| ApiError::BadRequest("нет адреса картинки".into()))?;
            let mut response = client
                .get(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (X11; Linux x86_64) LibraMusic/0.1",
                )
                .send()
                .await
                .and_then(reqwest::Response::error_for_status)
                .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            let mime = response
                .headers()
                .get(reqwest::header::CONTENT_TYPE)
                .and_then(|v| v.to_str().ok())
                .unwrap_or("image/jpeg")
                .split(';')
                .next()
                .unwrap_or("")
                .trim()
                .to_owned();
            let mut bytes = Vec::new();
            while let Some(chunk) = response
                .chunk()
                .await
                .map_err(|e| ApiError::BadRequest(e.to_string()))?
            {
                if bytes.len().saturating_add(chunk.len()) > 25 * 1024 * 1024 {
                    return Err(ApiError::BadRequest("картинка больше 25 МБ".into()));
                }
                bytes.extend_from_slice(&chunk);
            }
            let mime = if matches!(mime.as_str(), "image/jpeg" | "image/png" | "image/webp") {
                mime
            } else if bytes.starts_with(b"\x89PNG") {
                "image/png".into()
            } else {
                "image/jpeg".into()
            };
            let name = match mime.as_str() {
                "image/png" => "artifact.png",
                "image/webp" => "artifact.webp",
                _ => "artifact.jpg",
            };
            let dir = std::env::var_os("LIBRA_PLUGIN_WORK_DIR")
                .ok_or_else(|| ApiError::BadRequest("не задана папка плагина".into()))?;
            tokio::fs::write(std::path::Path::new(&dir).join(name), bytes)
                .await
                .map_err(|e| ApiError::Internal(e.to_string()))?;
            Ok(json!({"file":name,"mime":mime}))
        }
        "apple.video" => {
            let url = input
                .get("url")
                .and_then(Value::as_str)
                .ok_or_else(|| ApiError::BadRequest("нет адреса видео".into()))?;
            let playlist = client
                .get(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (X11; Linux x86_64) LibraMusic/0.1",
                )
                .timeout(Duration::from_secs(30))
                .send()
                .await
                .map_err(|e| ApiError::BadRequest(e.to_string()))?
                .text()
                .await
                .map_err(|e| ApiError::BadRequest(e.to_string()))?;
            let link = best_hls_variant(url, &playlist)
                .ok_or_else(|| ApiError::BadRequest("неверный адрес видео".into()))?;
            let dir = std::env::var_os("LIBRA_PLUGIN_WORK_DIR")
                .ok_or_else(|| ApiError::BadRequest("не задана папка плагина".into()))?;
            let path = std::path::Path::new(&dir).join("artifact.mp4");
            let ffmpeg = std::env::var("LIBRA_FFMPEG").unwrap_or_else(|_| "ffmpeg".into());
            super::media::transcode_video(&ffmpeg, &link, &path).await?;
            Ok(json!({"file":"artifact.mp4","mime":"video/mp4"}))
        }
        _ => Err(ApiError::BadRequest("метод плагина не найден".into())),
    }
}

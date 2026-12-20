//! Автопоиск тегов (входит в плагин «Расширенное оформление»):
//! параллельно опрашивает iTunes (Apple Music), Deezer и MusicBrainz,
//! склеивает дубликаты, ранжирует совпадения и разделяет исполнителей.

use std::{
    collections::HashMap,
    sync::{Mutex, OnceLock},
    time::{Duration, Instant},
};

use regex::Regex;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use tokio::sync::Mutex as AsyncMutex;

use crate::artists::{norm_key, split_title, Splitter};

const CACHE_TTL: Duration = Duration::from_secs(600);
const HTTP_TIMEOUT: Duration = Duration::from_secs(6);
const MB_USER_AGENT: &str = "LibraMusic/1.0 (https://github.com/libra-music)";

#[derive(Debug, Clone, Deserialize)]
pub struct SearchQuery {
    /// "track" | "album"
    #[serde(default = "default_kind")]
    pub kind: String,
    #[serde(default)]
    pub artist: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub album: String,
}

fn default_kind() -> String {
    "track".into()
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct TagCandidate {
    pub title: String,
    pub artists: Vec<String>,
    pub album: String,
    pub album_artist: String,
    pub year: i32,
    pub genre: String,
    pub track: i32,
    pub disc: i32,
    /// Крупная статичная обложка (приоритетно Apple Music).
    pub cover_url: String,
    /// Маленькая превьюшка для быстрой отрисовки.
    pub cover_small: String,
    /// Ссылка на страницу альбома Apple Music (для подтягивания анимированной обложки).
    pub apple_url: String,
    /// Прямая ссылка на анимированную обложку, если удалось найти на Apple Music.
    pub animated_url: String,
    /// Источники, в которых нашёлся этот вариант ("apple", "deezer", "musicbrainz").
    pub sources: Vec<String>,
    /// Служебный балл сортировки (в JSON не уходит).
    #[serde(skip)]
    score: i32,
}

fn cache() -> &'static Mutex<HashMap<String, (Instant, Vec<TagCandidate>)>> {
    static C: OnceLock<Mutex<HashMap<String, (Instant, Vec<TagCandidate>)>>> = OnceLock::new();
    C.get_or_init(|| Mutex::new(HashMap::new()))
}

fn mb_rate_gate() -> &'static AsyncMutex<Option<Instant>> {
    static G: OnceLock<AsyncMutex<Option<Instant>>> = OnceLock::new();
    G.get_or_init(|| AsyncMutex::new(None))
}

fn strip_parens_re() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| Regex::new(r"\s*[\(\[][^\)\]]*[\)\]]").unwrap())
}

fn clean_for_key(s: &str) -> String {
    let no_p = strip_parens_re().replace_all(s, " ");
    norm_key(&no_p)
}

fn is_compilation_or_live(album: &str) -> bool {
    let l = album.to_lowercase();
    l.contains("greatest hits")
        || l.contains("best of")
        || l.contains("compilation")
        || l.contains("anthology")
        || l.contains("(live")
        || l.contains("[live")
        || l.contains(" live ")
        || l.contains("deluxe edition")
        || l.contains("remaster")
}

fn apple_high_res(url: &str, size: u32) -> String {
    if url.is_empty() {
        return String::new();
    }
    let re = Regex::new(r"\d+x\d+(?:bb)?\.(jpg|png|webp)").unwrap();
    re.replace(url, format!("{size}x{size}bb.$1")).into_owned()
}

fn parse_year(s: &str) -> i32 {
    s.get(..4).and_then(|y| y.parse::<i32>().ok()).unwrap_or(0)
}

fn split_artists_vec(raw: &str, title: &str, splitter: &Splitter) -> (String, Vec<String>) {
    let (clean_t, feat) = split_title(title);
    let mut out = splitter.split(raw, false);
    for f in feat {
        for part in splitter.split(&f, false) {
            let k = norm_key(&part);
            if !k.is_empty() && !out.iter().any(|x| norm_key(x) == k) {
                out.push(part);
            }
        }
    }
    if out.is_empty() && !raw.trim().is_empty() {
        out.push(raw.trim().to_string());
    }
    (if clean_t.is_empty() { title.trim().to_string() } else { clean_t }, out)
}

fn score_candidate(c: &TagCandidate, q_artist: &str, q_main: &str, is_album: bool) -> i32 {
    let mut s = 0;
    let main_cand = if is_album { clean_for_key(&c.album) } else { clean_for_key(&c.title) };
    let art_cand = clean_for_key(c.artists.first().map(String::as_str).unwrap_or(&c.album_artist));
    if !q_main.is_empty() {
        if main_cand == q_main {
            s += 100;
        } else if main_cand.contains(q_main) || q_main.contains(&main_cand) {
            s += 45;
        }
    }
    if !q_artist.is_empty() {
        if art_cand == q_artist {
            s += 80;
        } else if c.artists.iter().any(|a| clean_for_key(a) == q_artist) {
            s += 65;
        } else if art_cand.contains(q_artist) || q_artist.contains(&art_cand) {
            s += 30;
        }
    }
    if c.sources.iter().any(|src| src == "apple") {
        s += 20;
    }
    if c.sources.len() > 1 {
        s += (c.sources.len() as i32 - 1) * 15;
    }
    if !c.cover_url.is_empty() {
        s += 10;
    }
    if c.year > 0 {
        s += 5;
    }
    if !c.genre.is_empty() {
        s += 5;
    }
    if is_compilation_or_live(&c.album) {
        s -= 25;
    }
    s
}

async fn search_itunes(client: &reqwest::Client, term: &str, is_album: bool, splitter: &Splitter) -> Vec<TagCandidate> {
    let entity = if is_album { "album" } else { "song" };
    let Ok(resp) = client
        .get("https://itunes.apple.com/search")
        .query(&[("term", term), ("entity", entity), ("limit", "10")])
        .send()
        .await
    else {
        return Vec::new();
    };
    let Ok(json) = resp.json::<Value>().await else { return Vec::new() };
    let Some(items) = json.get("results").and_then(Value::as_array) else { return Vec::new() };
    items
        .iter()
        .filter_map(|it| {
            let raw_artist = it.get("artistName").and_then(Value::as_str).unwrap_or("");
            let album = it.get("collectionName").and_then(Value::as_str).unwrap_or("").to_string();
            let raw_title = if is_album {
                album.clone()
            } else {
                it.get("trackName").and_then(Value::as_str).unwrap_or("").to_string()
            };
            if raw_title.is_empty() {
                return None;
            }
            let (title, artists) = if is_album {
                (album.clone(), splitter.split(raw_artist, false))
            } else {
                split_artists_vec(raw_artist, &raw_title, splitter)
            };
            let art_raw = it.get("artworkUrl100").and_then(Value::as_str).unwrap_or("");
            let year = it.get("releaseDate").and_then(Value::as_str).map(parse_year).unwrap_or(0);
            let genre = it.get("primaryGenreName").and_then(Value::as_str).unwrap_or("").to_string();
            let track = it.get("trackNumber").and_then(Value::as_i64).unwrap_or(0) as i32;
            let disc = it.get("discNumber").and_then(Value::as_i64).unwrap_or(0) as i32;
            let apple_url = it
                .get("collectionViewUrl")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            Some(TagCandidate {
                title,
                album_artist: raw_artist.trim().to_string(),
                artists: if artists.is_empty() && !raw_artist.trim().is_empty() {
                    vec![raw_artist.trim().to_string()]
                } else {
                    artists
                },
                album,
                year,
                genre,
                track: if is_album { 0 } else { track },
                disc: if is_album { 0 } else { disc },
                cover_url: apple_high_res(art_raw, 1200),
                cover_small: apple_high_res(art_raw, 300),
                apple_url,
                animated_url: String::new(),
                sources: vec!["apple".into()],
                score: 0,
            })
        })
        .collect()
}

async fn search_deezer(client: &reqwest::Client, artist: &str, main: &str, is_album: bool, splitter: &Splitter) -> Vec<TagCandidate> {
    let q = match (artist.trim().is_empty(), main.trim().is_empty()) {
        (false, false) => {
            if is_album {
                format!("artist:\"{}\" album:\"{}\"", artist.trim(), main.trim())
            } else {
                format!("artist:\"{}\" track:\"{}\"", artist.trim(), main.trim())
            }
        }
        _ => format!("{} {}", artist.trim(), main.trim()).trim().to_string(),
    };
    let endpoint = if is_album {
        "https://api.deezer.com/search/album"
    } else {
        "https://api.deezer.com/search"
    };
    let Ok(resp) = client
        .get(endpoint)
        .query(&[("q", q.as_str()), ("limit", "10")])
        .send()
        .await
    else {
        return Vec::new();
    };
    let Ok(json) = resp.json::<Value>().await else { return Vec::new() };
    let Some(items) = json.get("data").and_then(Value::as_array) else { return Vec::new() };
    items
        .iter()
        .filter_map(|it| {
            let raw_title = it.get("title").and_then(Value::as_str).unwrap_or("").to_string();
            if raw_title.is_empty() {
                return None;
            }
            let raw_artist = it
                .get("artist")
                .and_then(|a| a.get("name"))
                .and_then(Value::as_str)
                .unwrap_or("");
            let album = if is_album {
                raw_title.clone()
            } else {
                it.get("album")
                    .and_then(|a| a.get("title"))
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string()
            };
            let cover_node = if is_album { Some(it) } else { it.get("album") };
            let cover_url = cover_node
                .and_then(|a| a.get("cover_xl").or_else(|| a.get("cover_big")))
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let cover_small = cover_node
                .and_then(|a| a.get("cover_medium").or_else(|| a.get("cover")))
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let (title, artists) = if is_album {
                (album.clone(), splitter.split(raw_artist, false))
            } else {
                split_artists_vec(raw_artist, &raw_title, splitter)
            };
            Some(TagCandidate {
                title,
                album_artist: raw_artist.trim().to_string(),
                artists: if artists.is_empty() && !raw_artist.trim().is_empty() {
                    vec![raw_artist.trim().to_string()]
                } else {
                    artists
                },
                album,
                year: 0,
                genre: String::new(),
                track: 0,
                disc: 0,
                cover_url,
                cover_small,
                apple_url: String::new(),
                animated_url: String::new(),
                sources: vec!["deezer".into()],
                score: 0,
            })
        })
        .collect()
}

async fn search_musicbrainz(client: &reqwest::Client, artist: &str, main: &str, is_album: bool, splitter: &Splitter) -> Vec<TagCandidate> {
    // Соблюдаем правило MusicBrainz: не чаще 1 запроса в секунду на сервер.
    {
        let mut last = mb_rate_gate().lock().await;
        if let Some(prev) = *last {
            let elapsed = prev.elapsed();
            if elapsed < Duration::from_secs(1) {
                tokio::time::sleep(Duration::from_secs(1) - elapsed).await;
            }
        }
        *last = Some(Instant::now());
    }
    let query = if is_album {
        match (artist.trim().is_empty(), main.trim().is_empty()) {
            (false, false) => format!("releasegroup:\"{}\" AND artist:\"{}\"", main.trim(), artist.trim()),
            (true, false) => format!("releasegroup:\"{}\"", main.trim()),
            _ => format!("artist:\"{}\"", artist.trim()),
        }
    } else {
        match (artist.trim().is_empty(), main.trim().is_empty()) {
            (false, false) => format!("recording:\"{}\" AND artist:\"{}\"", main.trim(), artist.trim()),
            (true, false) => format!("recording:\"{}\"", main.trim()),
            _ => format!("artist:\"{}\"", artist.trim()),
        }
    };
    let endpoint = if is_album {
        "https://musicbrainz.org/ws/2/release-group/"
    } else {
        "https://musicbrainz.org/ws/2/recording/"
    };
    let Ok(resp) = client
        .get(endpoint)
        .header(reqwest::header::USER_AGENT, MB_USER_AGENT)
        .query(&[("query", query.as_str()), ("limit", "8"), ("fmt", "json")])
        .send()
        .await
    else {
        return Vec::new();
    };
    let Ok(json) = resp.json::<Value>().await else { return Vec::new() };
    let key = if is_album { "release-groups" } else { "recordings" };
    let Some(items) = json.get(key).and_then(Value::as_array) else { return Vec::new() };
    items
        .iter()
        .filter_map(|it| {
            let raw_title = it.get("title").and_then(Value::as_str).unwrap_or("").to_string();
            if raw_title.is_empty() {
                return None;
            }
            let artists_arr = it.get("artist-credit").and_then(Value::as_array);
            let mut artists: Vec<String> = artists_arr
                .map(|arr| {
                    arr.iter()
                        .filter_map(|a| a.get("name").and_then(Value::as_str).map(String::from))
                        .collect()
                })
                .unwrap_or_default();
            let raw_artist = artists.join(", ");
            let (album, year) = if is_album {
                let y = it
                    .get("first-release-date")
                    .and_then(Value::as_str)
                    .map(parse_year)
                    .unwrap_or(0);
                (raw_title.clone(), y)
            } else {
                let rel = it.get("releases").and_then(Value::as_array).and_then(|r| r.first());
                let alb = rel
                    .and_then(|r| r.get("title"))
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string();
                let y = rel
                    .and_then(|r| r.get("date"))
                    .and_then(Value::as_str)
                    .map(parse_year)
                    .unwrap_or(0);
                (alb, y)
            };
            let genre = it
                .get("tags")
                .and_then(Value::as_array)
                .and_then(|tags| tags.first())
                .and_then(|t| t.get("name"))
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            if artists.is_empty() && !raw_artist.is_empty() {
                artists = splitter.split(&raw_artist, false);
            }
            let album_artist = artists.first().cloned().unwrap_or_default();
            Some(TagCandidate {
                title: raw_title,
                artists,
                album,
                album_artist,
                year,
                genre,
                track: 0,
                disc: 0,
                cover_url: String::new(),
                cover_small: String::new(),
                apple_url: String::new(),
                animated_url: String::new(),
                sources: vec!["musicbrainz".into()],
                score: 0,
            })
        })
        .collect()
}

/// Объединяет результаты с разных сайтов: одинаковые (исполнитель + название + год)
/// склеиваются в один вариант, поля дополняются друг другом с приоритетом обложки Apple Music.
fn merge_and_rank(mut all: Vec<TagCandidate>, q_artist: &str, q_main: &str, is_album: bool) -> Vec<TagCandidate> {
    let mut merged: HashMap<String, TagCandidate> = HashMap::new();
    for c in all.drain(..) {
        let art_k = clean_for_key(c.artists.first().map(String::as_str).unwrap_or(&c.album_artist));
        let main_k = if is_album { clean_for_key(&c.album) } else { clean_for_key(&c.title) };
        let alb_k = clean_for_key(&c.album);
        let dedup_key = format!("{}|{}|{}|{}", art_k, main_k, alb_k, c.year);
        if let Some(existing) = merged.get_mut(&dedup_key) {
            for src in c.sources {
                if !existing.sources.contains(&src) {
                    existing.sources.push(src);
                }
            }
            if existing.year == 0 && c.year > 0 {
                existing.year = c.year;
            }
            if existing.genre.is_empty() && !c.genre.is_empty() {
                existing.genre = c.genre;
            }
            if existing.track == 0 && c.track > 0 {
                existing.track = c.track;
            }
            if existing.disc == 0 && c.disc > 0 {
                existing.disc = c.disc;
            }
            if existing.apple_url.is_empty() && !c.apple_url.is_empty() {
                existing.apple_url = c.apple_url;
                // Обложка Apple Music приоритетна.
                if !c.cover_url.is_empty() {
                    existing.cover_url = c.cover_url;
                    existing.cover_small = c.cover_small;
                }
            } else if existing.cover_url.is_empty() && !c.cover_url.is_empty() {
                existing.cover_url = c.cover_url;
                existing.cover_small = c.cover_small;
            }
            if c.artists.len() > existing.artists.len() {
                existing.artists = c.artists;
            }
        } else {
            merged.insert(dedup_key, c);
        }
    }
    let mut list: Vec<TagCandidate> = merged.into_values().collect();
    for c in &mut list {
        c.score = score_candidate(c, q_artist, q_main, is_album);
    }
    list.sort_by(|a, b| b.score.cmp(&a.score).then_with(|| a.title.cmp(&b.title)));
    list.truncate(12);
    list
}

pub async fn search_tags(q: &SearchQuery, splitter: &Splitter) -> Vec<TagCandidate> {
    let is_album = q.kind == "album";
    let main = if is_album {
        if !q.album.trim().is_empty() { q.album.trim() } else { q.title.trim() }
    } else {
        if !q.title.trim().is_empty() { q.title.trim() } else { q.album.trim() }
    };
    let artist = q.artist.trim();
    if main.is_empty() && artist.is_empty() {
        return Vec::new();
    }
    let cache_key = format!("{}|{}|{}", if is_album { "album" } else { "track" }, norm_key(artist), norm_key(main));
    {
        let c = cache().lock().unwrap_or_else(|e| e.into_inner());
        if let Some((at, data)) = c.get(&cache_key) {
            if at.elapsed() < CACHE_TTL {
                return data.clone();
            }
        }
    }
    let client = match reqwest::Client::builder().timeout(HTTP_TIMEOUT).build() {
        Ok(c) => c,
        Err(_) => return Vec::new(),
    };
    let term = format!("{artist} {main}").trim().to_string();
    let (it, dz, mb) = tokio::join!(
        search_itunes(&client, &term, is_album, splitter),
        search_deezer(&client, artist, main, is_album, splitter),
        search_musicbrainz(&client, artist, main, is_album, splitter),
    );
    let mut all = Vec::with_capacity(it.len() + dz.len() + mb.len());
    all.extend(it);
    all.extend(dz);
    all.extend(mb);
    let result = merge_and_rank(all, &clean_for_key(artist), &clean_for_key(main), is_album);
    {
        let mut c = cache().lock().unwrap_or_else(|e| e.into_inner());
        if c.len() > 200 {
            c.retain(|_, (at, _)| at.elapsed() < CACHE_TTL);
        }
        c.insert(cache_key, (Instant::now(), result.clone()));
    }
    result
}

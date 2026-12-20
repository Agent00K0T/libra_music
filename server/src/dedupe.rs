//! Есть ли трек уже в библиотеке: сравнение по альбому, названию и исполнителю.
//! Порт `dedupe.py` (MIT). Индекс строится из снимка библиотеки и свежих добавок.

use std::{
    collections::{HashMap, HashSet},
    path::{Path, PathBuf},
    sync::{Mutex, OnceLock},
};

use regex::Regex;
use serde_json::Value;

use crate::{
    artists::{norm_key, split_title, Splitter},
    state::AppState,
    tags::{read_tags, Tags},
};

fn topic_re() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| Regex::new(r"\s+-\s+topic$").unwrap())
}

fn punct_re() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| Regex::new(r"[^\w]+").unwrap())
}

fn release_kind_re() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| Regex::new(r"(?i)\s*[-–—]\s*(single|ep)\s*$|\s*[(\[](single|ep)[)\]]\s*$").unwrap())
}

pub fn title_key(title: &str) -> String {
    let base = norm_key(&split_title(title).0).replace('_', " ");
    punct_re().replace_all(&base, " ").trim().to_owned()
}

pub fn artist_key(name: &str) -> String {
    let normed = norm_key(name);
    topic_re().replace(&normed, "").into_owned()
}

/// «Вершина - Single» и «Вершина» — один релиз.
pub fn album_key(album: &str) -> String {
    let base = release_kind_re().replace(album, "").into_owned();
    punct_re().replace_all(&norm_key(&base).replace('_', " "), " ").trim().to_owned()
}

fn key(album: &str, title: &str) -> (String, String) {
    (album_key(album), title_key(title))
}

#[derive(Default)]
struct Cache {
    version: String,
    titles: HashMap<(String, String), HashSet<String>>,
    added: HashMap<(String, String), HashSet<String>>,
}

pub struct LibraryIndex {
    snapshot_root: PathBuf,
    splitter: Splitter,
    cache: Mutex<Cache>,
}

impl LibraryIndex {
    pub fn new(snapshot_root: PathBuf, splitter: Splitter) -> Self {
        LibraryIndex { snapshot_root, splitter, cache: Mutex::new(Cache::default()) }
    }

    /// Список мог устареть, если приложение давно не открывали.
    pub async fn refresh(&self, state: &AppState, username: &str) {
        let Some(creds) = state.activity.creds(username).await else { return };
        if let Err(e) = crate::snapshot::ensure_fresh(state, &creds).await {
            tracing::warn!("список библиотеки не обновлён: {e}");
        }
    }

    fn load(&self, cache: &mut Cache) {
        let meta = crate::snapshot::read_meta(&self.snapshot_root);
        let version = meta
            .as_ref()
            .and_then(|m| m.get("version"))
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_owned();
        if version == cache.version {
            return;
        }
        let mut titles: HashMap<(String, String), HashSet<String>> = HashMap::new();
        if let Some(meta) = &meta {
            for song in crate::snapshot::songs_list(&self.snapshot_root, meta) {
                let mut names: Vec<String> = song
                    .get("artists")
                    .and_then(Value::as_array)
                    .map(|list| {
                        list.iter()
                            .filter_map(|a| a.get("name").and_then(Value::as_str).map(str::to_owned))
                            .collect()
                    })
                    .unwrap_or_default();
                if names.is_empty() {
                    if let Some(artist) = song.get("artist").and_then(Value::as_str) {
                        names.push(artist.to_owned());
                    }
                }
                if let Some(list) = song.get("albumArtists").and_then(Value::as_array) {
                    names.extend(list.iter().filter_map(|a| a.get("name").and_then(Value::as_str).map(str::to_owned)));
                }
                let album = song.get("album").and_then(Value::as_str).unwrap_or("");
                let title = song.get("title").and_then(Value::as_str).unwrap_or("");
                titles
                    .entry(key(album, title))
                    .or_default()
                    .extend(names.iter().map(|n| artist_key(n)).filter(|n| !n.is_empty()));
            }
        }
        cache.titles = titles;
        cache.version = version;
    }

    fn names(&self, artists: &[String]) -> HashSet<String> {
        let mut out = HashSet::new();
        for a in artists {
            if a.is_empty() {
                continue;
            }
            out.insert(artist_key(a));
            for x in self.splitter.split(a, false) {
                out.insert(artist_key(&x));
            }
        }
        out
    }

    pub fn has(&self, artists: &[String], title: &str, album: &str) -> bool {
        let pair = key(album, title);
        if pair.0.is_empty() || pair.1.is_empty() {
            return false;
        }
        let names = self.names(artists);
        if names.is_empty() {
            return false;
        }
        let mut cache = self.cache.lock().unwrap();
        self.load(&mut cache);
        let known: HashSet<&String> = cache
            .titles
            .get(&pair)
            .into_iter()
            .chain(cache.added.get(&pair))
            .flatten()
            .collect();
        names.iter().any(|n| known.contains(n))
    }

    pub fn add(&self, artists: &[String], title: &str, album: &str) {
        let pair = key(album, title);
        let names = self.names(artists);
        self.cache.lock().unwrap().added.entry(pair).or_default().extend(names);
    }

    pub fn file_info(&self, path: &Path) -> Option<(Vec<String>, String, String)> {
        let tags = read_tags(path).ok()?;
        Some(Self::tags_info(&tags))
    }

    pub fn tags_info(tags: &Tags) -> (Vec<String>, String, String) {
        let mut artists = tags.artists.clone();
        artists.push(tags.album_artist.clone());
        artists.extend(split_title(&tags.title).1);
        (artists, tags.title.clone(), tags.album.clone())
    }
}

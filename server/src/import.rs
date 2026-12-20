//! Импорт файлов в библиотеку (порт `Library.import_file/import_dir` из `library.py`, MIT):
//! разделить исполнителей, исправить расширение по формату, положить по тегам
//! (или в ID-хранилище), вынуть встроенную обложку в реестр.

use std::{
    collections::{HashMap, HashSet},
    path::{Path, PathBuf},
    sync::OnceLock,
    time::UNIX_EPOCH,
};

use regex::Regex;
use rusqlite::{params, Connection};
use serde_json::{json, Map, Value};

use crate::{
    art_registry::Registry,
    art_write,
    artists::{all_artists, norm_key, split_title, Splitter},
    db::Db,
    error::{ApiError, ApiResult},
    library::AUDIO_EXTS,
    organize,
    tags::{self, Tags},
    util::random_hex,
};

#[derive(Debug)]
pub enum ImportError {
    /// Такой трек уже лежит в папке альбома (докачка).
    AlreadyThere,
    Failed(ApiError),
}

impl From<ApiError> for ImportError {
    fn from(e: ApiError) -> Self {
        ImportError::Failed(e)
    }
}

impl From<rusqlite::Error> for ImportError {
    fn from(e: rusqlite::Error) -> Self {
        ImportError::Failed(e.into())
    }
}

fn internal(e: impl std::fmt::Display) -> ApiError {
    ApiError::Internal(e.to_string())
}

type F = Result<Value, ImportError>;

pub struct ImportCtx<'a> {
    pub db: &'a Db,
    pub root: &'a Path,
    pub upload_dir: &'a Path,
    pub artwork_dir: &'a Path,
    pub layout: &'a str,
    pub splitter: &'a Splitter,
}

fn suffix_lower(path: &Path) -> String {
    path.extension()
        .map(|e| format!(".{}", e.to_string_lossy().to_lowercase()))
        .unwrap_or_default()
}

fn title_key_lib(title: &str) -> String {
    norm_key(&split_title(title).0)
}

/// Ключ альбома для таблицы алиасов ID-хранилища (`album_index.album_key`).
fn album_alias_key(tags: &Tags) -> String {
    let artist = if !tags.album_artist.is_empty() {
        tags.album_artist.clone()
    } else {
        tags.artists.first().cloned().unwrap_or_default()
    };
    format!("{}\u{1f}{}", norm_key(&artist), norm_key(&tags.album))
}

fn ensure_alias_table(conn: &Connection) -> ApiResult<()> {
    conn.execute_batch(
        "CREATE TABLE IF NOT EXISTS storage_album_aliases \
         (alias TEXT NOT NULL, album_group TEXT NOT NULL, PRIMARY KEY (alias, album_group));",
    )?;
    Ok(())
}

impl<'a> ImportCtx<'a> {
    fn rel_of(&self, path: &Path) -> String {
        path.strip_prefix(self.root)
            .unwrap_or(path)
            .to_string_lossy()
            .replace('\\', "/")
    }

    fn first_time(&self, conn: &Connection, rel: &str, path: &Path) -> Option<f64> {
        crate::exttags::file_time(conn, rel)
            .or_else(|| {
                std::fs::metadata(path)
                    .ok()
                    .and_then(|m| m.modified().ok())
                    .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                    .map(|d| d.as_secs_f64())
            })
    }

    fn remember_time(&self, conn: &Connection, old: &str, new: &str, first: Option<f64>) -> ApiResult<()> {
        if let Some(first) = first {
            crate::exttags::clear_file_time(conn, old)?;
            crate::exttags::set_file_time(conn, new, first)?;
        }
        Ok(())
    }

    /// Изменения для разделения исполнителей (порт `Library.split_tags`).
    pub fn split_tags(&self, t: &Tags, strict: bool) -> Map<String, Value> {
        let mut changes = Map::new();
        let (title, guests) = split_title(&t.title);
        let mut joined: Vec<String> = Vec::new();
        let mut seen: HashSet<String> = HashSet::new();
        for (index, a) in t.artists.iter().chain(guests.iter()).enumerate() {
            let is_guest = index >= t.artists.len();
            let strict_one = strict && !is_guest && !guests.contains(a);
            for x in self.splitter.split(a, strict_one) {
                if seen.insert(norm_key(&x)) {
                    joined.push(x);
                }
            }
        }
        if !guests.is_empty() && title != t.title {
            changes.insert("title".into(), json!(title));
        }
        if !joined.is_empty() && joined != t.artists {
            changes.insert("artists".into(), json!(joined));
        }
        if !t.album_artist.is_empty() && t.album_artists.is_empty() {
            let aa = self.splitter.split(&t.album_artist, strict);
            if aa.len() > 1 {
                changes.insert("album_artists".into(), json!(aa));
            }
        }
        changes
    }

    /// Общий исполнитель альбома для треков одного релиза (порт `album_artist_fixes`).
    pub fn album_artist_fixes(
        &self,
        files: &[PathBuf],
        release: Option<&[String]>,
    ) -> HashMap<PathBuf, Map<String, Value>> {
        let mut groups: HashMap<String, Vec<(PathBuf, Tags)>> = HashMap::new();
        let mut order: Vec<String> = Vec::new();
        for p in files {
            let Ok(t) = tags::read_tags(p) else { continue };
            if t.album.trim().is_empty() {
                continue;
            }
            let key = norm_key(&t.album);
            if !groups.contains_key(&key) {
                order.push(key.clone());
            }
            groups.entry(key).or_default().push((p.clone(), t));
        }
        let mut out: HashMap<PathBuf, Map<String, Value>> = HashMap::new();
        for key in order {
            let group = &groups[&key];
            let mut named: Vec<String> = Vec::new();
            for (_, t) in group {
                let trimmed = t.album_artist.trim();
                if !trimmed.is_empty() && !named.iter().any(|n| n == trimmed) {
                    named.push(trimmed.to_owned());
                }
            }
            let change: Map<String, Value> = if named.len() == 1 {
                if group.len() < 2 {
                    continue;
                }
                let main = named[0].clone();
                let multi = group
                    .iter()
                    .find(|(_, t)| t.album_artist.trim() == main && !t.album_artists.is_empty())
                    .map(|(_, t)| t.album_artists.clone())
                    .unwrap_or_default();
                let mut change = Map::new();
                change.insert("album_artist".into(), json!(main));
                if !multi.is_empty() {
                    change.insert("album_artists".into(), json!(multi));
                }
                change
            } else if named.is_empty() {
                let chosen = if let Some(release) = release {
                    let per: Vec<Vec<String>> = release.iter().map(|a| vec![a.clone()]).collect();
                    all_artists(self.splitter, &per)
                } else {
                    let per: Vec<Vec<String>> = group.iter().map(|(_, t)| t.artists.clone()).collect();
                    all_artists(self.splitter, &per)
                };
                if chosen.is_empty() {
                    continue;
                }
                let mut change = Map::new();
                change.insert("album_artist".into(), json!(chosen.join(", ")));
                change.insert("album_artists".into(), json!(chosen));
                change
            } else {
                continue;
            };
            let wanted_artist = change.get("album_artist").and_then(Value::as_str).unwrap_or("");
            for (p, t) in group {
                let artist_differs = t.album_artist.trim() != wanted_artist;
                let artists_differ = change
                    .get("album_artists")
                    .is_some_and(|v| v.as_array().is_some_and(|list| t.album_artists != *list));
                if artist_differs || artists_differ {
                    out.insert(p.clone(), change.clone());
                }
            }
        }
        out
    }

    fn groups_for_albums(&self, conn: &Connection, names: &[String]) -> Vec<String> {
        ensure_alias_table(conn).ok();
        let values: Vec<String> = names.iter().map(|n| norm_key(n)).collect::<HashSet<_>>().into_iter().collect();
        if values.is_empty() {
            return Vec::new();
        }
        let placeholders = values.iter().map(|_| "?").collect::<Vec<_>>().join(",");
        let sql = format!(
            "SELECT DISTINCT album_group FROM storage_album_aliases \
             WHERE substr(alias,instr(alias,char(31))+1) IN ({placeholders})"
        );
        let mut stmt = match conn.prepare(&sql) {
            Ok(s) => s,
            Err(_) => return Vec::new(),
        };
        let params: Vec<&dyn rusqlite::ToSql> = values.iter().map(|v| v as &dyn rusqlite::ToSql).collect();
        let rows = stmt.query_map(params.as_slice(), |r| r.get::<_, String>(0));
        match rows {
            Ok(rows) => rows.filter_map(Result::ok).collect(),
            Err(_) => Vec::new(),
        }
    }

    /// Этот альбом уже есть в библиотеке (докачка того же релиза): его исполнитель альбома.
    pub fn existing_album(&self, album: &str, artists: &[String]) -> Option<Map<String, Value>> {
        let base = {
            static RE: OnceLock<Regex> = OnceLock::new();
            let re = RE.get_or_init(|| Regex::new(r"(?i)\s+-\s+(Single|EP)$").unwrap());
            re.replace(album.trim(), "").into_owned()
        };
        let mut names: Vec<String> = Vec::new();
        for n in [album.to_owned(), base.clone(), format!("{base} - Single"), format!("{base} - EP")] {
            let safe = organize::safe_part(&n, "Без альбома");
            if !names.contains(&safe) {
                names.push(safe);
            }
        }
        let want: HashSet<String> = artists
            .iter()
            .filter(|a| !a.is_empty())
            .flat_map(|a| self.splitter.split(a, false))
            .map(|x| norm_key(&x))
            .collect();

        let mut tracks: Vec<PathBuf> = Vec::new();
        if self.layout == "id" {
            if let Ok(conn) = self.db.connect() {
                let reg = Registry::new(&conn);
                for group in self.groups_for_albums(&conn, &names) {
                    if let Ok(paths) = reg.paths_in_group(&group) {
                        let mut paths = paths;
                        paths.sort();
                        if let Some(p) = paths.iter().map(|rel| self.root.join(rel)).find(|p| p.is_file()) {
                            tracks.push(p);
                        }
                    }
                }
            }
        } else {
            let Ok(root_entries) = std::fs::read_dir(self.root) else { return None };
            let artist_dirs: Vec<PathBuf> = root_entries.flatten().map(|e| e.path()).filter(|p| p.is_dir()).collect();
            for dir in &artist_dirs {
                for name in &names {
                    let folder = dir.join(name);
                    if folder.is_dir() {
                        if let Ok(entries) = std::fs::read_dir(&folder) {
                            let mut files: Vec<PathBuf> = entries
                                .flatten()
                                .map(|e| e.path())
                                .filter(|p| p.is_file() && AUDIO_EXTS.contains(&suffix_lower(p).as_str()))
                                .collect();
                            files.sort();
                            if let Some(first) = files.into_iter().next() {
                                tracks.push(first);
                            }
                        }
                    }
                }
            }
        }

        let base_key = norm_key(&base);
        let mut best: Option<Map<String, Value>> = None;
        let mut best_score = 0usize;
        for track in tracks {
            let Ok(t) = tags::read_tags(&track) else { continue };
            let stripped = {
                static RE: OnceLock<Regex> = OnceLock::new();
                let re = RE.get_or_init(|| Regex::new(r"(?i)\s+-\s+(Single|EP)$").unwrap());
                re.replace(t.album.trim(), "").into_owned()
            };
            if norm_key(&stripped) != base_key {
                continue;
            }
            let mut have: HashSet<String> = HashSet::new();
            let album_artists = if !t.album_artists.is_empty() {
                t.album_artists.clone()
            } else {
                vec![t.album_artist.clone()]
            };
            for a in album_artists.iter().filter(|a| !a.is_empty()).chain(t.artists.iter()) {
                for x in self.splitter.split(a, false) {
                    have.insert(norm_key(&x));
                }
            }
            let score = have.intersection(&want).count();
            if score > best_score {
                let aa = if !t.album_artist.is_empty() {
                    t.album_artist.clone()
                } else {
                    t.artists.first().cloned().unwrap_or_default()
                };
                let mut change = Map::new();
                change.insert("album".into(), json!(t.album));
                change.insert("album_artist".into(), json!(aa));
                if !t.album_artists.is_empty() {
                    change.insert("album_artists".into(), json!(t.album_artists));
                }
                best = Some(change);
                best_score = score;
            }
        }
        best
    }

    fn titles_in_folder(&self, conn: &Connection, folder: &Path) -> HashSet<String> {
        let mut paths: Vec<PathBuf> = Vec::new();
        if self.layout == "id" {
            if let Ok(rel_folder) = folder.strip_prefix(self.root) {
                let group = rel_folder.to_string_lossy().replace('\\', "/");
                if let Ok(list) = Registry::new(conn).paths_in_group(&group) {
                    paths = list.iter().map(|rel| self.root.join(rel)).filter(|p| p.is_file()).collect();
                }
            }
        } else if folder.is_dir() {
            if let Ok(entries) = std::fs::read_dir(folder) {
                paths = entries.flatten().map(|e| e.path()).filter(|p| p.is_file()).collect();
            }
        }
        let mut names = HashSet::new();
        for p in paths {
            if !AUDIO_EXTS.contains(&suffix_lower(&p).as_str()) {
                continue;
            }
            if let Ok(t) = tags::read_tags(&p) {
                let title = if !t.title.is_empty() {
                    t.title.clone()
                } else {
                    p.file_stem().unwrap_or_default().to_string_lossy().into_owned()
                };
                names.insert(title_key_lib(&title));
            }
        }
        names
    }

    fn take_cover(&self, conn: &Connection, dest: &Path) -> ApiResult<()> {
        let rel = self.rel_of(dest);
        if let Some((data, _mime)) = tags::read_embedded_cover(dest)? {
            match art_write::put(self.artwork_dir, &data, true) {
                Ok(art) => {
                    let reg = Registry::new(conn);
                    let siblings = crate::library::siblings(self.root, &reg, &rel, dest)?;
                    reg.attach(&rel, &art, &siblings, false)?;
                }
                // битая обложка остаётся в файле, как в Python
                Err(ApiError::BadRequest(_)) => return Ok(()),
                Err(e) => return Err(e),
            }
        }
        let first = self.first_time(conn, &rel, dest);
        if tags::strip_covers(dest)? {
            self.remember_time(conn, &rel, &rel, first)?;
        }
        Ok(())
    }

    /// Один файл → разделить исполнителей → положить в библиотеку по тегам.
    pub fn import_file(
        &self,
        src: &Path,
        split_artists: bool,
        copy: bool,
        strict: bool,
        extra: Option<&Map<String, Value>>,
        have: Option<&mut HashMap<PathBuf, HashSet<String>>>,
    ) -> F {
        let src_name = src.file_name().unwrap_or_default().to_string_lossy().into_owned();
        if !AUDIO_EXTS.contains(&suffix_lower(src).as_str()) {
            return Err(ImportError::Failed(ApiError::BadRequest(format!("не аудиофайл: {src_name}"))));
        }
        let mut work = src.to_path_buf();
        if copy {
            std::fs::create_dir_all(self.upload_dir).map_err(|e| ImportError::Failed(internal(e)))?;
            let tmp = self.upload_dir.join(format!(".{}{}", random_hex(16), suffix_lower(src)));
            std::fs::copy(src, &tmp).map_err(|e| ImportError::Failed(internal(e)))?;
            work = tmp;
        }

        let result = (|work: &mut PathBuf| -> Result<(PathBuf, Tags), ImportError> {
            let ext = tags::real_ext(work)?;
            if !ext.is_empty() && ext != suffix_lower(work) {
                let fixed = work.with_extension(ext.trim_start_matches('.'));
                std::fs::rename(&*work, &fixed).map_err(internal)?;
                *work = fixed;
            }
            if let Some(extra) = extra {
                tags::write_tags(work, extra)?;
            }
            let mut t = tags::read_tags(work)?;
            if split_artists {
                let ch = self.split_tags(&t, strict);
                if !ch.is_empty() {
                    t = tags::write_tags(work, &ch)?;
                }
            }

            let conn = self.db.connect()?;
            let group: Option<String> = if self.layout == "id" {
                ensure_alias_table(&conn)?;
                let alias = album_alias_key(&t);
                let found: Vec<String> = {
                    let mut stmt = conn.prepare("SELECT album_group FROM storage_album_aliases WHERE alias=?1")?;
                    let rows = stmt.query_map([&alias], |r| r.get::<_, String>(0))?;
                    rows.collect::<rusqlite::Result<Vec<_>>>()?
                };
                if found.len() > 1 {
                    return Err(ImportError::Failed(ApiError::BadRequest(
                        "Найдено несколько альбомов с одинаковым названием и исполнителем".into(),
                    )));
                }
                match found.into_iter().next() {
                    Some(g) => Some(g),
                    None => {
                        let g = format!("album-{}", random_hex(16));
                        conn.execute(
                            "INSERT OR IGNORE INTO storage_album_aliases VALUES (?1,?2)",
                            params![alias, g],
                        )?;
                        Some(g)
                    }
                }
            } else {
                None
            };

            if let Some(have) = have {
                let folder = match &group {
                    Some(g) => self.root.join(g),
                    None => self
                        .root
                        .join(organize::target_relpath(&t, &suffix_lower(work)))
                        .parent()
                        .unwrap_or(self.root)
                        .to_path_buf(),
                };
                let stem = src.file_stem().unwrap_or_default().to_string_lossy().into_owned();
                let key_title = title_key_lib(if !t.title.is_empty() { &t.title } else { &stem });
                let titles = have
                    .entry(folder.clone())
                    .or_insert_with(|| self.titles_in_folder(&conn, &folder));
                if titles.contains(&key_title) {
                    let _ = std::fs::remove_file(&*work);
                    return Err(ImportError::AlreadyThere);
                }
                titles.insert(key_title);
            }

            let dest = if let Some(group) = &group {
                let dest = store_file(work, self.root)?;
                let rel = self.rel_of(&dest);
                if let Err(e) = Registry::new(&conn).set_group(&rel, group) {
                    let _ = std::fs::rename(&dest, &*work)
                        .or_else(|_| std::fs::copy(&dest, &*work).map(|_| ()).map_err(std::io::Error::other));
                    return Err(e.into());
                }
                dest
            } else {
                organize::move_into_library(work, self.root, &t)?
            };
            Ok((dest, t))
        })(&mut work);

        let (dest, t) = match result {
            Ok(v) => v,
            Err(ImportError::AlreadyThere) => return Err(ImportError::AlreadyThere),
            Err(ImportError::Failed(e)) => {
                if copy {
                    let _ = std::fs::remove_file(&work);
                }
                return Err(ImportError::Failed(e));
            }
        };

        let cover_result = match self.db.connect() {
            Ok(conn) => self.take_cover(&conn, &dest),
            Err(e) => Err(e.into()),
        };
        if let Err(e) = cover_result {
            tracing::warn!("обложка {} не перенесена: {e}", dest.file_name().unwrap_or_default().to_string_lossy());
        }
        // загрузка дописывает метаданные в хранилище сразу, без полного пересканирования
        if let Ok(conn) = self.db.connect() {
            let rel = self.rel_of(&dest);
            if let Err(e) = crate::exttags::put(&conn, &rel, &t) {
                tracing::warn!("метаданные {} не сохранены: {e}", dest.file_name().unwrap_or_default().to_string_lossy());
            }
        }

        Ok(json!({
            "source": src_name,
            "path": self.rel_of(&dest),
            "artists": t.artists,
            "album_artists": if t.album_artists.is_empty() { vec![t.album_artist.clone()] } else { t.album_artists },
            "title": t.title,
        }))
    }

    /// Папка → список результатов. `merge` — докачка: имеющиеся треки не кладутся второй раз.
    pub fn import_dir(
        &self,
        folder: &Path,
        merge: bool,
        release: Option<&[String]>,
    ) -> Vec<Value> {
        let mut files = audio_files(folder);
        files.sort();
        let mut fixes = self.album_artist_fixes(&files, release);
        let mut have: Option<HashMap<PathBuf, HashSet<String>>> = if merge { Some(HashMap::new()) } else { None };

        if merge {
            let mut albums: HashMap<String, Vec<PathBuf>> = HashMap::new();
            let mut artists: HashMap<String, Vec<String>> = HashMap::new();
            for p in &files {
                let Ok(t) = tags::read_tags(p) else { continue };
                if t.album.trim().is_empty() {
                    continue;
                }
                albums.entry(t.album.clone()).or_default().push(p.clone());
                let fix = fixes.get(p);
                let mut names: Vec<String> = match fix.and_then(|f| f.get("album_artists")) {
                    Some(Value::Array(list)) => list.iter().filter_map(Value::as_str).map(str::to_owned).collect(),
                    _ => {
                        let mut v = vec![fix
                            .and_then(|f| f.get("album_artist"))
                            .and_then(Value::as_str)
                            .unwrap_or(&t.album_artist)
                            .to_owned()];
                        v.extend(t.artists.iter().cloned());
                        v
                    }
                };
                artists.entry(t.album.clone()).or_default().append(&mut names);
            }
            for (album, paths) in &albums {
                let wanted: Vec<String> = artists[album].iter().filter(|a| !a.is_empty()).cloned().collect();
                if let Some(found) = self.existing_album(album, &wanted) {
                    for p in paths {
                        let mut merged = fixes.get(p).cloned().unwrap_or_default();
                        for (k, v) in &found {
                            merged.insert(k.clone(), v.clone());
                        }
                        if !found.contains_key("album_artists") {
                            merged.insert("album_artists".into(), json!([]));
                        }
                        fixes.insert(p.clone(), merged);
                    }
                }
            }
        }

        let mut results = Vec::new();
        for p in &files {
            let extra = fixes.get(p);
            match self.import_file(p, true, false, false, extra, have.as_mut()) {
                Ok(result) => {
                    let mut entry = json!({ "ok": true });
                    if let Some(map) = result.as_object() {
                        entry.as_object_mut().unwrap().extend(map.clone());
                    }
                    results.push(entry);
                }
                Err(ImportError::AlreadyThere) => {
                    results.push(json!({ "ok": false, "dup": true, "source": p.file_name().unwrap_or_default().to_string_lossy() }));
                }
                Err(ImportError::Failed(e)) => {
                    results.push(json!({ "ok": false, "source": p.file_name().unwrap_or_default().to_string_lossy(), "error": e.to_string() }));
                }
            }
        }
        let _ = std::fs::remove_dir_all(folder);
        results
    }
}

/// Аудиофайлы папки рекурсивно (как `rglob` в Python).
pub fn audio_files(folder: &Path) -> Vec<PathBuf> {
    fn walk(dir: &Path, out: &mut Vec<PathBuf>) {
        let Ok(entries) = std::fs::read_dir(dir) else { return };
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_dir() {
                walk(&p, out);
            } else if p.is_file() && AUDIO_EXTS.contains(&suffix_lower(&p).as_str()) {
                out.push(p);
            }
        }
    }
    let mut out = Vec::new();
    walk(folder, &mut out);
    out
}

fn new_track_rel(extension: &str) -> ApiResult<PathBuf> {
    let extension = extension.to_lowercase();
    if !AUDIO_EXTS.contains(&extension.as_str()) {
        return Err(ApiError::BadRequest("Неподдерживаемый формат музыки".into()));
    }
    let track_id = random_hex(16);
    Ok(PathBuf::from(track_id[..2].to_string()).join(format!("{track_id}{extension}")))
}

enum StoreOutcome {
    Placed,
    Exists,
}

fn rename_no_replace(src: &Path, dest: &Path) -> ApiResult<StoreOutcome> {
    match std::fs::hard_link(src, dest) {
        Ok(()) => {
            std::fs::remove_file(src).map_err(internal)?;
            Ok(StoreOutcome::Placed)
        }
        Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => Ok(StoreOutcome::Exists),
        Err(_) => {
            // другой файловой системы: сначала копия под именем без аудиорасширения
            let temporary = dest.parent().unwrap().join(format!(".libra-import-{}", random_hex(16)));
            let copied = (|| -> ApiResult<()> {
                std::fs::copy(src, &temporary).map_err(internal)?;
                let meta = std::fs::metadata(src).map_err(internal)?;
                std::fs::set_permissions(&temporary, meta.permissions()).map_err(internal)?;
                if let Ok(modified) = meta.modified() {
                    std::fs::File::open(&temporary)
                        .and_then(|f| f.set_times(std::fs::FileTimes::new().set_modified(modified)))
                        .map_err(internal)?;
                }
                Ok(())
            })();
            if let Err(e) = copied {
                let _ = std::fs::remove_file(&temporary);
                return Err(e);
            }
            match std::fs::hard_link(&temporary, dest) {
                Ok(()) => {
                    let _ = std::fs::remove_file(&temporary);
                    if let Ok(dir) = std::fs::File::open(dest.parent().unwrap()) {
                        let _ = dir.sync_all();
                    }
                    std::fs::remove_file(src).map_err(internal)?;
                    Ok(StoreOutcome::Placed)
                }
                Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => {
                    let _ = std::fs::remove_file(&temporary);
                    Ok(StoreOutcome::Exists)
                }
                Err(e) => {
                    let _ = std::fs::remove_file(&temporary);
                    Err(internal(e))
                }
            }
        }
    }
}

/// Перенести файл в хранилище по новому ID, не перезаписывая чужие файлы (`id_storage.store_file`).
pub fn store_file(source: &Path, root: &Path) -> ApiResult<PathBuf> {
    for _ in 0..10 {
        let dest = root.join(new_track_rel(&suffix_lower(source))?);
        if dest.exists() {
            continue;
        }
        if let Some(parent) = dest.parent() {
            std::fs::create_dir_all(parent).map_err(internal)?;
        }
        match rename_no_replace(source, &dest)? {
            StoreOutcome::Placed => return Ok(dest),
            StoreOutcome::Exists => continue,
        }
    }
    Err(ApiError::Internal("не удалось выделить уникальный путь".into()))
}

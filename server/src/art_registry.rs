//! Запись в реестр «альбом/трек → картинка» (порт `ArtRegistry` из artwork.py, MIT).
//! Чтение для раздачи файлов лежит в `artwork.rs`; здесь то, что меняет реестр при смене обложки.
//!
//! Альбом — папка `Исполнитель альбома/Альбом`. Режимы:
//! - `shared`: одна картинка на весь альбом, записей на треки нет (синглы тоже);
//! - `per_track`: у треков свои картинки, у альбома — лицевая (может быть пустой).
//! Картинка трека: своя запись, иначе картинка альбома. Пути относительно библиотеки, через «/».

use std::{
    collections::{HashMap, HashSet},
    time::{SystemTime, UNIX_EPOCH},
};

use rusqlite::{params, Connection, OptionalExtension};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AlbumArt {
    pub art: String,
    pub mode: String,
}

/// `str(PurePosixPath(path).parent)`: «a/b/c.mp3» → «a/b», «c.mp3» → «.».
pub fn folder_of(path: &str) -> String {
    match path.rsplit_once('/') {
        Some(("", _)) => "/".to_string(),
        Some((head, _)) => head.to_string(),
        None => ".".to_string(),
    }
}

fn now() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| (d.as_nanos() / 1000) as i64)
        .unwrap_or(0)
}

/// Работает поверх переданного соединения: вызывай внутри `Db::call`.
pub struct Registry<'a> {
    c: &'a Connection,
}

impl<'a> Registry<'a> {
    pub fn new(c: &'a Connection) -> Self {
        Registry { c }
    }

    // ------------------------------------------------------------ чтение

    pub fn album(&self, folder: &str) -> rusqlite::Result<Option<AlbumArt>> {
        self.c
            .query_row("SELECT art, mode FROM art_albums WHERE folder=?1", params![folder], |r| {
                Ok(AlbumArt { art: r.get(0)?, mode: r.get(1)? })
            })
            .optional()
    }

    /// Группа обложки: явная связь с альбомом или прежняя папка.
    pub fn group(&self, path: &str) -> rusqlite::Result<String> {
        let row: Option<String> = self
            .c
            .query_row(
                "SELECT album_group FROM tracks_meta WHERE rel_path=?1 AND album_group IS NOT NULL",
                params![path],
                |r| r.get(0),
            )
            .optional()?;
        Ok(row.unwrap_or_else(|| folder_of(path)))
    }

    pub fn has_group(&self, path: &str) -> rusqlite::Result<bool> {
        Ok(self
            .c
            .query_row(
                "SELECT 1 FROM tracks_meta WHERE rel_path=?1 AND album_group IS NOT NULL",
                params![path],
                |r| r.get::<_, i64>(0),
            )
            .optional()?
            .is_some())
    }

    pub fn set_group(&self, path: &str, album_group: &str) -> rusqlite::Result<()> {
        self.c.execute(
            "INSERT INTO tracks_meta(rel_path, album_group, updated_at) VALUES (?1,?2,?3) \
             ON CONFLICT(rel_path) DO UPDATE SET album_group=excluded.album_group, updated_at=excluded.updated_at",
            params![path, album_group, now()],
        )?;
        Ok(())
    }

    /// Треки, явно привязанные к группе обложки.
    pub fn paths_in_group(&self, group: &str) -> rusqlite::Result<Vec<String>> {
        let mut st = self.c.prepare("SELECT rel_path FROM tracks_meta WHERE album_group=?1")?;
        let rows = st.query_map(params![group], |r| r.get::<_, String>(0))?;
        rows.collect()
    }

    pub fn groups(&self) -> rusqlite::Result<HashMap<String, String>> {
        let mut st = self.c.prepare(
            "SELECT rel_path, album_group FROM tracks_meta WHERE album_group IS NOT NULL",
        )?;
        let rows = st.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?;
        rows.collect()
    }

    pub fn track_row(&self, path: &str) -> rusqlite::Result<Option<String>> {
        self.c
            .query_row(
                "SELECT art FROM tracks_meta WHERE rel_path=?1 AND art IS NOT NULL",
                params![path],
                |r| r.get(0),
            )
            .optional()
    }

    /// Картинка трека: своя, иначе альбома. Пустая строка — обложки нет.
    pub fn resolve(&self, path: &str) -> rusqlite::Result<String> {
        if let Some(own) = self.track_row(path)? {
            return Ok(own);
        }
        Ok(self.album(&self.group(path)?)?.map(|a| a.art).unwrap_or_default())
    }

    pub fn album_art(&self, folder: &str) -> rusqlite::Result<String> {
        Ok(self.album(folder)?.map(|a| a.art).unwrap_or_default())
    }

    /// Весь реестр разом: (папка → картинка, трек → картинка).
    pub fn snapshot(&self) -> rusqlite::Result<(HashMap<String, String>, HashMap<String, String>)> {
        let pairs = |sql: &str| -> rusqlite::Result<HashMap<String, String>> {
            let mut st = self.c.prepare(sql)?;
            let rows = st.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?;
            rows.collect()
        };
        Ok((
            pairs("SELECT folder, art FROM art_albums")?,
            pairs("SELECT rel_path, art FROM tracks_meta WHERE art IS NOT NULL")?,
        ))
    }

    /// Меняется при любой правке реестра: по ней список библиотеки понимает, что пора пересобраться.
    pub fn version(&self) -> rusqlite::Result<String> {
        let stat = |sql: &str| -> rusqlite::Result<(i64, i64)> {
            self.c.query_row(sql, [], |r| Ok((r.get(0)?, r.get(1)?)))
        };
        let a = stat("SELECT count(*), coalesce(max(updated_at),0) FROM art_albums")?;
        let t = stat("SELECT count(*), coalesce(max(updated_at),0) FROM tracks_meta WHERE art IS NOT NULL")?;
        let g = stat("SELECT count(*), coalesce(max(updated_at),0) FROM tracks_meta WHERE album_group IS NOT NULL")?;
        Ok(format!("{}.{}.{}.{}.{}.{}", a.0, a.1, t.0, t.1, g.0, g.1))
    }

    /// Какие картинки ещё нужны (для уборки хранилища).
    pub fn used(&self) -> rusqlite::Result<HashSet<String>> {
        let column = |sql: &str| -> rusqlite::Result<Vec<String>> {
            let mut st = self.c.prepare(sql)?;
            let rows = st.query_map([], |r| r.get::<_, String>(0))?;
            rows.collect()
        };
        let mut out: HashSet<String> = column("SELECT art FROM art_albums WHERE art<>''")?.into_iter().collect();
        out.extend(column("SELECT art FROM tracks_meta WHERE art IS NOT NULL")?);
        Ok(out)
    }

    // ------------------------------------------------------------ запись

    fn tracks_in(&self, folder: &str) -> rusqlite::Result<Vec<String>> {
        let prefix = if folder.is_empty() || folder == "." { String::new() } else { format!("{folder}/") };
        let pattern = format!("{}%", prefix.replace('\\', "\\\\").replace('%', "\\%").replace('_', "\\_"));
        let like: Vec<String> = {
            let mut st =
                self.c.prepare("SELECT rel_path FROM tracks_meta WHERE art IS NOT NULL AND rel_path LIKE ?1 ESCAPE '\\'")?;
            let rows = st.query_map(params![pattern], |r| r.get::<_, String>(0))?;
            rows.collect::<rusqlite::Result<_>>()?
        };
        let mut out = Vec::new();
        for path in like {
            if self.group(&path)? == folder {
                out.push(path);
            }
        }
        for path in self.paths_in_group(folder)? {
            if self.track_row(&path)?.is_some() && !out.contains(&path) {
                out.push(path);
            }
        }
        Ok(out)
    }

    /// Общая обложка на весь альбом: свои картинки треков этой папки убираются.
    pub fn set_album(&self, folder: &str, art: &str) -> rusqlite::Result<()> {
        self.c.execute(
            "INSERT INTO art_albums(folder, art, mode, updated_at) VALUES (?1,?2,'shared',?3) \
             ON CONFLICT(folder) DO UPDATE SET art=excluded.art, mode='shared', updated_at=excluded.updated_at",
            params![folder, art, now()],
        )?;
        for path in self.tracks_in(folder)? {
            self.c.execute("UPDATE tracks_meta SET art=NULL WHERE rel_path=?1", params![path])?;
        }
        Ok(())
    }

    /// Альбом, где у каждого трека своя обложка (используется при переносе).
    pub fn set_per_track(&self, folder: &str, front: &str, tracks: &[(String, String)]) -> rusqlite::Result<()> {
        let stamp = now();
        self.c.execute(
            "INSERT INTO art_albums(folder, art, mode, updated_at) VALUES (?1,?2,'per_track',?3) \
             ON CONFLICT(folder) DO UPDATE SET art=excluded.art, mode='per_track', updated_at=excluded.updated_at",
            params![folder, front, stamp],
        )?;
        for (path, art) in tracks {
            self.c.execute(
                "INSERT INTO tracks_meta(rel_path, art, updated_at) VALUES (?1,?2,?3) \
                 ON CONFLICT(rel_path) DO UPDATE SET art=excluded.art, updated_at=excluded.updated_at",
                params![path, art, stamp],
            )?;
        }
        Ok(())
    }

    /// Картинка трека `path`. `siblings` — остальные треки папки.
    /// При импорте (`explicit = false`) первая картинка альбома становится общей;
    /// при ручной смене обложки одного трека остальные треки её не получают.
    pub fn attach(&self, path: &str, art: &str, siblings: &[String], explicit: bool) -> rusqlite::Result<()> {
        let folder = self.group(path)?;
        let row = self.album(&folder)?;
        let others: Vec<String> = siblings.iter().filter(|s| s.as_str() != path).cloned().collect();

        let Some(row) = row else {
            if others.is_empty() || !explicit {
                return self.set_album(&folder, art);
            }
            // остальные треки без обложки — им её не даём
            return self.set_per_track(&folder, "", &[(path.to_string(), art.to_string())]);
        };

        if row.mode == "shared" {
            if row.art == art {
                self.c.execute("UPDATE tracks_meta SET art=NULL WHERE rel_path=?1", params![path])?;
                return Ok(());
            }
            if others.is_empty() {
                return self.set_album(&folder, art);
            }
            // у альбома была общая обложка, а этот трек другой: теперь у каждого своя
            let mut inherited = Vec::new();
            for sibling in &others {
                if !row.art.is_empty() && self.track_row(sibling)?.is_none() {
                    inherited.push((sibling.clone(), row.art.clone()));
                }
            }
            self.set_per_track(&folder, &row.art, &inherited)?;
        }
        self.c.execute(
            "INSERT INTO tracks_meta(rel_path, art, updated_at) VALUES (?1,?2,?3) \
             ON CONFLICT(rel_path) DO UPDATE SET art=excluded.art, updated_at=excluded.updated_at",
            params![path, art, now()],
        )?;
        let mut all = others;
        all.push(path.to_string());
        self.collapse(&folder, &all)
    }

    /// У всех треков одна и та же картинка — альбом снова с общей обложкой.
    pub fn collapse(&self, folder: &str, tracks: &[String]) -> rusqlite::Result<()> {
        let mut arts = HashSet::new();
        for t in tracks {
            arts.insert(self.resolve(t)?);
        }
        if arts.len() == 1 {
            if let Some(art) = arts.into_iter().next().filter(|a| !a.is_empty()) {
                self.set_album(folder, &art)?;
            }
        }
        Ok(())
    }

    /// Файл трека переехал (правка тегов): его картинка едет за ним.
    /// Переезжает весь альбом: запись альбома копируется в новую папку с первым же треком.
    pub fn moved(&self, old: &str, new: &str) -> rusqlite::Result<()> {
        if old == new {
            return Ok(());
        }
        let stamp = now();
        let had = self.resolve(old)?;
        let (old_folder, new_folder) = (folder_of(old), folder_of(new));
        let src = self.album(&old_folder)?;
        if old_folder != new_folder && self.album(&new_folder)?.is_none() {
            if let Some(src) = src {
                self.c.execute(
                    "INSERT INTO art_albums(folder, art, mode, updated_at) VALUES (?1,?2,?3,?4)",
                    params![new_folder, src.art, src.mode, stamp],
                )?;
            }
        }
        // единая запись трека (метаданные, обложка, группа, дата) переезжает целиком;
        // если по новому пути уже есть строка (например, только дата файла) — сливаем в неё
        let old_row: Option<(Option<String>, Option<String>, Option<String>, Option<f64>, i64, i64)> = self
            .c
            .query_row(
                "SELECT tags, art, album_group, file_time, updated_at, synced_at FROM tracks_meta WHERE rel_path=?1",
                params![old],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?)),
            )
            .optional()?;
        if let Some((tags, art, group, file_time, updated_at, synced_at)) = old_row {
            let _ = self.c.execute("DELETE FROM tracks_meta WHERE rel_path=?1", params![old]);
            self.c.execute(
                "INSERT INTO tracks_meta(rel_path, tags, art, album_group, file_time, updated_at, synced_at) \
                 VALUES (?1,?2,?3,?4,?5,?6,?7) \
                 ON CONFLICT(rel_path) DO UPDATE SET \
                   tags=COALESCE(excluded.tags, tracks_meta.tags), \
                   art=COALESCE(excluded.art, tracks_meta.art), \
                   album_group=COALESCE(excluded.album_group, tracks_meta.album_group), \
                   file_time=COALESCE(excluded.file_time, tracks_meta.file_time), \
                   updated_at=MAX(tracks_meta.updated_at, excluded.updated_at), \
                   synced_at=MIN(tracks_meta.synced_at, excluded.synced_at)",
                params![new, tags, art, group, file_time, updated_at, synced_at],
            )?;
        }
        if !had.is_empty() && self.resolve(new)? != had {
            self.c.execute(
                "INSERT INTO tracks_meta(rel_path, art, updated_at) VALUES (?1,?2,?3) \
                 ON CONFLICT(rel_path) DO UPDATE SET art=excluded.art, updated_at=excluded.updated_at",
                params![new, had, stamp],
            )?;
            self.c.execute(
                "UPDATE art_albums SET mode='per_track', updated_at=?1 WHERE folder=?2",
                params![stamp, new_folder],
            )?;
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn db() -> Connection {
        let c = Connection::open_in_memory().unwrap();
        c.execute_batch(crate::db::SCHEMA).unwrap();
        c
    }

    fn s(v: &[&str]) -> Vec<String> {
        v.iter().map(|x| x.to_string()).collect()
    }

    const T1: &str = "A/B/01.mp3";
    const T2: &str = "A/B/02.mp3";
    const T3: &str = "A/B/03.mp3";

    fn album(r: &Registry, folder: &str) -> Option<(String, String)> {
        r.album(folder).unwrap().map(|a| (a.art, a.mode))
    }

    #[test]
    fn folder_of_matches_pathlib() {
        assert_eq!(folder_of("a/b/c.mp3"), "a/b");
        assert_eq!(folder_of("c.mp3"), ".");
        assert_eq!(folder_of("/c.mp3"), "/");
    }

    #[test]
    fn import_makes_first_picture_shared_and_same_picture_adds_no_rows() {
        let c = db();
        let r = Registry::new(&c);
        let all = s(&[T1, T2, T3]);
        r.attach(T1, "aaaa", &all, false).unwrap();
        r.attach(T2, "aaaa", &all, false).unwrap();
        r.attach(T3, "aaaa", &all, false).unwrap();
        assert_eq!(album(&r, "A/B"), Some(("aaaa".into(), "shared".into())));
        assert_eq!(r.snapshot().unwrap().1.len(), 0);
        assert_eq!(r.resolve(T2).unwrap(), "aaaa");
    }

    #[test]
    fn manual_change_of_one_track_splits_the_album_and_changing_back_collapses_it() {
        let c = db();
        let r = Registry::new(&c);
        let all = s(&[T1, T2, T3]);
        r.attach(T1, "aaaa", &all, false).unwrap();

        r.attach(T1, "bbbb", &all, true).unwrap();
        assert_eq!(album(&r, "A/B"), Some(("aaaa".into(), "per_track".into())));
        assert_eq!(r.resolve(T1).unwrap(), "bbbb");
        assert_eq!(r.resolve(T2).unwrap(), "aaaa");
        assert_eq!(r.resolve(T3).unwrap(), "aaaa");
        assert_eq!(r.snapshot().unwrap().1.len(), 3);

        r.attach(T1, "aaaa", &all, true).unwrap();
        assert_eq!(album(&r, "A/B"), Some(("aaaa".into(), "shared".into())));
        assert_eq!(r.snapshot().unwrap().1.len(), 0);
        assert_eq!(r.resolve(T1).unwrap(), "aaaa");
    }

    #[test]
    fn single_track_album_is_always_shared() {
        let c = db();
        let r = Registry::new(&c);
        r.attach("X/Y/01.mp3", "cccc", &s(&["X/Y/01.mp3"]), true).unwrap();
        assert_eq!(album(&r, "X/Y"), Some(("cccc".into(), "shared".into())));
    }

    #[test]
    fn explicit_picture_on_album_without_record_does_not_leak_to_siblings() {
        let c = db();
        let r = Registry::new(&c);
        r.attach(T1, "bbbb", &s(&[T1, T2]), true).unwrap();
        assert_eq!(album(&r, "A/B"), Some((String::new(), "per_track".into())));
        assert_eq!(r.resolve(T1).unwrap(), "bbbb");
        assert_eq!(r.resolve(T2).unwrap(), "");
    }

    #[test]
    fn moved_to_new_folder_copies_album_and_keeps_own_picture() {
        let c = db();
        let r = Registry::new(&c);
        let all = s(&[T1, T2]);
        r.attach(T1, "aaaa", &all, false).unwrap();

        // та же картинка: у новой папки появляется своя запись альбома, строк треков нет
        r.moved(T1, "A/C/01.mp3").unwrap();
        assert_eq!(album(&r, "A/C"), Some(("aaaa".into(), "shared".into())));
        assert_eq!(r.resolve("A/C/01.mp3").unwrap(), "aaaa");

        // у трека была своя картинка: она едет за ним, альбом новой папки становится per_track
        r.attach(T2, "bbbb", &all, true).unwrap();
        r.moved(T2, "A/D/02.mp3").unwrap();
        assert_eq!(r.resolve("A/D/02.mp3").unwrap(), "bbbb");
        assert_eq!(album(&r, "A/D").unwrap().1, "per_track");
        assert_eq!(r.track_row(T2).unwrap(), None);

        // на месте ничего не происходит
        r.moved("A/D/02.mp3", "A/D/02.mp3").unwrap();
    }

    #[test]
    fn tracks_in_escapes_like_wildcards() {
        let c = db();
        let r = Registry::new(&c);
        for p in ["A_B/01.mp3", "AxB/02.mp3", "A%B/03.mp3"] {
            c.execute("INSERT INTO tracks_meta(rel_path, art, updated_at) VALUES (?1,'z',0)", params![p]).unwrap();
        }
        r.set_album("A_B", "new").unwrap();
        let left: Vec<String> = {
            let mut v: Vec<String> = r.snapshot().unwrap().1.into_keys().collect();
            v.sort();
            v
        };
        assert_eq!(left, vec!["A%B/03.mp3".to_string(), "AxB/02.mp3".to_string()]);
    }

    #[test]
    fn explicit_groups_override_folder_and_version_changes() {
        let c = db();
        let r = Registry::new(&c);
        let v0 = r.version().unwrap();
        assert_eq!(v0, "0.0.0.0.0.0");
        r.set_group("Disc2/01.mp3", "A/B").unwrap();
        assert_eq!(r.group("Disc2/01.mp3").unwrap(), "A/B");
        assert_eq!(r.group("Disc1/01.mp3").unwrap(), "Disc1");
        assert!(r.has_group("Disc2/01.mp3").unwrap());
        r.set_album("A/B", "aaaa").unwrap();
        assert_eq!(r.resolve("Disc2/01.mp3").unwrap(), "aaaa");
        assert_ne!(r.version().unwrap(), v0);
        assert_eq!(r.used().unwrap(), HashSet::from(["aaaa".to_string()]));
        assert_eq!(r.groups().unwrap().len(), 1);
    }
}

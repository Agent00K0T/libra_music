//! Чтение и запись тегов (порт `tags.py`, MIT): поля совпадают с тем, что отдаёт Python-сервер.
//! Запись повторяет адаптер `server/lofty_adapter` (MIT): для Vorbis/Opus/FLAC сохраняется
//! конкретный тег, иначе — общий механизм Lofty.

use std::path::Path;

use lofty::{
    config::WriteOptions,
    file::{AudioFile, FileType, TaggedFileExt},
    ogg::tag::VorbisComments,
    picture::{MimeType, Picture, PictureType},
    probe::Probe,
    tag::{ItemKey, ItemValue, Tag, TagExt, TagItem},
};
use serde_json::{json, Map, Value};

use crate::error::{ApiError, ApiResult};

/// Поля, которые клиент вправе менять через `PATCH /api/tracks/{id}/tags`.
pub const EDITABLE: [&str; 9] = [
    "title", "artists", "album", "album_artist", "album_artists", "track", "disc", "year", "genre",
];

#[derive(Debug, Clone, Default)]
pub struct Tags {
    pub title: String,
    pub artists: Vec<String>,
    pub album: String,
    pub album_artist: String,
    pub album_artists: Vec<String>,
    pub track: u32,
    pub disc: u32,
    pub year: u32,
    pub genre: String,
    pub has_cover: bool,
    pub duration_ms: u64,
}

impl Tags {
    pub fn from_dict(value: &Value) -> Tags {
        let text = |key: &str| value.get(key).and_then(Value::as_str).unwrap_or("").to_owned();
        let list = |key: &str| -> Vec<String> {
            value
                .get(key)
                .and_then(Value::as_array)
                .map(|items| items.iter().filter_map(Value::as_str).map(str::to_owned).collect())
                .unwrap_or_default()
        };
        let number = |key: &str| value.get(key).and_then(Value::as_u64).unwrap_or(0);
        Tags {
            title: text("title"),
            artists: list("artists"),
            album: text("album"),
            album_artist: text("album_artist"),
            album_artists: list("album_artists"),
            track: number("track") as u32,
            disc: number("disc") as u32,
            year: number("year") as u32,
            genre: text("genre"),
            has_cover: value.get("has_cover").and_then(Value::as_bool).unwrap_or(false),
            duration_ms: number("duration_ms"),
        }
    }

    pub fn to_dict(&self) -> Value {
        json!({
            "title": self.title,
            "artists": self.artists,
            "album": self.album,
            "album_artist": self.album_artist,
            "album_artists": self.album_artists,
            "track": self.track,
            "disc": self.disc,
            "year": self.year,
            "genre": self.genre,
            "has_cover": self.has_cover,
            "duration_ms": self.duration_ms,
        })
    }
}

fn bad(e: impl std::fmt::Display) -> ApiError {
    ApiError::BadRequest(e.to_string())
}

fn open_tag(path: &Path) -> ApiResult<(lofty::file::TaggedFile, Option<Tag>)> {
    let file = Probe::open(path)
        .map_err(bad)?
        .guess_file_type()
        .map_err(bad)?
        .read()
        .map_err(bad)?;
    let tag = file.primary_tag().or_else(|| file.first_tag()).cloned();
    Ok((file, tag))
}

/// `int(strergen)`: первые 4 знака части до «/», только цифры (как `_number` в Python).
fn number_of(value: &str) -> u32 {
    value
        .split('/')
        .next()
        .unwrap_or("")
        .chars()
        .take(4)
        .filter(|c| c.is_ascii_digit())
        .collect::<String>()
        .parse()
        .unwrap_or(0)
}

pub fn read_tags(path: &Path) -> ApiResult<Tags> {
    let (file, tag) = open_tag(path)?;
    let values = |key: ItemKey| -> Vec<String> {
        tag.as_ref()
            .map(|t| t.get_strings(key).map(str::to_owned).collect())
            .unwrap_or_default()
    };
    let first = |key: ItemKey| values(key).into_iter().next().unwrap_or_default().trim().to_owned();
    let number = |key: ItemKey, total: Option<ItemKey>| -> u32 {
        let mut value = first(key);
        if value.is_empty() {
            // Битые ID3 вида «40/» Lofty относит к общему числу.
            if let Some(total) = total {
                let t = first(total);
                if t.ends_with('/') {
                    value = t.trim_end_matches('/').to_owned();
                }
            }
        }
        number_of(&value)
    };
    let mut artists = values(ItemKey::TrackArtists);
    if artists.is_empty() {
        artists = values(ItemKey::TrackArtist);
    }
    Ok(Tags {
        title: first(ItemKey::TrackTitle),
        artists,
        album: first(ItemKey::AlbumTitle),
        album_artist: first(ItemKey::AlbumArtist),
        album_artists: values(ItemKey::AlbumArtists),
        track: number(ItemKey::TrackNumber, Some(ItemKey::TrackTotal)),
        disc: number(ItemKey::DiscNumber, Some(ItemKey::DiscTotal)),
        year: number_of(&first(ItemKey::RecordingDate)),
        genre: first(ItemKey::Genre),
        has_cover: tag.as_ref().is_some_and(|t| !t.pictures().is_empty()),
        duration_ms: file.properties().duration().as_millis() as u64,
    })
}

/// Значение JSON в строку как Python `str(value)` для скаляров, которые шлёт клиент.
pub fn scalar_string(value: &Value) -> String {
    match value {
        Value::String(s) => s.clone(),
        Value::Null => String::new(),
        Value::Bool(b) => b.to_string(),
        Value::Number(n) => n.to_string(),
        other => other.to_string(),
    }
}

/// Пусто ли значение для записи: Python убирает поле при `""`, `0` и `None`.
fn is_empty_scalar(value: &Value) -> bool {
    match value {
        Value::Null => true,
        Value::String(s) => s.is_empty(),
        Value::Number(n) => n.as_f64().is_some_and(|f| f == 0.0),
        Value::Bool(b) => !b,
        _ => false,
    }
}

/// Список имён из JSON: только строки, обрезанные и непустые (как в Python).
fn name_list(value: &Value) -> Vec<String> {
    match value {
        Value::Array(items) => items
            .iter()
            .filter_map(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_owned)
            .collect(),
        _ => Vec::new(),
    }
}

fn key_of(name: &str) -> ApiResult<ItemKey> {
    Ok(match name {
        "title" => ItemKey::TrackTitle,
        "artists" => ItemKey::TrackArtists,
        "artist" => ItemKey::TrackArtist,
        "album" => ItemKey::AlbumTitle,
        "album_artist" => ItemKey::AlbumArtist,
        "album_artists" => ItemKey::AlbumArtists,
        "track" => ItemKey::TrackNumber,
        "disc" => ItemKey::DiscNumber,
        "year" => ItemKey::RecordingDate,
        "genre" => ItemKey::Genre,
        "compilation" => ItemKey::FlagCompilation,
        _ => return Err(bad(format!("unknown field: {name}"))),
    })
}

/// Запись полей в файл без смены обложки (порт `update` из адаптера Lofty).
fn update_fields(path: &Path, values: &[(ItemKey, Vec<String>)]) -> ApiResult<()> {
    let mut file = Probe::open(path)
        .map_err(bad)?
        .guess_file_type()
        .map_err(bad)?
        .read()
        .map_err(bad)?;
    if file.primary_tag().is_none() {
        file.insert_tag(Tag::new(file.primary_tag_type()));
    }
    let tag = file.primary_tag_mut().ok_or_else(|| bad("no writable tag"))?;
    for (key, vals) in values {
        tag.remove_key(*key);
        for value in vals {
            if !tag.push(TagItem::new(*key, ItemValue::Text(value.clone()))) {
                return Err(bad("unsupported field"));
            }
        }
    }
    if matches!(file.file_type(), FileType::Flac | FileType::Opus | FileType::Vorbis) {
        let tag = file.primary_tag().ok_or_else(|| bad("no tag"))?.clone();
        let concrete: VorbisComments = tag.into();
        concrete.save_to_path(path, WriteOptions::default()).map_err(bad)?;
    } else {
        file.save_to_path(path, WriteOptions::default()).map_err(bad)?;
    }
    Ok(())
}

/// План записи полей (порт `write_tags`): неизвестные поля — ошибка, пустое значение убирает поле.
fn plan_changes(changes: &Map<String, Value>) -> ApiResult<Vec<(ItemKey, Vec<String>)>> {
    let unknown: Vec<&str> = changes
        .keys()
        .map(String::as_str)
        .filter(|k| !EDITABLE.contains(k))
        .collect();
    if !unknown.is_empty() {
        let mut unknown = unknown;
        unknown.sort_unstable();
        return Err(bad(format!("неизвестные поля: {}", unknown.join(", "))));
    }

    let mut values: Vec<(ItemKey, Vec<String>)> = Vec::new();
    for (key, value) in changes {
        if key == "artists" || key == "album_artists" {
            let names = name_list(value);
            if key == "artists" {
                let joined = if names.is_empty() { Vec::new() } else { vec![names.join(", ")] };
                values.push((ItemKey::TrackArtist, joined));
            }
            values.push((key_of(key)?, if names.len() > 1 { names } else { Vec::new() }));
        } else {
            let vals = if is_empty_scalar(value) { Vec::new() } else { vec![scalar_string(value)] };
            values.push((key_of(key)?, vals));
        }
    }
    if let Some(album_artist) = changes.get("album_artist") {
        let text = scalar_string(album_artist);
        let folded = text.trim().to_lowercase();
        if !text.trim().is_empty() && folded != "various artists" && folded != "разные артисты" {
            values.push((ItemKey::FlagCompilation, Vec::new()));
        }
    }
    Ok(values)
}

/// Применить изменения (порт `write_tags`): неизвестные поля — ошибка, пустое значение убирает поле.
pub fn write_tags(path: &Path, changes: &Map<String, Value>) -> ApiResult<Tags> {
    let values = plan_changes(changes)?;
    update_fields(path, &values)?;
    read_tags(path)
}

/// Применить те же изменения только к структуре в памяти (для внешнего хранилища метаданных):
/// результат совпадает с тем, что вернул бы `write_tags` + чтение файла.
pub fn apply_changes(tags: &mut Tags, changes: &Map<String, Value>) -> ApiResult<()> {
    let values = plan_changes(changes)?;
    let mut pending_artist: Vec<String> = Vec::new();
    for (key, vals) in values {
        let first = vals.first().cloned().unwrap_or_default();
        match key {
            ItemKey::TrackTitle => tags.title = first.trim().to_owned(),
            ItemKey::TrackArtist => pending_artist = vals,
            ItemKey::TrackArtists => {
                tags.artists = if vals.is_empty() { std::mem::take(&mut pending_artist) } else { vals };
            }
            ItemKey::AlbumTitle => tags.album = first.trim().to_owned(),
            ItemKey::AlbumArtist => tags.album_artist = first.trim().to_owned(),
            ItemKey::AlbumArtists => tags.album_artists = vals,
            ItemKey::TrackNumber => tags.track = number_of(&first),
            ItemKey::DiscNumber => tags.disc = number_of(&first),
            ItemKey::RecordingDate => tags.year = number_of(&first),
            ItemKey::Genre => tags.genre = first.trim().to_owned(),
            _ => {}
        }
    }
    Ok(())
}

/// Расширение по настоящему формату файла (порт `real_ext`): `.mp3`, внутри которого AAC, станет `.m4a`.
pub fn real_ext(path: &Path) -> ApiResult<String> {
    let file = Probe::open(path).map_err(bad)?.guess_file_type().map_err(bad)?;
    Ok(match file.file_type() {
        Some(FileType::Mp4) => ".m4a".to_string(),
        Some(FileType::Opus) => ".opus".to_string(),
        Some(FileType::Vorbis) => ".ogg".to_string(),
        Some(FileType::Flac) => ".flac".to_string(),
        _ => path
            .extension()
            .map(|e| format!(".{}", e.to_string_lossy().to_lowercase()))
            .unwrap_or_default(),
    })
}

/// Встроенная обложка файла: фронтальная, иначе первая с данными (порт `read_embedded_cover`).
pub fn read_embedded_cover(path: &Path) -> ApiResult<Option<(Vec<u8>, String)>> {
    let (_, tag) = open_tag(path)?;
    let Some(tag) = tag else { return Ok(None) };
    let pictures = tag.pictures();
    let chosen = pictures
        .iter()
        .find(|p| p.pic_type() == PictureType::CoverFront && !p.data().is_empty())
        .or_else(|| pictures.iter().find(|p| !p.data().is_empty()));
    Ok(chosen.map(|p| {
        (
            p.data().to_vec(),
            p.mime_type().map_or("image/jpeg", |m| m.as_str()).to_string(),
        )
    }))
}

/// Убрать все обложки из файла; было ли что убирать (порт `strip_covers`).
pub fn strip_covers(path: &Path) -> ApiResult<bool> {
    let mut file = Probe::open(path)
        .map_err(bad)?
        .guess_file_type()
        .map_err(bad)?
        .read()
        .map_err(bad)?;
    let has = file.primary_tag().or_else(|| file.first_tag()).is_some_and(|t| !t.pictures().is_empty());
    // у Vorbis/Opus/FLAC записи COVERART лежат в комментариях — их убирает сохранение через конкретный тег
    if matches!(file.file_type(), FileType::Flac | FileType::Opus | FileType::Vorbis) {
        if file.primary_tag().is_none() {
            file.insert_tag(Tag::new(file.primary_tag_type()));
        }
        let tag = file.primary_tag_mut().ok_or_else(|| bad("no writable tag"))?;
        while !tag.pictures().is_empty() {
            tag.remove_picture(0);
        }
        let tag = file.primary_tag().ok_or_else(|| bad("no tag"))?.clone();
        let mut concrete: VorbisComments = tag.into();
        concrete.remove("COVERART").count();
        concrete.remove("COVERARTMIME").count();
        concrete.save_to_path(path, WriteOptions::default()).map_err(bad)?;
    } else {
        if file.primary_tag().is_none() {
            file.insert_tag(Tag::new(file.primary_tag_type()));
        }
        let tag = file.primary_tag_mut().ok_or_else(|| bad("no writable tag"))?;
        while !tag.pictures().is_empty() {
            tag.remove_picture(0);
        }
        file.save_to_path(path, WriteOptions::default()).map_err(bad)?;
    }
    Ok(has)
}

/// Записать одну фронтальную обложку в файл (порт `write_cover`).
pub fn write_cover(path: &Path, data: &[u8], mime: &str) -> ApiResult<()> {
    let mut file = Probe::open(path)
        .map_err(bad)?
        .guess_file_type()
        .map_err(bad)?
        .read()
        .map_err(bad)?;
    if file.primary_tag().is_none() {
        file.insert_tag(Tag::new(file.primary_tag_type()));
    }
    let tag = file.primary_tag_mut().ok_or_else(|| bad("no writable tag"))?;
    while !tag.pictures().is_empty() {
        tag.remove_picture(0);
    }
    tag.push_picture(
        Picture::unchecked(data.to_vec())
            .pic_type(PictureType::CoverFront)
            .mime_type(MimeType::from_str(mime))
            .build(),
    );
    if matches!(file.file_type(), FileType::Flac | FileType::Opus | FileType::Vorbis) {
        let tag = file.primary_tag().ok_or_else(|| bad("no tag"))?.clone();
        let concrete: VorbisComments = tag.into();
        concrete.save_to_path(path, WriteOptions::default()).map_err(bad)?;
    } else {
        file.save_to_path(path, WriteOptions::default()).map_err(bad)?;
    }
    Ok(())
}

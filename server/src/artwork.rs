//! Чтение реестра обложек из общей базы. Логика соответствует `libra_core/artwork.py` (MIT).
use image::ImageDecoder;
use rusqlite::{params, Connection, OptionalExtension};
use std::{io::Cursor, path::Path};

#[derive(Debug, PartialEq, Eq)]
pub struct TrackArtwork {
    pub art: String,
    pub managed: bool,
}

/// `None` означает отсутствие записи в реестре, `Some("")` — известное отсутствие обложки.
pub fn legacy_art(conn: &Connection, path: &str, album: bool) -> rusqlite::Result<Option<String>> {
    let group: Option<String> = conn
        .query_row(
            "SELECT album_group FROM tracks_meta WHERE rel_path=? AND album_group IS NOT NULL",
            [path],
            |r| r.get(0),
        )
        .optional()?;
    let folder = group.unwrap_or_else(|| match path.rsplit_once('/') {
        Some((p, _)) => p.to_owned(),
        None => ".".into(),
    });
    let album_art: Option<String> = conn
        .query_row(
            "SELECT art FROM art_albums WHERE folder=?",
            [&folder],
            |r| r.get(0),
        )
        .optional()?;
    let track_art: Option<String> = conn
        .query_row("SELECT art FROM tracks_meta WHERE rel_path=? AND art IS NOT NULL", [path], |r| {
            r.get(0)
        })
        .optional()?;
    if album {
        Ok(match album_art {
            None => track_art,
            Some(art) if !art.is_empty() => Some(art),
            Some(art) => Some(track_art.unwrap_or(art)),
        })
    } else {
        let art = track_art.unwrap_or_else(|| album_art.clone().unwrap_or_default());
        if !art.is_empty() {
            Ok(Some(art))
        } else if album_art.is_some() {
            Ok(Some(String::new()))
        } else {
            Ok(None)
        }
    }
}

/// Пустая индивидуальная обложка намеренно перекрывает обложку альбома.
pub fn resolve_track(conn: &Connection, path: &str) -> rusqlite::Result<TrackArtwork> {
    let group: Option<String> = conn
        .query_row(
            "SELECT album_group FROM tracks_meta WHERE rel_path=? AND album_group IS NOT NULL",
            [path],
            |r| r.get(0),
        )
        .optional()?;
    let managed = group.is_some();
    let folder = group.unwrap_or_else(|| match path.rsplit_once('/') {
        Some((p, _)) => p.to_owned(),
        None => ".".into(),
    });
    let own: Option<String> = conn
        .query_row("SELECT art FROM tracks_meta WHERE rel_path=? AND art IS NOT NULL", [path], |r| {
            r.get(0)
        })
        .optional()?;
    let art = match own {
        Some(art) => art,
        None => conn
            .query_row(
                "SELECT art FROM art_albums WHERE folder=?",
                params![folder],
                |r| r.get(0),
            )
            .optional()?
            .unwrap_or_default(),
    };
    Ok(TrackArtwork { art, managed })
}

pub fn is_art_id(art: &str) -> bool {
    art.len() == 32
        && art
            .bytes()
            .all(|c| c.is_ascii_digit() || (b'a'..=b'f').contains(&c))
}

/// Подготовить JPEG или PNG для вшивания в копию трека; готовые варианты переиспользуются.
pub fn embed(
    root: &Path,
    art: &str,
) -> Result<Option<(Vec<u8>, &'static str)>, Box<dyn std::error::Error + Send + Sync>> {
    if !is_art_id(art) {
        return Ok(None);
    }
    let dir = root.join(&art[..2]).join(art);
    if !dir.is_dir() {
        return Ok(None);
    }
    let mut original = None;
    for entry in std::fs::read_dir(&dir)? {
        let entry = entry?;
        if entry.file_name().to_string_lossy().starts_with("original.") {
            original = Some(entry.path());
            break;
        }
    }
    let Some(original) = original else {
        return Ok(None);
    };
    for (name, mime) in [("embed.jpg", "image/jpeg"), ("embed.png", "image/png")] {
        let path = dir.join(name);
        if path.exists() {
            return Ok(Some((std::fs::read(path)?, mime)));
        }
    }
    let reader = image::ImageReader::open(&original)?.with_guessed_format()?;
    let mut decoder = reader.into_decoder()?;
    let orientation = decoder.orientation()?;
    let mut image = image::DynamicImage::from_decoder(decoder)?;
    image.apply_orientation(orientation);
    let alpha = image.color().has_alpha();
    let (data, name, mime) = if !alpha
        && original.extension().is_some_and(|e| e == "jpg")
        && image.width().max(image.height()) <= 1500
    {
        (std::fs::read(&original)?, "embed.jpg", "image/jpeg")
    } else {
        let image = if image.width().max(image.height()) > 1500 {
            image.resize(1500, 1500, image::imageops::FilterType::Lanczos3)
        } else {
            image
        };
        let mut bytes = Cursor::new(Vec::new());
        if alpha {
            image::DynamicImage::ImageRgba8(image.to_rgba8())
                .write_to(&mut bytes, image::ImageFormat::Png)?;
            (bytes.into_inner(), "embed.png", "image/png")
        } else {
            let rgb = image.to_rgb8();
            image::codecs::jpeg::JpegEncoder::new_with_quality(&mut bytes, 92)
                .encode_image(&rgb)?;
            (bytes.into_inner(), "embed.jpg", "image/jpeg")
        }
    };
    use std::io::Write;
    let mut temp = tempfile::NamedTempFile::new_in(&dir)?;
    temp.write_all(&data)?;
    temp.persist(dir.join(name)).map_err(|e| e.error)?;
    Ok(Some((data, mime)))
}

/// Вернуть подготовленную ступень обложки либо оригинал, если он меньше нужного размера.
pub fn image_file(
    root: &Path,
    art: &str,
    size: u32,
) -> Result<Option<(std::path::PathBuf, &'static str)>, Box<dyn std::error::Error + Send + Sync>> {
    if !is_art_id(art) {
        return Ok(None);
    }
    let dir = root.join(&art[..2]).join(art);
    if !dir.is_dir() {
        return Ok(None);
    }
    let original = std::fs::read_dir(&dir)?
        .filter_map(Result::ok)
        .map(|e| e.path())
        .find(|p| {
            p.file_name()
                .is_some_and(|s| s.to_string_lossy().starts_with("original."))
        });
    let Some(original) = original else {
        return Ok(None);
    };
    let step = [96u32, 192, 320, 512, 768, 1024, 1536, 2048]
        .into_iter()
        .find(|s| *s >= size)
        .unwrap_or(2048);
    let ready = dir.join(format!("{step}.webp"));
    if ready.exists() {
        return Ok(Some((ready, "image/webp")));
    }
    let mime = match original.extension().and_then(|e| e.to_str()).unwrap_or("") {
        "jpg" => "image/jpeg",
        "png" => "image/png",
        "webp" => "image/webp",
        "gif" => "image/gif",
        "bmp" => "image/bmp",
        "tif" => "image/tiff",
        _ => "application/octet-stream",
    };
    let small = dir.join("small");
    if let Ok(value) = std::fs::read_to_string(&small) {
        if value.parse::<u32>().unwrap_or(0) < step {
            return Ok(Some((original, mime)));
        }
    }
    let image = (|| -> Result<image::DynamicImage, Box<dyn std::error::Error + Send + Sync>> {
        let reader = image::ImageReader::open(&original)?.with_guessed_format()?;
        let mut decoder = reader.into_decoder()?;
        let orientation = decoder.orientation()?;
        let mut image = image::DynamicImage::from_decoder(decoder)?;
        image.apply_orientation(orientation);
        Ok(image)
    })();
    let Ok(image) = image else {
        return Ok(Some((original, mime)));
    };
    if image.width().max(image.height()) <= step {
        use std::io::Write;
        let mut temp = tempfile::NamedTempFile::new_in(&dir)?;
        write!(temp, "{}", image.width().max(image.height()))?;
        temp.persist(small).map_err(|e| e.error)?;
        return Ok(Some((original, mime)));
    }
    let image = image.resize(step, step, image::imageops::FilterType::Lanczos3);
    let mut temp = tempfile::NamedTempFile::new_in(&dir)?;
    image.write_to(&mut temp, image::ImageFormat::WebP)?;
    temp.persist(&ready).map_err(|e| e.error)?;
    Ok(Some((ready, "image/webp")))
}

pub fn cover_cache_dir(root: &Path, id: &str) -> std::path::PathBuf {
    let safe: String = id
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || c == '_' || c == '-' {
                c
            } else {
                '_'
            }
        })
        .collect();
    root.join(safe)
}

/// Старые идентификаторы Navidrome хранят оригинал и уменьшенные варианты отдельно.
pub fn nav_cover_file(
    root: &Path,
    id: &str,
    size: u32,
    original_data: Option<Vec<u8>>,
) -> Result<(std::path::PathBuf, &'static str), Box<dyn std::error::Error + Send + Sync>> {
    let dir = cover_cache_dir(root, id);
    let step = [96u32, 192, 320, 512, 768, 1024, 1536]
        .into_iter()
        .find(|s| *s >= size)
        .unwrap_or(1536);
    let ready = dir.join(format!("{step}.webp"));
    if ready.exists() {
        return Ok((ready, "image/webp"));
    }
    std::fs::create_dir_all(&dir)?;
    let original = dir.join("original");
    if !original.exists() {
        use std::io::Write;
        let data = original_data.ok_or("оригинал обложки недоступен")?;
        let mut temp = tempfile::NamedTempFile::new_in(&dir)?;
        temp.write_all(&data)?;
        temp.persist(&original).map_err(|e| e.error)?;
    }
    let reader = match image::ImageReader::open(&original).and_then(|r| r.with_guessed_format()) {
        Ok(reader) => reader,
        Err(_) => return Ok((original, "application/octet-stream")),
    };
    let format = reader.format();
    let mut decoder = match reader.into_decoder() {
        Ok(decoder) => decoder,
        Err(_) => return Ok((original, "application/octet-stream")),
    };
    let orientation = decoder
        .orientation()
        .unwrap_or(image::metadata::Orientation::NoTransforms);
    let mut image = match image::DynamicImage::from_decoder(decoder) {
        Ok(image) => image,
        Err(_) => return Ok((original, "application/octet-stream")),
    };
    let mime = match format {
        Some(image::ImageFormat::Jpeg) => "image/jpeg",
        Some(image::ImageFormat::Png) => "image/png",
        Some(image::ImageFormat::WebP) => "image/webp",
        Some(image::ImageFormat::Gif) => "image/gif",
        _ => "application/octet-stream",
    };
    if image.width().max(image.height()) <= step {
        return Ok((original, mime));
    }
    image.apply_orientation(orientation);
    let image = image.resize(step, step, image::imageops::FilterType::Lanczos3);
    let mut temp = tempfile::NamedTempFile::new_in(&dir)?;
    image.write_to(&mut temp, image::ImageFormat::WebP)?;
    temp.persist(&ready).map_err(|e| e.error)?;
    Ok((ready, "image/webp"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resolves_own_and_shared_covers_and_empty_overrides() {
        let c = Connection::open_in_memory().unwrap();
        c.execute_batch(crate::db::SCHEMA).unwrap();
        c.execute(
            "INSERT INTO art_albums VALUES ('album', 'shared', 'shared', 0)",
            [],
        )
        .unwrap();
        assert_eq!(
            resolve_track(&c, "album/a.mp3").unwrap(),
            TrackArtwork {
                art: "shared".into(),
                managed: false
            }
        );
        c.execute("INSERT INTO tracks_meta(rel_path, art) VALUES ('album/a.mp3', '')", [])
            .unwrap();
        assert_eq!(resolve_track(&c, "album/a.mp3").unwrap().art, "");
        c.execute("INSERT INTO tracks_meta(rel_path, album_group) VALUES ('x.mp3','album')", [])
            .unwrap();
        assert_eq!(
            resolve_track(&c, "x.mp3").unwrap(),
            TrackArtwork {
                art: "shared".into(),
                managed: true
            }
        );
        assert!(is_art_id("0123456789abcdef0123456789abcdef"));
        assert!(!is_art_id("0123456789ABCDEF0123456789abcdef"));
    }

    #[test]
    fn prepares_transparent_cover_and_reuses_cached_image() {
        let tmp = tempfile::tempdir().unwrap();
        let art = "0123456789abcdef0123456789abcdef";
        let dir = tmp.path().join("01").join(art);
        std::fs::create_dir_all(&dir).unwrap();
        let image = image::RgbaImage::from_pixel(8, 8, image::Rgba([1, 2, 3, 100]));
        image.save(dir.join("original.png")).unwrap();
        let (bytes, mime) = embed(tmp.path(), art).unwrap().unwrap();
        assert_eq!(mime, "image/png");
        let decoded = image::load_from_memory(&bytes).unwrap();
        assert!(decoded.color().has_alpha());
        assert_eq!((decoded.width(), decoded.height()), (8, 8));
        assert_eq!(embed(tmp.path(), art).unwrap().unwrap().0, bytes);
        assert!(embed(tmp.path(), "../../etc/passwd").unwrap().is_none());
    }
}

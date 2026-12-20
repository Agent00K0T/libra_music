//! Запись в хранилище обложек (порт `ArtStore.put` из artwork.py, MIT). Чтение и раздача — в `artwork.rs`.
//!
//! Картинка лежит один раз под отпечатком содержимого: `<root>/<2 знака>/<отпечаток>/original.<ext>`.
//! Раскладка общая с Python-сервером: уже сохранённые картинки не дублируются.

use std::{io::{Cursor, Write}, path::Path};

use sha2::{Digest, Sha256};

use crate::{
    artwork,
    error::{ApiError, ApiResult},
};

/// Ступени лесенки: те же, что отдаёт `artwork::image_file`.
pub const SIZES: [u32; 8] = [96, 192, 320, 512, 768, 1024, 1536, 2048];

fn internal(e: impl std::fmt::Display) -> ApiError {
    ApiError::Internal(format!("обложка: {e}"))
}

/// Сохранить картинку, вернуть отпечаток (первые 32 знака sha256). Уже сохранённая второй раз не пишется.
/// С `ladder` сразу готовятся все размеры и картинка для вшивания: клиент не ждёт при первом показе.
/// Блокирующая (с `ladder` — тяжёлая): вызывай из `spawn_blocking`.
pub fn put(root: &Path, data: &[u8], ladder: bool) -> ApiResult<String> {
    let not_image = || ApiError::BadRequest("это не картинка".into());
    let reader = image::ImageReader::new(Cursor::new(data))
        .with_guessed_format()
        .map_err(|_| not_image())?;
    let format = reader.format().ok_or_else(not_image)?;
    reader.into_dimensions().map_err(|_| not_image())?;
    let ext = match format {
        image::ImageFormat::Jpeg => "jpg",
        image::ImageFormat::Png => "png",
        image::ImageFormat::WebP => "webp",
        image::ImageFormat::Gif => "gif",
        image::ImageFormat::Bmp => "bmp",
        image::ImageFormat::Tiff => "tif",
        _ => return Err(ApiError::BadRequest("неподдерживаемый формат картинки".into())),
    };

    let art: String = Sha256::digest(data).iter().take(16).map(|b| format!("{b:02x}")).collect();
    let dir = root.join(&art[..2]).join(&art);
    let has_original = std::fs::read_dir(&dir).ok().is_some_and(|mut entries| {
        entries.any(|e| e.is_ok_and(|e| e.file_name().to_string_lossy().starts_with("original.")))
    });
    if !has_original {
        std::fs::create_dir_all(&dir).map_err(internal)?;
        let mut temp = tempfile::NamedTempFile::new_in(&dir).map_err(internal)?;
        temp.write_all(data).map_err(internal)?;
        temp.persist(dir.join(format!("original.{ext}"))).map_err(|e| internal(e.error))?;
    }
    if ladder {
        for size in SIZES {
            artwork::image_file(root, &art, size).map_err(internal)?;
        }
        artwork::embed(root, &art).map_err(internal)?;
    }
    Ok(art)
}

fn safe_name(key: &str) -> String {
    key.chars()
        .map(|c| if c.is_ascii_alphanumeric() || c == '_' || c == '-' { c } else { '_' })
        .collect()
}

/// Удалить кэш обложек Navidrome с таким префиксом id: после смены обложки они устарели.
/// Как и в Python, удаляется всё, что начинается с префикса (`mf-1` заденет и `mf-10`).
pub fn forget_covers(cache_root: &Path, prefix: &str) {
    let prefix = safe_name(prefix);
    let Ok(entries) = std::fs::read_dir(cache_root) else {
        return;
    };
    for entry in entries.flatten() {
        if entry.file_name().to_string_lossy().starts_with(&prefix) {
            let _ = std::fs::remove_dir_all(entry.path());
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::{DynamicImage, ImageFormat, Rgb, RgbImage};

    fn png(w: u32, h: u32) -> Vec<u8> {
        let img = DynamicImage::ImageRgb8(RgbImage::from_fn(w, h, |x, y| Rgb([(x % 256) as u8, (y % 256) as u8, 77])));
        let mut out = Vec::new();
        img.write_to(&mut Cursor::new(&mut out), ImageFormat::Png).unwrap();
        out
    }

    #[test]
    fn put_names_the_file_by_sha256_and_deduplicates() {
        let tmp = tempfile::tempdir().unwrap();
        let bytes = png(300, 200);
        let art = put(tmp.path(), &bytes, false).unwrap();
        let want: String = Sha256::digest(&bytes).iter().take(16).map(|b| format!("{b:02x}")).collect();
        assert_eq!(art, want);
        assert!(artwork::is_art_id(&art));
        let dir = tmp.path().join(&art[..2]).join(&art);
        assert!(dir.join("original.png").is_file());
        assert_eq!(put(tmp.path(), &bytes, false).unwrap(), art);
        assert_eq!(std::fs::read_dir(&dir).unwrap().count(), 1);
    }

    #[test]
    fn put_rejects_garbage() {
        let tmp = tempfile::tempdir().unwrap();
        assert!(matches!(put(tmp.path(), b"definitely not an image", false), Err(ApiError::BadRequest(m)) if m == "это не картинка"));
    }

    #[test]
    fn ladder_prepares_sizes_and_embed_image() {
        let tmp = tempfile::tempdir().unwrap();
        let art = put(tmp.path(), &png(700, 700), true).unwrap();
        let dir = tmp.path().join(&art[..2]).join(&art);
        for step in [96, 192, 320, 512] {
            assert!(dir.join(format!("{step}.webp")).is_file(), "{step}");
        }
        assert!(dir.join("embed.jpg").is_file());
    }

    #[test]
    fn forget_removes_by_prefix() {
        let tmp = tempfile::tempdir().unwrap();
        for key in ["mf-1", "mf-10", "mf-2", "al-1"] {
            std::fs::create_dir_all(tmp.path().join(key)).unwrap();
        }
        forget_covers(tmp.path(), "mf-1");
        assert!(!tmp.path().join("mf-1").exists() && !tmp.path().join("mf-10").exists());
        assert!(tmp.path().join("mf-2").exists() && tmp.path().join("al-1").exists());
    }
}

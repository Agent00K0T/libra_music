//! Импорт файлов в библиотеку: разделение исполнителей, переезд по тегам,
//! исправление расширения, общий исполнитель сборника, докачка без дублей и ID-хранилище.

use std::path::{Path, PathBuf};

use libra_server::{
    artists::Splitter,
    db::Db,
    import::{ImportCtx, ImportError},
    tags,
};
use lofty::{
    file::{AudioFile, TaggedFileExt},
    probe::Probe,
    tag::{ItemKey, ItemValue, TagItem},
};

struct Places {
    db: Db,
    root: PathBuf,
    upload: PathBuf,
    artwork: PathBuf,
    splitter: Splitter,
    _tmp: tempfile::TempDir,
}

fn places(layout: &str) -> Places {
    places_in(tempfile::tempdir().unwrap(), layout)
}

fn places_in(tmp: tempfile::TempDir, _layout: &str) -> Places {
    let root = tmp.path().join("library");
    let upload = tmp.path().join("upload");
    let artwork = tmp.path().join("artwork");
    std::fs::create_dir_all(&root).unwrap();
    std::fs::create_dir_all(&upload).unwrap();
    std::fs::create_dir_all(&artwork).unwrap();
    let db = Db::open(&tmp.path().join("libra.db")).unwrap();
    Places { db, root, upload, artwork, splitter: Splitter::load(Path::new("/nonexistent"), Path::new("/nonexistent2")), _tmp: tmp }
}

fn ctx<'a>(p: &'a Places, layout: &'a str) -> ImportCtx<'a> {
    ImportCtx {
        db: &p.db,
        root: &p.root,
        upload_dir: &p.upload,
        artwork_dir: &p.artwork,
        layout,
        splitter: &p.splitter,
    }
}

/// Файл с тегами из фикстуры: пишется напрямую через Lofty, независимо от проверяемого кода.
fn put_song(dir: &Path, name: &str, title: &str, artists: &[&str], album: &str, album_artist: &str, track: u32) -> PathBuf {
    let path = dir.join(name);
    std::fs::create_dir_all(path.parent().unwrap()).unwrap();
    std::fs::write(&path, include_bytes!("fixtures/silence.mp3")).unwrap();
    let mut file = Probe::open(&path).unwrap().guess_file_type().unwrap().read().unwrap();
    if file.primary_tag().is_none() {
        file.insert_tag(lofty::tag::Tag::new(file.primary_tag_type()));
    }
    let tag = file.primary_tag_mut().unwrap();
    let set = |tag: &mut lofty::tag::Tag, key: ItemKey, values: &[String]| {
        tag.remove_key(key);
        for v in values {
            tag.push(TagItem::new(key, ItemValue::Text(v.clone())));
        }
    };
    set(tag, ItemKey::TrackTitle, &[title.to_string()]);
    if artists.len() > 1 {
        set(tag, ItemKey::TrackArtist, &[artists.join(", ")]);
        set(tag, ItemKey::TrackArtists, &artists.iter().map(|s| s.to_string()).collect::<Vec<_>>());
    } else {
        set(tag, ItemKey::TrackArtist, &artists.iter().map(|s| s.to_string()).collect::<Vec<_>>());
    }
    set(tag, ItemKey::AlbumTitle, &[album.to_string()]);
    if !album_artist.is_empty() {
        set(tag, ItemKey::AlbumArtist, &[album_artist.to_string()]);
    }
    if track != 0 {
        set(tag, ItemKey::TrackNumber, &[track.to_string()]);
    }
    file.save_to_path(&path, Default::default()).unwrap();
    path
}

#[test]
fn copy_import_splits_artists_and_keeps_source() {
    let p = places("legacy");
    let stage = p._tmp.path().join("in");
    std::fs::create_dir_all(&stage).unwrap();
    let mut sources = Vec::new();
    for i in 0..3 {
        sources.push(put_song(&stage, &format!("{i}.mp3"), &format!("T{i}"), &["A & B"], "Al", "", i + 1));
    }
    let c = ctx(&p, "legacy");
    for (i, src) in sources.iter().enumerate() {
        let result = c.import_file(src, true, true, false, None, None).unwrap();
        assert_eq!(result["path"], format!("A/Al/0{} T{i}.mp3", i + 1));
        assert!(src.exists(), "копия не трогает источник");
    }
    let t = tags::read_tags(&p.root.join("A/Al/01 T0.mp3")).unwrap();
    assert_eq!(t.artists, ["A", "B"]);
}

#[test]
fn title_feat_goes_to_artists_and_album_artists_split() {
    let p = places("legacy");
    let stage = p._tmp.path().join("in2");
    std::fs::create_dir_all(&stage).unwrap();
    let src = put_song(&stage, "1.mp3", "Hit (feat. G)", &["M"], "Al", "M & N", 1);
    let c = ctx(&p, "legacy");
    let result = c.import_file(&src, true, true, false, None, None).unwrap();
    assert_eq!(result["path"], "M & N/Al/01 Hit.mp3");
    let t = tags::read_tags(&p.root.join("M & N/Al/01 Hit.mp3")).unwrap();
    assert_eq!(t.title, "Hit");
    assert_eq!(t.artists, ["M", "G"]);
    assert_eq!(t.album_artists, ["M", "N"]);
}

#[test]
fn wrong_extension_fixed_by_real_format() {
    if std::process::Command::new("ffmpeg").arg("-version").output().is_err() {
        return;
    }
    let p = places("legacy");
    let stage = p._tmp.path().join("in3");
    std::fs::create_dir_all(&stage).unwrap();
    let m4a = stage.join("fake.m4a");
    let status = std::process::Command::new("ffmpeg")
        .args(["-y", "-loglevel", "error", "-i"])
        .arg(concat!(env!("CARGO_MANIFEST_DIR"), "/tests/fixtures/silence.mp3"))
        .args(["-c:a", "aac"])
        .arg(&m4a)
        .status()
        .unwrap();
    assert!(status.success());
    // теги в настоящий m4a — и файл снова называется .mp3
    let mut file = Probe::open(&m4a).unwrap().guess_file_type().unwrap().read().unwrap();
    let tag = file.primary_tag_mut().unwrap();
    for (key, value) in [
        (ItemKey::TrackTitle, "Fake"),
        (ItemKey::TrackArtist, "K"),
        (ItemKey::AlbumTitle, "Al"),
        (ItemKey::TrackNumber, "1"),
    ] {
        tag.remove_key(key);
        tag.push(TagItem::new(key, ItemValue::Text(value.into())));
    }
    file.save_to_path(&m4a, Default::default()).unwrap();
    let src = stage.join("fake.mp3");
    std::fs::rename(&m4a, &src).unwrap();

    let c = ctx(&p, "legacy");
    let result = c.import_file(&src, true, true, false, None, None).unwrap();
    assert_eq!(result["path"], "K/Al/01 Fake.m4a");
    assert!(p.root.join("K/Al/01 Fake.m4a").exists());
}

#[test]
fn compilation_gets_one_album_artist() {
    let p = places("legacy");
    let stage = p._tmp.path().join("stage");
    std::fs::create_dir_all(&stage).unwrap();
    for (i, artist) in ["X", "Y & Z", "X"].iter().enumerate() {
        put_song(&stage, &format!("{i}.mp3"), &format!("T{i}"), &[artist], "Comp", "", (i + 1) as u32);
    }
    for i in 0..2 {
        let (artist, album_artist) = if i == 0 { ("Q", "C418") } else { ("Q", "") };
        put_song(&stage, &format!("d{i}.mp3"), &format!("S{i}"), &[artist], "Alpha", album_artist, (i + 1) as u32);
    }
    let c = ctx(&p, "legacy");
    let results = c.import_dir(&stage, false, None);
    assert!(results.iter().all(|r| r["ok"] == true), "{results:?}");
    let t = tags::read_tags(&p.root.join("X, Y, Z/Comp/02 T1.mp3")).unwrap();
    assert_eq!(t.album_artist, "X, Y, Z");
    assert_eq!(t.album_artists, ["X", "Y", "Z"]);
    let mut names: Vec<String> = std::fs::read_dir(p.root.join("C418/Alpha"))
        .unwrap()
        .map(|e| e.unwrap().file_name().to_string_lossy().into_owned())
        .collect();
    names.sort();
    assert_eq!(names, ["01 S0.mp3", "02 S1.mp3"]);
}

#[test]
fn merge_dedupes_existing_titles() {
    let p = places("legacy");
    let c = ctx(&p, "legacy");
    let stage1 = p._tmp.path().join("s1");
    std::fs::create_dir_all(&stage1).unwrap();
    put_song(&stage1, "1.mp3", "One", &["A"], "Al", "A", 1);
    let r1 = c.import_dir(&stage1, true, None);
    assert!(r1.iter().all(|r| r["ok"] == true), "{r1:?}");

    // тот же трек повторно в докачке — дубль; новый трек того же альбома ложится рядом
    let stage2 = p._tmp.path().join("s2");
    std::fs::create_dir_all(&stage2).unwrap();
    put_song(&stage2, "1.mp3", "One", &["A"], "Al", "A", 1);
    put_song(&stage2, "2.mp3", "Two", &["A"], "Al", "A", 2);
    let r2 = c.import_dir(&stage2, true, None);
    assert_eq!(r2[0]["dup"], true, "{r2:?}");
    assert_eq!(r2[1]["ok"], true, "{r2:?}");
    assert!(p.root.join("A/Al/02 Two.mp3").exists());
}

#[test]
fn id_layout_imports_with_group_and_takes_cover() {
    let p = places("id");
    let stage = p._tmp.path().join("stage");
    std::fs::create_dir_all(&stage).unwrap();
    let jpeg = {
        let mut buf = Vec::new();
        image::DynamicImage::ImageRgb8(image::RgbImage::from_pixel(20, 20, image::Rgb([200, 30, 30])))
            .write_to(&mut std::io::Cursor::new(&mut buf), image::ImageFormat::Jpeg)
            .unwrap();
        buf
    };
    let mut paths = Vec::new();
    for i in 1..=2 {
        let src = put_song(&stage, &format!("{i}.mp3"), &format!("Track{i}"), &["First", "Second"], "Record", "First", i);
        tags::write_cover(&src, &jpeg, "image/jpeg").unwrap();
        let c = ctx(&p, "id");
        let result = c.import_file(&src, true, false, false, None, None).unwrap();
        paths.push(result["path"].as_str().unwrap().to_owned());
    }
    assert_ne!(paths[0], paths[1]);
    for path in &paths {
        let rel = Path::new(path);
        assert_eq!(rel.file_stem().unwrap().len(), 32, "{path}");
        assert_eq!(rel.parent().unwrap().file_name().unwrap(), &rel.file_stem().unwrap().to_string_lossy()[..2]);
        assert!(tags::read_embedded_cover(&p.root.join(path)).unwrap().is_none(), "обложка убрана из файла: {path}");
    }
    let conn = p.db.connect().unwrap();
    let reg = libra_server::art_registry::Registry::new(&conn);
    assert_eq!(reg.group(&paths[0]).unwrap(), reg.group(&paths[1]).unwrap());
    let art = reg.resolve(&paths[0]).unwrap();
    assert!(!art.is_empty());
    assert_eq!(reg.resolve(&paths[1]).unwrap(), art);
}

#[test]
fn non_audio_is_rejected() {
    let p = places("legacy");
    let fake = p._tmp.path().join("x.txt");
    std::fs::write(&fake, b"hi").unwrap();
    let c = ctx(&p, "legacy");
    let err = c.import_file(&fake, true, false, false, None, None);
    assert!(matches!(err, Err(ImportError::Failed(_))));
}

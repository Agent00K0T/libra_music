//! Правка тегов, переименование исполнителя и удаление в корзину.
//! Сценарии повторяют `tests/test_api.py` у Python-сервера.

use std::{
    collections::HashMap,
    path::{Path, PathBuf},
    sync::{Arc, Mutex},
};

use axum::{
    body::Body,
    extract::{Query, State},
    http::{Request, StatusCode},
    routing::get,
    Json, Router,
};
use http_body_util::BodyExt;
use libra_server::{build_app, config::Config, state::AppState};
use lofty::{
    file::{AudioFile, TaggedFileExt},
    probe::Probe,
    tag::{ItemKey, ItemValue, TagItem},
};
use serde_json::{json, Value};
use tower::ServiceExt;

fn ok(extra: Value) -> Json<Value> {
    let mut inner = json!({ "status": "ok", "version": "1.16.1" });
    if let (Some(base), Some(add)) = (inner.as_object_mut(), extra.as_object()) {
        base.extend(add.clone());
    }
    Json(json!({ "subsonic-response": inner }))
}

fn failed(code: i64, message: &str) -> Json<Value> {
    Json(json!({ "subsonic-response": { "status": "failed", "error": { "code": code, "message": message } } }))
}

#[derive(Clone)]
struct Fake {
    songs: Arc<Mutex<Vec<Value>>>,
    scans: Arc<Mutex<usize>>,
    library: PathBuf,
}

/// Найти настоящие пути файлов библиотеки по имени файла (как делает пересканирование Navidrome).
fn library_files(library: &Path) -> Vec<PathBuf> {
    fn walk(dir: &Path, out: &mut Vec<PathBuf>) {
        let Ok(entries) = std::fs::read_dir(dir) else { return };
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_dir() {
                walk(&p, out);
            } else if p.extension().is_some_and(|x| x == "mp3") {
                out.push(p);
            }
        }
    }
    let mut out = Vec::new();
    walk(library, &mut out);
    out
}

async fn fake_ping(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let salt = q.get("s").cloned().unwrap_or_default();
    let want = format!("{:x}", md5::compute(format!("secret{salt}")));
    let good = q.get("u").is_some_and(|u| u == "owner") && q.get("t").is_some_and(|t| *t == want);
    if good { ok(json!({})) } else { failed(40, "Wrong username or password") }
}

async fn fake_song(State(f): State<Fake>, Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let id = q.get("id").map(String::as_str).unwrap_or("");
    let songs = f.songs.lock().unwrap();
    match songs.iter().find(|s| s["id"] == id) {
        Some(song) => ok(json!({ "song": song.clone() })),
        None => failed(70, "Song not found"),
    }
}

async fn fake_album(State(f): State<Fake>, Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let id = q.get("id").map(String::as_str).unwrap_or("");
    let songs: Vec<Value> = f.songs.lock().unwrap().iter().filter(|s| s["albumId"] == id).cloned().collect();
    if songs.is_empty() && id != "empty" {
        return failed(70, "Album not found");
    }
    ok(json!({ "album": { "id": id, "name": "Al", "artist": "A", "coverArt": "cov1", "song": songs } }))
}

async fn fake_artist(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let id = q.get("id").cloned().unwrap_or_default();
    ok(json!({ "artist": { "id": id, "name": id } }))
}

async fn fake_search(State(f): State<Fake>) -> Json<Value> {
    ok(json!({ "searchResult3": { "song": f.songs.lock().unwrap().clone() } }))
}

async fn fake_scan(State(f): State<Fake>) -> Json<Value> {
    *f.scans.lock().unwrap() += 1;
    // пересканирование: пути треков обновляются по фактическим файлам;
    // при одинаковых именах файлов выбор — по названию трека в тегах файла
    let files = library_files(&f.library);
    for song in f.songs.lock().unwrap().iter_mut() {
        let name = song["path"].as_str().unwrap_or("").rsplit('/').next().unwrap_or("");
        let wanted = song["title"].as_str().unwrap_or("");
        // сначала по названию трека (имя файла могло измениться при переезде), иначе по уникальному имени файла
        let by_title = files
            .iter()
            .find(|p| libra_server::tags::read_tags(p).is_ok_and(|t| t.title == wanted));
        let by_name: Vec<&PathBuf> = files
            .iter()
            .filter(|p| p.file_name().is_some_and(|n| n == name))
            .collect();
        let chosen = by_title.or_else(|| if by_name.len() == 1 { by_name.into_iter().next() } else { None });
        if let Some(path) = chosen {
            let rel = path.strip_prefix(&f.library).unwrap().to_string_lossy().replace('\\', "/");
            song["path"] = json!(format!("/music/{rel}"));
        }
    }
    ok(json!({}))
}

struct Env {
    app: Router,
    state: AppState,
    library: PathBuf,
    fake: Fake,
    _tmp: tempfile::TempDir,
}

async fn env_with(songs: Vec<Value>) -> Env {
    let tmp = tempfile::tempdir().unwrap();
    let fake = Fake {
        songs: Arc::new(Mutex::new(songs)),
        scans: Arc::new(Mutex::new(0)),
        library: tmp.path().join("library"),
    };
    let nd = Router::new()
        .route("/rest/ping", get(fake_ping))
        .route("/rest/getSong", get(fake_song))
        .route("/rest/getAlbum", get(fake_album))
        .route("/rest/getArtist", get(fake_artist))
        .route("/rest/search3", get(fake_search))
        .route("/rest/startScan", get(fake_scan))
        .with_state(fake.clone());
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let nd_url = format!("http://{}", listener.local_addr().unwrap());
    tokio::spawn(async move { axum::serve(listener, nd).await.unwrap() });

    let root = tmp.path().to_path_buf();
    let cfg = Config::from_lookup(|k| match k {
        "LIBRA_DATA_DIR" => Some(root.join("core").display().to_string()),
        "LIBRA_LIBRARY_DIR" => Some(root.join("library").display().to_string()),
        "LIBRA_UPLOAD_DIR" => Some(root.join("upload").display().to_string()),
        "LIBRA_NAVIDROME_URL" => Some(nd_url.clone()),
        _ => None,
    })
    .unwrap();
    cfg.ensure_dirs().unwrap();
    let library = cfg.library_dir.clone();
    let state = AppState::build(cfg).unwrap();
    Env { app: build_app(state.clone()), state, library, fake, _tmp: tmp }
}

async fn send(app: &Router, req: Request<Body>) -> (StatusCode, Value) {
    let resp = app.clone().oneshot(req).await.unwrap();
    let (parts, body) = resp.into_parts();
    let bytes = body.collect().await.unwrap().to_bytes();
    (parts.status, serde_json::from_slice(&bytes).unwrap_or(Value::Null))
}

fn req(method: &str, uri: &str, token: Option<&str>, body: Option<Value>) -> Request<Body> {
    let mut b = Request::builder().method(method).uri(uri);
    if let Some(t) = token {
        b = b.header("authorization", format!("Bearer {t}"));
    }
    let b = b.header("content-type", "application/json");
    let body_text = body.map(|v| v.to_string()).unwrap_or_default();
    b.body(Body::from(body_text)).unwrap()
}

fn get_req(uri: &str, token: Option<&str>) -> Request<Body> {
    req("GET", uri, token, None)
}

async fn login(e: &Env) -> String {
    let r = req("POST", "/api/auth/login", None, Some(json!({ "username": "owner", "password": "secret" })));
    let (status, body) = send(&e.app, r).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    body["token"].as_str().unwrap().to_string()
}

fn song(id: &str, rel: &str, title: &str, artist: &str, album_id: &str) -> Value {
    json!({
        "id": id, "path": format!("/music/{rel}"), "title": title,
        "artist": artist, "artistId": artist, "album": "Al", "albumId": album_id,
        "albumArtist": artist, "coverArt": "cov1", "duration": 10,
    })
}

/// Записать файл с тегами напрямую через Lofty (независимо от проверяемого кода записи).
fn put_song(library: &Path, rel: &str, title: &str, artists: &[&str], album: &str, album_artist: &str, album_artists: &[&str], track: u32) {
    let path = library.join(rel);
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
    set(tag, ItemKey::AlbumArtist, &[album_artist.to_string()]);
    if album_artists.len() > 1 {
        set(tag, ItemKey::AlbumArtists, &album_artists.iter().map(|s| s.to_string()).collect::<Vec<_>>());
    }
    if track != 0 {
        set(tag, ItemKey::TrackNumber, &[track.to_string()]);
    }
    file.save_to_path(&path, Default::default()).unwrap();
}

fn read_file_tags(e: &Env, rel: &str) -> libra_server::tags::Tags {
    // действующие метаданные: внешние важнее тегов в файле
    let conn = e.state.db.connect().unwrap();
    libra_server::exttags::read_effective(&conn, &e.library.join(rel), rel).unwrap()
}

#[tokio::test]
async fn edit_track_moves_file() {
    let e = env_with(vec![song("s1", "Music/1.mp3", "Old", "X", "alb1")]).await;
    put_song(&e.library, "Music/1.mp3", "Old", &["X"], "Al", "X", &[], 1);
    let token = login(&e).await;
    assert_eq!(send(&e.app, get_req("/api/tracks/s1/tags", None)).await.0, StatusCode::UNAUTHORIZED);
    let (status, body) = send(
        &e.app,
        req("PATCH", "/api/tracks/s1/tags", Some(&token), Some(json!({"title": "New", "artists": ["X", "Y"], "album_artist": "X"}))),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "{body}");
    assert_eq!(body["path"], "X/Al/01 New.mp3");
    let t = read_file_tags(&e, "X/Al/01 New.mp3");
    assert_eq!(t.artists, ["X", "Y"]);
    // сам файл в момент ответа ещё не переписан: фоновая запись догоняет позже,
    // действующие метаданные уже новые (read_file_tags читает через хранилище)
    assert!(!e.library.join("Music").exists());
    assert!(*e.fake.scans.lock().unwrap() >= 1);
}

#[tokio::test]
async fn album_edit_and_artist_rename() {
    let mut s1 = song("s1", "A/Al/01 T1.mp3", "T1", "A", "alb1");
    let mut s2 = song("s2", "A/Al/02 T2.mp3", "T2", "A", "alb1");
    s1["track"] = json!(1);
    s2["track"] = json!(2);
    let e = env_with(vec![s1, s2]).await;
    put_song(&e.library, "A/Al/01 T1.mp3", "T1", &["A"], "Al", "A", &[], 1);
    put_song(&e.library, "A/Al/02 T2.mp3", "T2", &["A"], "Al", "A", &[], 2);
    let token = login(&e).await;

    let (status, _) = send(
        &e.app,
        req("PATCH", "/api/albums/alb1/tags", Some(&token), Some(json!({"album": "Al2", "year": 2001}))),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let mut names: Vec<String> = std::fs::read_dir(e.library.join("A/Al2"))
        .unwrap()
        .map(|en| en.unwrap().file_name().to_string_lossy().into_owned())
        .collect();
    names.sort();
    assert_eq!(names, ["01 T1.mp3", "02 T2.mp3"]);

    let (status, body) = send(&e.app, req("PATCH", "/api/artists/A", Some(&token), Some(json!({"name": "Б"})))).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    assert_eq!(body["changed_files"], 2);
    let t = read_file_tags(&e, "Б/Al2/01 T1.mp3");
    assert_eq!(t.artists, ["Б"]);
    assert_eq!(t.album_artist, "Б");
    assert_eq!(t.year, 2001);
}

#[tokio::test]
async fn rename_artist_updates_collaborations_and_album_credits() {
    let one = json!({ "id": "s1", "path": "/music/Group/Collab/01.mp3", "title": "One", "artist": "Main, Guest",
        "artistId": "Main", "album": "Collab", "albumId": "alb1", "albumArtist": "Main, Guest", "coverArt": "c", "duration": 1 });
    let two = json!({ "id": "s2", "path": "/music/Other/Other/01.mp3", "title": "Two", "artist": "Guest",
        "artistId": "Guest", "album": "Other", "albumId": "alb2", "albumArtist": "Other", "coverArt": "c", "duration": 1 });
    let three = json!({ "id": "s3", "path": "/music/No/No/01.mp3", "title": "Untouched", "artist": "Guesthouse",
        "artistId": "Other", "album": "No", "albumId": "alb3", "albumArtist": "Other", "coverArt": "c", "duration": 1 });
    let e = env_with(vec![one, two, three]).await;
    put_song(&e.library, "Group/Collab/01.mp3", "One", &["Main", "Guest"], "Collab", "Main, Guest", &["Main", "Guest"], 1);
    put_song(&e.library, "Other/Other/01.mp3", "Two", &["Guest"], "Other", "Other", &[], 1);
    put_song(&e.library, "No/No/01.mp3", "Untouched", &["Guesthouse"], "No", "Other", &[], 1);
    let token = login(&e).await;

    let (status, body) = send(&e.app, req("PATCH", "/api/artists/Guest", Some(&token), Some(json!({"name": "New"})))).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    assert_eq!(body["changed_files"], 2);

    let mut by_title: HashMap<String, libra_server::tags::Tags> = HashMap::new();
    fn walk(dir: &Path, out: &mut Vec<PathBuf>) {
        for entry in std::fs::read_dir(dir).unwrap().flatten() {
            let p = entry.path();
            if p.is_dir() { walk(&p, out); } else if p.extension().is_some_and(|x| x == "mp3") { out.push(p); }
        }
    }
    let mut files = Vec::new();
    walk(&e.library, &mut files);
    let conn = e.state.db.connect().unwrap();
    for f in files {
        let rel = f.strip_prefix(&e.library).unwrap().to_string_lossy().replace('\\', "/");
        let t = libra_server::exttags::read_effective(&conn, &f, &rel).unwrap();
        by_title.insert(t.title.clone(), t);
    }
    assert_eq!(by_title["One"].artists, ["Main", "New"]);
    assert_eq!(by_title["One"].album_artist, "Main, New");
    assert_eq!(by_title["One"].album_artists, ["Main", "New"]);
    assert_eq!(by_title["Two"].artists, ["New"]);
    assert_eq!(by_title["Two"].album_artist, "Other");
    assert_eq!(by_title["Untouched"].artists, ["Guesthouse"]);

    // обратное переименование тем же id артиста: действующее имя помнит таблица алиасов
    let (status, body) = send(&e.app, req("PATCH", "/api/artists/Guest", Some(&token), Some(json!({"name": "Guest"})))).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    assert_eq!(body["changed_files"], 2);
    assert_eq!(read_file_tags(&e, "Main, Guest/Collab/01 One.mp3").artists, ["Main", "Guest"]);
}

#[tokio::test]
async fn rename_artist_reports_when_nothing_changed() {
    let e = env_with(vec![song("s1", "A/01.mp3", "T", "X", "alb1")]).await;
    put_song(&e.library, "A/01.mp3", "T", &["X"], "Al", "X", &[], 1);
    let token = login(&e).await;
    let (status, body) = send(&e.app, req("PATCH", "/api/artists/Missing", Some(&token), Some(json!({"name": "New"})))).await;
    assert_eq!(status, StatusCode::BAD_REQUEST, "{body}");
    assert!(body["detail"].as_str().unwrap().contains("Не найдены треки"));
}

#[tokio::test]
async fn clear_album_artist_uses_every_track_artist() {
    for scope in ["album", "track"] {
        let e = env_with(vec![
            song("s1", "VA/Al/01.mp3", "T1", "A, B", "alb1"),
            song("s2", "VA/Al/02.mp3", "T2", "A, C", "alb1"),
        ])
        .await;
        put_song(&e.library, "VA/Al/01.mp3", "T1", &["A", "B"], "Al", "Various Artists", &[], 1);
        put_song(&e.library, "VA/Al/02.mp3", "T2", &["A", "C"], "Al", "Various Artists", &[], 2);
        let token = login(&e).await;
        let uri = if scope == "album" { "/api/albums/alb1/tags" } else { "/api/tracks/s1/tags" };
        let (status, body) = send(&e.app, req("PATCH", uri, Some(&token), Some(json!({"album_artist": ""})))).await;
        assert_eq!(status, StatusCode::OK, "{scope} {body}");
        let files = library_files(&e.library);
        assert_eq!(files.len(), 2, "{scope}");
        let conn = e.state.db.connect().unwrap();
        for f in &files {
            let rel = f.strip_prefix(&e.library).unwrap().to_string_lossy().replace('\\', "/");
            let t = libra_server::exttags::read_effective(&conn, f, &rel).unwrap();
            assert_eq!(t.album_artist, "A, B, C", "{f:?}");
            assert_eq!(t.album_artists, ["A", "B", "C"], "{f:?}");
        }
    }
}

#[tokio::test]
async fn delete_track_and_album_to_trash() {
    let e = env_with(vec![
        song("s1", "A/Al/01.mp3", "T1", "A", "alb1"),
        song("s2", "A/Al/02.mp3", "T2", "A", "alb1"),
        song("s3", "B/Solo/01.mp3", "Solo", "B", "alb2"),
    ])
    .await;
    put_song(&e.library, "A/Al/01.mp3", "T1", &["A"], "Al", "A", &[], 1);
    put_song(&e.library, "A/Al/02.mp3", "T2", &["A"], "Al", "A", &[], 2);
    put_song(&e.library, "B/Solo/01.mp3", "Solo", &["B"], "Solo", "B", &[], 1);
    std::fs::write(e.library.join("B/Solo/cover.jpg"), b"img").unwrap();
    let token = login(&e).await;

    // пустой альбом — 404
    let (status, body) = send(&e.app, req("DELETE", "/api/albums/empty", Some(&token), None)).await;
    assert_eq!((status, body["detail"].as_str()), (StatusCode::NOT_FOUND, Some("в альбоме нет треков")));

    // один трек
    let (status, body) = send(&e.app, req("DELETE", "/api/tracks/s3", Some(&token), None)).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    assert_eq!(body["kind"], "track");
    assert_eq!(body["tracks"], 1);
    assert!(!e.library.join("B/Solo/01.mp3").exists());
    // обложка из папки уезжает следом как extra, папка убрана
    assert!(!e.library.join("B/Solo").exists());
    let (status, list) = send(&e.app, get_req("/api/trash", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    assert!(list.as_array().unwrap().iter().any(|g| g["id"] == body["id"] && g["tracks"] == 1), "{list}");

    // альбом целиком
    let (status, body) = send(&e.app, req("DELETE", "/api/albums/alb1", Some(&token), None)).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    assert_eq!(body["kind"], "album");
    assert_eq!(body["title"], "Al");
    assert_eq!(body["tracks"], 2);
    assert!(!e.library.join("A/Al").exists());
    assert!(*e.fake.scans.lock().unwrap() >= 2);
}

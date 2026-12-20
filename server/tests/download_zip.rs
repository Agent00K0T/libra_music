//! Скачивание zip: выборки по ids/альбому/плейлисту/исполнителю/любимому, имена внутри,
//! вшивание обложки в копию, заголовок архива. Сценарии — как `test_zip_and_file` у Python.

use std::{
    collections::HashMap,
    io::Read as _,
    path::PathBuf,
};

use axum::{
    body::Body,
    extract::Query,
    http::{Request, StatusCode},
    routing::get,
    Json, Router,
};
use http_body_util::BodyExt;
use libra_server::{build_app, config::Config, state::AppState};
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

async fn fake_ping(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let salt = q.get("s").cloned().unwrap_or_default();
    let want = format!("{:x}", md5::compute(format!("secret{salt}")));
    let good = q.get("u").is_some_and(|u| u == "owner") && q.get("t").is_some_and(|t| *t == want);
    if good { ok(json!({})) } else { failed(40, "Wrong username or password") }
}

fn song(id: &str, title: &str, rel: &str, album_id: &str, track: u32) -> Value {
    json!({ "id": id, "title": title, "path": format!("/music/{rel}"), "artist": "Z", "artistId": "Z",
        "album": "Al", "albumId": album_id, "albumArtist": "Z", "track": track, "coverArt": "c", "duration": 1 })
}

async fn fake_song(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let all = songs();
    match q.get("id").and_then(|id| all.iter().find(|s| s["id"] == *id)) {
        Some(s) => ok(json!({ "song": s.clone() })),
        None => failed(70, "Song not found"),
    }
}

fn songs() -> Vec<Value> {
    vec![
        song("s1", "a", "Z/Al/01 a.mp3", "alb1", 1),
        song("s2", "b", "Z/Al/02 b.mp3", "alb1", 2),
        song("s3", "c", "Y/Solo/01 c.mp3", "alb2", 1),
    ]
}

async fn fake_album(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let id = q.get("id").map(String::as_str).unwrap_or("");
    let list: Vec<Value> = songs().into_iter().filter(|s| s["albumId"] == id).collect();
    if list.is_empty() {
        return failed(70, "Album not found");
    }
    ok(json!({ "album": { "id": id, "name": "Al", "artist": "Z", "song": list } }))
}

async fn fake_playlist() -> Json<Value> {
    let s = songs();
    ok(json!({ "playlist": { "id": "pl1", "name": "My List", "entry": [s[2].clone()] } }))
}

async fn fake_artist() -> Json<Value> {
    ok(json!({ "artist": { "id": "Z", "name": "Zed", "album": [ { "id": "alb1", "name": "Al" }, { "id": "alb2", "name": "Solo" } ] } }))
}

async fn fake_starred() -> Json<Value> {
    let s = songs();
    ok(json!({ "starred2": { "song": [s[0].clone()] } }))
}

struct Env {
    app: Router,
    state: AppState,
    library: PathBuf,
    artwork: PathBuf,
    _tmp: tempfile::TempDir,
}

async fn env() -> Env {
    let tmp = tempfile::tempdir().unwrap();
    let nd = Router::new()
        .route("/rest/ping", get(fake_ping))
        .route("/rest/getSong", get(fake_song))
        .route("/rest/getAlbum", get(fake_album))
        .route("/rest/getPlaylist", get(fake_playlist))
        .route("/rest/getArtist", get(fake_artist))
        .route("/rest/getStarred2", get(fake_starred));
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
    let artwork = cfg.artwork_dir.clone();
    let state = AppState::build(cfg).unwrap();
    Env { app: build_app(state.clone()), state, library, artwork, _tmp: tmp }
}

async fn send_raw(app: &Router, req: Request<Body>) -> (StatusCode, axum::http::HeaderMap, Vec<u8>) {
    let resp = app.clone().oneshot(req).await.unwrap();
    let (parts, body) = resp.into_parts();
    (parts.status, parts.headers, body.collect().await.unwrap().to_bytes().to_vec())
}

async fn send(app: &Router, req: Request<Body>) -> (StatusCode, Value) {
    let (status, _, bytes) = send_raw(app, req).await;
    (status, serde_json::from_slice(&bytes).unwrap_or(Value::Null))
}

fn get_req(uri: &str, token: Option<&str>) -> Request<Body> {
    let mut b = Request::builder().uri(uri);
    if let Some(t) = token {
        b = b.header("authorization", format!("Bearer {t}"));
    }
    b.body(Body::empty()).unwrap()
}

async fn login(e: &Env) -> String {
    let req = Request::builder()
        .method("POST")
        .uri("/api/auth/login")
        .header("content-type", "application/json")
        .body(Body::from(json!({ "username": "owner", "password": "secret" }).to_string()))
        .unwrap();
    let (status, body) = send(&e.app, req).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    body["token"].as_str().unwrap().to_string()
}

fn make_library(e: &Env) {
    for rel in ["Z/Al/01 a.mp3", "Z/Al/02 b.mp3", "Y/Solo/01 c.mp3"] {
        let p = e.library.join(rel);
        std::fs::create_dir_all(p.parent().unwrap()).unwrap();
        std::fs::write(&p, include_bytes!("fixtures/silence.mp3")).unwrap();
    }
}

fn zip_names(bytes: &[u8]) -> Vec<String> {
    let mut archive = zip::ZipArchive::new(std::io::Cursor::new(bytes)).unwrap();
    (0..archive.len()).map(|i| archive.by_index(i).unwrap().name().to_owned()).collect()
}

fn zip_entry(bytes: &[u8], name: &str) -> Vec<u8> {
    let mut archive = zip::ZipArchive::new(std::io::Cursor::new(bytes)).unwrap();
    let mut entry = archive.by_name(name).unwrap();
    let mut out = Vec::new();
    entry.read_to_end(&mut out).unwrap();
    out
}

#[tokio::test]
async fn zip_by_ids_album_playlist_artist_and_starred() {
    let e = env().await;
    make_library(&e);
    let token = login(&e).await;

    assert_eq!(send(&e.app, get_req("/api/download/zip", None)).await.0, StatusCode::UNAUTHORIZED);
    let (status, body) = send(&e.app, get_req("/api/download/zip", Some(&token))).await;
    assert_eq!(status, StatusCode::BAD_REQUEST);
    assert!(body["detail"].as_str().unwrap().contains("укажите ids"), "{body}");

    // по ids: имена файлов как в библиотеке (без реестра обложек), содержимое — оригинал
    let (status, headers, bytes) = send_raw(&e.app, get_req("/api/download/zip?ids=s1,s2", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(headers["content-type"], "application/zip");
    assert_eq!(headers["content-disposition"], "attachment; filename*=UTF-8''tracks.zip");
    assert_eq!(zip_names(&bytes), ["Z/Al/01 a.mp3", "Z/Al/02 b.mp3"]);
    assert_eq!(zip_entry(&bytes, "Z/Al/01 a.mp3"), include_bytes!("fixtures/silence.mp3").to_vec());

    // по альбому: имя архива — название альбома
    let (status, headers, bytes) = send_raw(&e.app, get_req("/api/download/zip?album=alb1", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(headers["content-disposition"], "attachment; filename*=UTF-8''Al.zip");
    assert_eq!(zip_names(&bytes).len(), 2);

    // плейлист и любимое
    let (status, headers, bytes) = send_raw(&e.app, get_req("/api/download/zip?playlist=pl1", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(headers["content-disposition"], "attachment; filename*=UTF-8''My%20List.zip");
    assert_eq!(zip_names(&bytes), ["Y/Solo/01 c.mp3"]);

    let (status, headers, bytes) = send_raw(&e.app, get_req("/api/download/zip?starred=true", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    assert!(headers["content-disposition"].to_str().unwrap().contains("%D0%9B%D1%8E%D0%B1%D0%B8%D0%BC%D0%BE%D0%B5.zip"), "{headers:?}");
    assert_eq!(zip_names(&bytes), ["Z/Al/01 a.mp3"]);

    // исполнитель: все его альбомы
    let (status, headers, bytes) = send_raw(&e.app, get_req("/api/download/zip?artist=Z", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(headers["content-disposition"], "attachment; filename*=UTF-8''Zed.zip");
    assert_eq!(zip_names(&bytes).len(), 3);
}

#[tokio::test]
async fn zip_managed_names_dedup_and_embedded_cover() {
    use lofty::{file::TaggedFileExt, probe::Probe};
    let e = env().await;
    make_library(&e);
    let token = login(&e).await;

    // s1 и s2 — с группой обложки: имена строятся по тегам silence.mp3 (Example/Record/02 Test song),
    // у обоих одинаковые, второй получает суффикс
    let art = "0123456789abcdef0123456789abcdef";
    let dir = e.artwork.join("01").join(art);
    std::fs::create_dir_all(&dir).unwrap();
    image::RgbImage::from_pixel(8, 8, image::Rgb([30, 60, 90])).save(dir.join("original.png")).unwrap();
    e.state
        .db
        .call(move |c| {
            c.execute("INSERT INTO tracks_meta(rel_path, album_group, art) VALUES ('Z/Al/01 a.mp3','Z/Al',?1)", [&art])?;
            c.execute("INSERT INTO tracks_meta(rel_path, album_group) VALUES ('Z/Al/02 b.mp3','Z/Al')", [])?;
            Ok(())
        })
        .await
        .unwrap();

    let (status, _, bytes) = send_raw(&e.app, get_req("/api/download/zip?ids=s1,s2", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    let names = zip_names(&bytes);
    assert_eq!(names.len(), 2, "{names:?}");
    assert_eq!(names[0], "Example/Record/02 Test song.mp3");
    assert!(names[1].starts_with("Example/Record/02 Test song_"), "{names:?}");
    assert!(names[1].ends_with(".mp3"), "{names:?}");

    // в копии s1 обложка вшита, оригинал не тронут
    let entry = zip_entry(&bytes, &names[0]);
    let copied = e.state.cfg.data_dir.join("zip-entry.mp3");
    std::fs::write(&copied, &entry).unwrap();
    let audio = Probe::open(&copied).unwrap().guess_file_type().unwrap().read().unwrap();
    assert_eq!(audio.primary_tag().unwrap().pictures().len(), 1);
    assert_eq!(
        std::fs::read(e.library.join("Z/Al/01 a.mp3")).unwrap(),
        include_bytes!("fixtures/silence.mp3").to_vec()
    );
}

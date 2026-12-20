//! Смена обложек (файл и ссылка): реестр, хранилище и раздача по `/api/art` и `/api/covers`.
//! Отдельный файл со своим поддельным Navidrome, чтобы не трогать помощников в `api.rs`.

use std::{collections::HashMap, path::PathBuf};

use axum::{
    body::Body,
    extract::Query,
    http::{Request, StatusCode},
    routing::get,
    Json, Router,
};
use http_body_util::BodyExt;
use libra_server::{art_registry::Registry, build_app, config::Config, state::AppState};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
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

/// Пользователь owner / пароль secret.
async fn fake_ping(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let salt = q.get("s").cloned().unwrap_or_default();
    let want = format!("{:x}", md5::compute(format!("secret{salt}")));
    let good = q.get("u").is_some_and(|u| u == "owner") && q.get("t").is_some_and(|t| *t == want);
    if good { ok(json!({})) } else { failed(40, "Wrong username or password") }
}

async fn fake_song(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    match q.get("id").map(String::as_str) {
        Some("s1") => ok(json!({ "song": { "id": "s1", "path": "/music/A/B/01.mp3" } })),
        Some("s2") => ok(json!({ "song": { "id": "s2", "path": "/music/A/B/02.mp3" } })),
        _ => failed(70, "Song not found"),
    }
}

/// Треки отдаются «вперемешку» (s2 раньше s1): проверяет сортировку «диск, номер» в `/api/covers/al-…`.
async fn fake_album(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    match q.get("id").map(String::as_str) {
        Some("alb1") => ok(json!({ "album": { "id": "alb1", "name": "Alb", "song": [
            { "id": "s2", "path": "/music/A/B/02.mp3", "track": 2 },
            { "id": "s1", "path": "/music/A/B/01.mp3", "track": 1 },
        ] } })),
        Some("empty") => ok(json!({ "album": { "id": "empty", "name": "E", "song": [] } })),
        _ => failed(70, "Album not found"),
    }
}

struct Env {
    app: Router,
    state: AppState,
    library: PathBuf,
    _tmp: tempfile::TempDir,
}

async fn env() -> Env {
    let tmp = tempfile::tempdir().unwrap();
    let nd = Router::new()
        .route("/rest/ping", get(fake_ping))
        .route("/rest/getSong", get(fake_song))
        .route("/rest/getAlbum", get(fake_album));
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
    Env { app: build_app(state.clone()), state, library, _tmp: tmp }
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

fn png(w: u32, h: u32) -> Vec<u8> {
    use image::{DynamicImage, ImageFormat, Rgb, RgbImage};
    let img = DynamicImage::ImageRgb8(RgbImage::from_fn(w, h, |x, y| Rgb([(x % 256) as u8, (y % 256) as u8, (w % 251) as u8])));
    let mut out = Vec::new();
    img.write_to(&mut std::io::Cursor::new(&mut out), ImageFormat::Png).unwrap();
    out
}

fn art_id(bytes: &[u8]) -> String {
    Sha256::digest(bytes).iter().take(16).map(|b| format!("{b:02x}")).collect()
}

fn put_file(uri: &str, token: Option<&str>, field: &str, data: &[u8]) -> Request<Body> {
    let boundary = "XBOUNDARYX";
    let mut body = format!(
        "--{boundary}\r\nContent-Disposition: form-data; name=\"{field}\"; filename=\"cover.png\"\r\nContent-Type: image/png\r\n\r\n"
    )
    .into_bytes();
    body.extend_from_slice(data);
    body.extend_from_slice(format!("\r\n--{boundary}--\r\n").as_bytes());
    let mut b = Request::builder()
        .method("PUT")
        .uri(uri)
        .header("content-type", format!("multipart/form-data; boundary={boundary}"));
    if let Some(t) = token {
        b = b.header("authorization", format!("Bearer {t}"));
    }
    b.body(Body::from(body)).unwrap()
}

fn put_json(uri: &str, token: &str, body: Value) -> Request<Body> {
    Request::builder()
        .method("PUT")
        .uri(uri)
        .header("authorization", format!("Bearer {token}"))
        .header("content-type", "application/json")
        .body(Body::from(body.to_string()))
        .unwrap()
}

/// Файлы альбома alb1 на диске (содержимое не важно: теги тут не читаются).
fn make_library(e: &Env) {
    let dir = e.library.join("A/B");
    std::fs::create_dir_all(&dir).unwrap();
    for name in ["01.mp3", "02.mp3"] {
        std::fs::write(dir.join(name), b"x").unwrap();
    }
}

async fn album_row(e: &Env) -> Option<(String, String)> {
    e.state
        .db
        .call(|c| Registry::new(c).album("A/B").map(|a| a.map(|a| (a.art, a.mode))))
        .await
        .unwrap()
}

async fn resolve(e: &Env, path: &'static str) -> String {
    e.state.db.call(move |c| Registry::new(c).resolve(path)).await.unwrap()
}

async fn art_bytes(e: &Env, art: &str) -> Vec<u8> {
    let (status, _, body) = send_raw(&e.app, get_req(&format!("/api/art/{art}/96"), None)).await;
    assert_eq!(status, StatusCode::OK);
    body
}

#[tokio::test]
async fn album_cover_goes_to_registry_and_is_served_by_any_id() {
    let e = env().await;
    make_library(&e);
    let token = login(&e).await;
    let cover = png(600, 400);
    let art = art_id(&cover);

    let (status, body) = send(&e.app, put_file("/api/albums/alb1/cover", Some(&token), "file", &cover)).await;
    assert_eq!((status, body), (StatusCode::OK, json!({ "files": 2 })));
    assert_eq!(album_row(&e).await, Some((art.clone(), "shared".to_string())));

    let by_art = art_bytes(&e, &art).await;
    for uri in ["/api/covers/al-alb1?size=96", "/api/covers/mf-s1?size=96", "/api/covers/mf-s2?size=96"] {
        let (status, headers, body) = send_raw(&e.app, get_req(uri, Some(&token))).await;
        assert_eq!(status, StatusCode::OK, "{uri}");
        assert_eq!(headers["cache-control"], "private, max-age=2592000", "{uri}");
        assert_eq!(body, by_art, "{uri}");
    }
}

#[tokio::test]
async fn track_cover_splits_the_album_and_the_rest_keep_theirs() {
    let e = env().await;
    make_library(&e);
    let token = login(&e).await;
    let (album_cover, track_cover) = (png(600, 400), png(300, 300));
    let (x, y) = (art_id(&album_cover), art_id(&track_cover));

    send(&e.app, put_file("/api/albums/alb1/cover", Some(&token), "file", &album_cover)).await;
    let (status, body) = send(&e.app, put_file("/api/tracks/s1/cover", Some(&token), "file", &track_cover)).await;
    assert_eq!((status, body), (StatusCode::OK, json!({ "ok": true })));

    assert_eq!(album_row(&e).await, Some((x.clone(), "per_track".to_string())));
    assert_eq!(resolve(&e, "A/B/01.mp3").await, y);
    assert_eq!(resolve(&e, "A/B/02.mp3").await, x);
    let (_, _, s1) = send_raw(&e.app, get_req("/api/covers/mf-s1?size=96", Some(&token))).await;
    let (_, _, s2) = send_raw(&e.app, get_req("/api/covers/mf-s2?size=96", Some(&token))).await;
    assert_eq!(s1, art_bytes(&e, &y).await);
    assert_eq!(s2, art_bytes(&e, &x).await);

    // та же картинка у трека, что у альбома, — альбом снова общий
    send(&e.app, put_file("/api/tracks/s1/cover", Some(&token), "file", &album_cover)).await;
    assert_eq!(album_row(&e).await, Some((x, "shared".to_string())));
}

#[tokio::test]
async fn links_are_checked_before_anything_changes() {
    let e = env().await;
    make_library(&e);
    let token = login(&e).await;
    for (url, want) in [
        ("http://127.0.0.1:9/x.png", "ссылки на домашнюю сеть и сам сервер не принимаются"),
        ("ftp://example.com/x.png", "нужна ссылка http(s)://…"),
    ] {
        for uri in ["/api/albums/alb1/cover/url", "/api/tracks/s1/cover/url"] {
            let (status, body) = send(&e.app, put_json(uri, &token, json!({ "url": url }))).await;
            assert_eq!((status, body["detail"].as_str()), (StatusCode::BAD_REQUEST, Some(want)), "{uri} {url}");
        }
    }
    assert_eq!(album_row(&e).await, None);
}

#[tokio::test]
async fn upload_errors_map_like_the_python_server() {
    let e = env().await;
    let token = login(&e).await;
    let cover = png(100, 100);

    let (status, body) = send(&e.app, put_file("/api/albums/alb1/cover", Some(&token), "file", b"hello")).await;
    assert_eq!((status, body["detail"].as_str()), (StatusCode::BAD_REQUEST, Some("это не картинка")));
    let (status, _) = send(&e.app, put_file("/api/albums/alb1/cover", Some(&token), "other", &cover)).await;
    assert_eq!(status, StatusCode::UNPROCESSABLE_ENTITY);
    let (status, body) = send(&e.app, put_file("/api/albums/alb1/cover", None, "file", &cover)).await;
    assert_eq!((status, body["detail"].as_str()), (StatusCode::UNAUTHORIZED, Some("нужен вход")));
    let (status, body) = send(&e.app, put_file("/api/albums/nope/cover", Some(&token), "file", &cover)).await;
    assert_eq!((status, body["detail"].as_str()), (StatusCode::NOT_FOUND, Some("Album not found")));
    let (status, body) = send(&e.app, put_file("/api/tracks/gone/cover", Some(&token), "file", &cover)).await;
    assert_eq!((status, body["detail"].as_str()), (StatusCode::NOT_FOUND, Some("Song not found")));

    // файлов альбома нет на диске: ничего не меняется
    let (status, body) = send(&e.app, put_file("/api/albums/alb1/cover", Some(&token), "file", &cover)).await;
    assert_eq!(status, StatusCode::NOT_FOUND);
    assert_eq!(body["detail"], "файл трека не найден: /music/A/B/02.mp3");
    assert_eq!(album_row(&e).await, None);

    // пустой альбом: картинка принимается, файлов 0
    let (status, body) = send(&e.app, put_file("/api/albums/empty/cover", Some(&token), "file", &cover)).await;
    assert_eq!((status, body), (StatusCode::OK, json!({ "files": 0 })));
}

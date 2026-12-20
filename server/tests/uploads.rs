//! Загрузки по частям: передача файлов (в том числе архивом), предварительный список,
//! дубли по снимку библиотеки, подтверждение и отмена. Сценарии — как в Python.

use std::{
    collections::HashMap,
    io::Write as _,
    path::PathBuf,
    time::Duration,
};

use axum::{
    body::Body,
    extract::Query,
    http::{Request, StatusCode},
    routing::get,
    Json, Router,
};
use flate2::{write::GzEncoder, Compression};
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

async fn fake_ping(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let salt = q.get("s").cloned().unwrap_or_default();
    let want = format!("{:x}", md5::compute(format!("secret{salt}")));
    let good = q.get("u").is_some_and(|u| u == "owner") && q.get("t").is_some_and(|t| *t == want);
    if good { ok(json!({})) } else { failed(40, "Wrong username or password") }
}

async fn fake_ok() -> Json<Value> {
    ok(json!({}))
}

struct Env {
    app: Router,
    state: AppState,
    library: PathBuf,
    dl_dir: PathBuf,
    _tmp: tempfile::TempDir,
}

async fn env() -> Env {
    let tmp = tempfile::tempdir().unwrap();
    let nd = Router::new()
        .route("/rest/ping", get(fake_ping))
        .route("/rest/startScan", get(fake_ok));
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let nd_url = format!("http://{}", listener.local_addr().unwrap());
    tokio::spawn(async move { axum::serve(listener, nd).await.unwrap() });

    let root = tmp.path().to_path_buf();
    let cfg = Config::from_lookup(|k| match k {
        "LIBRA_DATA_DIR" => Some(root.join("core").display().to_string()),
        "LIBRA_LIBRARY_DIR" => Some(root.join("library").display().to_string()),
        "LIBRA_UPLOAD_DIR" => Some(root.join("upload").display().to_string()),
        "LIBRA_NAVIDROME_URL" => Some(nd_url.clone()),
        "LIBRA_TIMEZONE" => Some("UTC".into()),
        _ => None,
    })
    .unwrap();
    cfg.ensure_dirs().unwrap();
    let library = cfg.library_dir.clone();
    let dl_dir = cfg.dl_dir.clone();
    let state = AppState::build(cfg).unwrap();
    Env { app: build_app(state.clone()), state, library, dl_dir, _tmp: tmp }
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
    let text = body.map(|v| v.to_string()).unwrap_or_default();
    b.body(Body::from(text)).unwrap()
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

fn tagged_mp3(title: &str, artists: &[&str], album: &str, album_artist: &str, track: u32) -> Vec<u8> {
    let tmp = tempfile::tempdir().unwrap();
    let path = tmp.path().join("song.mp3");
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
    set(tag, ItemKey::TrackNumber, &[track.to_string()]);
    file.save_to_path(&path, Default::default()).unwrap();
    drop(file);
    std::fs::read(&path).unwrap()
}

fn send_file(e: &Env, uid: &str, name: &str, token: &str, bytes: Vec<u8>) -> Request<Body> {
    // имя в query как у настоящего клиента; oneshot не кодирует пробелы сам — имена тестов простые
    let uri = format!("/api/uploads/{uid}/files?name={name}");
    let b = Request::builder().method("POST").uri(uri).header("authorization", format!("Bearer {token}"));
    let _ = e;
    b.body(Body::from(bytes)).unwrap()
}

/// Снимок с одним треком «Старый» группы «Группа» для сверки дублей.
fn seed_snapshot(e: &Env) {
    let root = e.state.cfg.data_dir.join("snapshot");
    let songs = json!([{
        "id": "s-old", "title": "Старый", "album": "Альбом", "albumId": "alb-old",
        "artist": "Группа", "artistId": "g1",
        "artists": [ { "id": "g1", "name": "Группа" } ],
        "albumArtists": [ { "id": "g1", "name": "Группа" } ],
        "displayAlbumArtist": "Группа", "track": 1, "duration": 10,
    }]);
    let raw = serde_json::to_vec(&songs).unwrap();
    let mut encoder = GzEncoder::new(Vec::new(), Compression::default());
    encoder.write_all(&raw).unwrap();
    let packed = encoder.finish().unwrap();
    std::fs::create_dir_all(root.join("v1")).unwrap();
    std::fs::write(root.join("v1/songs-0.json.gz"), packed).unwrap();
    std::fs::write(root.join("v1/albums.json.gz"), b"x").unwrap();
    std::fs::write(
        root.join("current.json"),
        json!({ "version": "v1", "stamp": "seed", "chunks": 1, "songs": 1, "albums": 0 }).to_string(),
    )
    .unwrap();
}

async fn wait_upload(e: &Env, token: &str, uid: &str, status: &str) -> Value {
    let mut last = Value::Null;
    for _ in 0..100 {
        let (s, body) = send(&e.app, get_req(&format!("/api/uploads/{uid}"), Some(token))).await;
        assert_eq!(s, StatusCode::OK, "{body}");
        last = body;
        if last["status"] == status {
            return last;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    panic!("не дождались статуса {status}: {last}");
}

#[tokio::test]
async fn preview_then_commit_with_zip_and_duplicates() {
    let e = env().await;
    seed_snapshot(&e);
    let token = login(&e).await;

    let one = tagged_mp3("Первый", &["Группа"], "Альбом", "Группа", 2);
    let two = tagged_mp3("Старый", &["Группа"], "Альбом", "Группа", 1);

    // архив pack.zip с CD/one.mp3 и cover.txt
    let pack = {
        let mut buf = Vec::new();
        {
            let mut writer = zip::ZipWriter::new(std::io::Cursor::new(&mut buf));
            let options: zip::write::FileOptions<'_, ()> = zip::write::FileOptions::default();
            writer.start_file("CD/one.mp3", options).unwrap();
            writer.write_all(&one).unwrap();
            writer.start_file("cover.txt", options).unwrap();
            writer.write_all("не музыка".as_bytes()).unwrap();
            writer.finish().unwrap();
        }
        buf
    };

    let (status, body) = send(&e.app, req("POST", "/api/uploads", Some(&token), None)).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    let uid = body["id"].as_str().unwrap().to_owned();
    assert_eq!(body["status"], "receiving");

    assert_eq!(send(&e.app, send_file(&e, &uid, &format!("../../{}", "two.mp3"), &token, two.clone())).await.0, StatusCode::OK);
    assert!(!e.dl_dir.parent().unwrap().join("two.mp3").exists(), "имя не выходит за папку загрузки");
    assert_eq!(send(&e.app, send_file(&e, &uid, "pack.zip", &token, pack)).await.0, StatusCode::OK);

    let (status, body) = send(&e.app, req("POST", &format!("/api/uploads/{uid}/scan"), Some(&token), None)).await;
    assert_eq!(status, StatusCode::OK, "{body}");

    let d = wait_upload(&e, &token, &uid, "ready").await;
    assert_eq!(d["total"], 2, "{d}");
    assert_eq!(d["other"], 1, "{d}");
    assert_eq!(d["duplicates"], 0, "{d}");
    let items = d["items"].as_array().unwrap();
    assert_eq!(items.len(), 2);
    assert_eq!((items[0]["track"].as_u64(), items[0]["title"].as_str(), items[0]["duplicate"].as_bool()), (Some(1), Some("Старый"), Some(false)), "{d}");
    assert_eq!((items[1]["track"].as_u64(), items[1]["title"].as_str(), items[1]["duplicate"].as_bool()), (Some(2), Some("Первый"), Some(false)), "{d}");
    assert!(!e.library.join("Группа").exists(), "до подтверждения в библиотеке ничего нет");

    // поздно присланный файл после scan — 409
    assert_eq!(send(&e.app, send_file(&e, &uid, "late.mp3", &token, b"x".to_vec())).await.0, StatusCode::CONFLICT);

    let (status, _) = send(&e.app, req("POST", &format!("/api/uploads/{uid}/commit"), Some(&token), Some(json!({ "compress": false })))).await;
    assert_eq!(status, StatusCode::OK);

    let mut done: Option<Value> = None;
    for _ in 0..100 {
        let (s, list) = send(&e.app, get_req("/api/downloads", Some(&token))).await;
        assert_eq!(s, StatusCode::OK, "{list}");
        if let Some(up) = list["uploads"].as_array().and_then(|a| a.iter().find(|u| u["id"] == uid).cloned()) {
            if up["status"] == "done" {
                done = Some(up);
                break;
            }
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    let done = done.expect("загрузка не завершилась");
    assert_eq!(done["done"], 2, "{done}");
    assert_eq!(done["failed"], 0, "{done}");
    let mut names: Vec<String> = std::fs::read_dir(e.library.join("Группа/Альбом"))
        .unwrap()
        .map(|en| en.unwrap().file_name().to_string_lossy().into_owned())
        .collect();
    names.sort();
    assert_eq!(names.len(), 2, "{names:?}");
    assert!(!e.dl_dir.join("uploads").join(&uid).exists());

    // файл без музыки: понятная ошибка; отмена убирает файлы; очистка завершённых
    let (_status, body) = send(&e.app, req("POST", "/api/uploads", Some(&token), None)).await;
    let bad = body["id"].as_str().unwrap().to_owned();
    assert_eq!(status, StatusCode::OK);
    send(&e.app, send_file(&e, &bad, "note.txt", &token, b"text".to_vec())).await;
    send(&e.app, req("POST", &format!("/api/uploads/{bad}/scan"), Some(&token), None)).await;
    let d = wait_upload(&e, &token, &bad, "failed").await;
    assert_eq!(d["error"], "аудиофайлов не найдено");

    let (_status, body) = send(&e.app, req("POST", "/api/uploads", Some(&token), None)).await;
    let keep = body["id"].as_str().unwrap().to_owned();
    let (status, _) = send(&e.app, req("DELETE", &format!("/api/uploads/{keep}"), Some(&token), None)).await;
    assert_eq!(status, StatusCode::OK);
    assert!(!e.dl_dir.join("uploads").join(&keep).exists());
    assert_eq!(send(&e.app, get_req(&format!("/api/uploads/{keep}"), Some(&token))).await.0, StatusCode::NOT_FOUND);

    let (status, _) = send(&e.app, req("DELETE", "/api/downloads/finished", Some(&token), None)).await;
    assert_eq!(status, StatusCode::OK);
    let (_, list) = send(&e.app, get_req("/api/downloads", Some(&token))).await;
    assert_eq!(list["uploads"].as_array().unwrap().len(), 0, "{list}");
}

#[tokio::test]
async fn single_upload_imports_files() {
    let e = env().await;
    let token = login(&e).await;
    let mp3 = tagged_mp3("Solo", &["Z"], "Al", "Z", 1);
    let boundary = "XBOUNDARYX";
    let mut body = format!(
        "--{boundary}\r\nContent-Disposition: form-data; name=\"files\"; filename=\"one.mp3\"\r\nContent-Type: audio/mpeg\r\n\r\n"
    )
    .into_bytes();
    body.extend_from_slice(&mp3);
    body.extend_from_slice(format!("\r\n--{boundary}--\r\n").as_bytes());
    let request = Request::builder()
        .method("POST")
        .uri("/api/upload")
        .header("authorization", format!("Bearer {token}"))
        .header("content-type", format!("multipart/form-data; boundary={boundary}"))
        .body(Body::from(body))
        .unwrap();
    let (status, response) = send(&e.app, request).await;
    assert_eq!(status, StatusCode::OK, "{response}");
    assert_eq!(response["results"][0]["ok"], true, "{response}");
    assert_eq!(response["results"][0]["path"], "Z/Al/01 Solo.mp3");
    assert!(e.library.join("Z/Al/01 Solo.mp3").exists());
}

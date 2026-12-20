//! Версия списка библиотеки: сборка частей, хэш содержимого, фоновая пересборка,
//! наложение обложек из реестра и сверка недоступных треков. Сценарии — как в Python.

use std::{
    collections::HashMap,
    path::PathBuf,
    sync::{Arc, Mutex},
    time::{Duration, SystemTime, UNIX_EPOCH},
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
struct FakeInner {
    songs: Vec<Value>,
    albums: Vec<Value>,
    count: i64,
    last_scan: String,
    scanning: bool,
}

#[derive(Clone)]
struct Fake {
    inner: Arc<Mutex<FakeInner>>,
}

async fn fake_ping(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let salt = q.get("s").cloned().unwrap_or_default();
    let want = format!("{:x}", md5::compute(format!("secret{salt}")));
    let good = q.get("u").is_some_and(|u| u == "owner") && q.get("t").is_some_and(|t| *t == want);
    if good { ok(json!({})) } else { failed(40, "Wrong username or password") }
}

async fn fake_song(State(f): State<Fake>, Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let id = q.get("id").map(String::as_str).unwrap_or("");
    match f.inner.lock().unwrap().songs.iter().find(|s| s["id"] == id) {
        Some(song) => ok(json!({ "song": song.clone() })),
        None => failed(70, "Song not found"),
    }
}

async fn fake_search(State(f): State<Fake>) -> Json<Value> {
    ok(json!({ "searchResult3": { "song": f.inner.lock().unwrap().songs.clone() } }))
}

async fn fake_albums(State(f): State<Fake>) -> Json<Value> {
    ok(json!({ "albumList2": { "album": f.inner.lock().unwrap().albums.clone() } }))
}

async fn fake_status(State(f): State<Fake>) -> Json<Value> {
    let inner = f.inner.lock().unwrap();
    ok(json!({ "scanStatus": { "count": inner.count, "lastScan": inner.last_scan, "scanning": inner.scanning } }))
}

struct Env {
    app: Router,
    state: AppState,
    library: PathBuf,
    fake: Fake,
    _tmp: tempfile::TempDir,
}

fn album(album_id: &str) -> Value {
    json!({ "id": album_id, "name": "Alb", "artist": "A", "artistId": "A", "coverArt": "cov-album",
        "songCount": 2, "duration": 100, "year": 2020, "genre": "Rock", "created": "2020-01-01" })
}

fn song(id: &str, title: &str, rel: &str) -> Value {
    json!({
        "id": id, "title": title, "album": "Alb", "albumId": "alb1", "artist": "A", "artistId": "A",
        "artists": [ { "id": "A", "name": "A" } ], "albumArtists": [ { "id": "A", "name": "A" } ],
        "displayAlbumArtist": "A", "track": 1, "discNumber": 1, "year": 2020, "genre": "Rock",
        "duration": 50, "bitRate": 320, "suffix": "mp3", "contentType": "audio/mpeg", "size": 1000,
        "coverArt": "cov-s1", "created": "2020-01-01", "path": format!("/music/{rel}"),
        "starred": "2020-01-01T00:00:00Z",
    })
}

async fn env_with(inner: FakeInner) -> Env {
    let tmp = tempfile::tempdir().unwrap();
    let fake = Fake { inner: Arc::new(Mutex::new(inner)) };
    let nd = Router::new()
        .route("/rest/ping", get(fake_ping))
        .route("/rest/getSong", get(fake_song))
        .route("/rest/search3", get(fake_search))
        .route("/rest/getAlbumList2", get(fake_albums))
        .route("/rest/getScanStatus", get(fake_status))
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
        "LIBRA_TIMEZONE" => Some("UTC".into()),
        _ => None,
    })
    .unwrap();
    cfg.ensure_dirs().unwrap();
    let library = cfg.library_dir.clone();
    let state = AppState::build(cfg).unwrap();
    Env { app: build_app(state.clone()), state, library, fake, _tmp: tmp }
}

fn base_inner() -> FakeInner {
    FakeInner {
        songs: vec![song("s1", "One", "A/Alb/01 One.mp3")],
        albums: vec![album("alb1")],
        count: 1,
        last_scan: "scan1".into(),
        scanning: false,
    }
}

async fn send(app: &Router, req: Request<Body>) -> (StatusCode, Value) {
    let resp = app.clone().oneshot(req).await.unwrap();
    let (parts, body) = resp.into_parts();
    let bytes = body.collect().await.unwrap().to_bytes();
    (parts.status, serde_json::from_slice(&bytes).unwrap_or(Value::Null))
}

fn get_req(uri: &str, token: Option<&str>) -> Request<Body> {
    let mut b = Request::builder().uri(uri);
    if let Some(t) = token {
        b = b.header("authorization", format!("Bearer {t}"));
    }
    b.body(Body::empty()).unwrap()
}

async fn login(e: &Env) -> String {
    let r = Request::builder()
        .method("POST")
        .uri("/api/auth/login")
        .header("content-type", "application/json")
        .body(Body::from(json!({ "username": "owner", "password": "secret" }).to_string()))
        .unwrap();
    let (status, body) = send(&e.app, r).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    body["token"].as_str().unwrap().to_string()
}

async fn version(e: &Env, token: &str) -> Value {
    let (status, body) = send(&e.app, get_req("/api/library/version", Some(token))).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    body
}

/// Дождаться версии с заданной меткой сканирования (фоновая сборка могла стартовать).
async fn wait_stamp(e: &Env, token: &str, stamp_part: &str) -> Value {
    let mut last = Value::Null;
    for _ in 0..100 {
        last = version(e, token).await;
        let done = last["stamp"].as_str().is_some_and(|s| s.contains(stamp_part)) && last.get("building").is_none();
        if done {
            return last;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    panic!("не дождались метки {stamp_part}: {last}");
}

fn set_mtime(path: &std::path::Path, secs: u64) {
    let file = std::fs::OpenOptions::new().write(true).open(path).unwrap();
    file.set_times(std::fs::FileTimes::new().set_modified(UNIX_EPOCH + Duration::from_secs(secs))).unwrap();
}

async fn fetch_part(e: &Env, token: &str, version: &str, name: &str) -> Value {
    let resp = e
        .app
        .clone()
        .oneshot(get_req(&format!("/api/library/snapshot/{version}/{name}"), Some(token)))
        .await
        .unwrap();
    assert_eq!(resp.status(), StatusCode::OK);
    let bytes = resp.into_body().collect().await.unwrap().to_bytes();
    use std::io::Read as _;
    let mut raw = Vec::new();
    flate2::read::GzDecoder::new(&bytes[..]).read_to_end(&mut raw).unwrap();
    serde_json::from_slice(&raw).unwrap()
}

#[tokio::test]
async fn version_is_content_hash_and_parts_have_no_paths() {
    let e = env_with(base_inner()).await;
    let dir = e.library.join("A/Alb");
    std::fs::create_dir_all(&dir).unwrap();
    std::fs::write(dir.join("01 One.mp3"), include_bytes!("fixtures/silence.mp3")).unwrap();
    set_mtime(&dir.join("01 One.mp3"), 1_000_000_000);
    // обложка альбома в реестре перекрывает coverArt Navidrome
    e.state
        .db
        .call(|c| {
            c.execute(
                "INSERT INTO art_albums(folder, art, mode, updated_at) VALUES ('A/Alb','art123','shared',1)",
                [],
            )?;
            Ok(())
        })
        .await
        .unwrap();
    let token = login(&e).await;
    assert_eq!(send(&e.app, get_req("/api/library/version", None)).await.0, StatusCode::UNAUTHORIZED);

    let v1 = version(&e, &token).await;
    assert_eq!(v1["songs"], 1);
    assert_eq!(v1["chunks"], 1);
    assert_eq!(v1["version"].as_str().unwrap().len(), 20);
    let part = fetch_part(&e, &token, v1["version"].as_str().unwrap(), "songs-0.json.gz").await;
    assert_eq!(part[0]["title"], "One");
    assert!(part[0].get("path").is_none(), "{part}");
    assert_eq!(part[0]["coverArt"], "art123");
    assert_eq!(part[0]["fileDate"], "2001-09-09");
    assert!(part[0].get("starred").is_none(), "поля вне списка не попадают: {part}");
    let albums = fetch_part(&e, &token, v1["version"].as_str().unwrap(), "albums.json.gz").await;
    assert_eq!(albums[0]["coverArt"], "art123");

    // другое сканирование с тем же содержимым — та же версия; scanning — building: true
    {
        let mut inner = e.fake.inner.lock().unwrap();
        inner.last_scan = "scan2".into();
        inner.scanning = true;
    }
    let during = version(&e, &token).await;
    assert_eq!(during["building"], true);
    assert_eq!(during["version"], v1["version"]);
    {
        let mut inner = e.fake.inner.lock().unwrap();
        inner.scanning = false;
    }
    let again = wait_stamp(&e, &token, "scan2").await;
    assert_eq!(again["version"], v1["version"]);

    // новый трек меняет версию
    std::fs::write(dir.join("02 Two.mp3"), include_bytes!("fixtures/silence.mp3")).unwrap();
    {
        let mut inner = e.fake.inner.lock().unwrap();
        inner.songs.push(song("s2", "Two", "A/Alb/02 Two.mp3"));
        inner.count = 2;
        inner.last_scan = "scan3".into();
    }
    let v2 = wait_stamp(&e, &token, "scan3").await;
    assert_ne!(v2["version"], v1["version"]);
    assert_eq!(v2["songs"], 2);
}

#[tokio::test]
async fn removed_track_becomes_unavailable_after_rebuild() {
    let e = env_with(base_inner()).await;
    let dir = e.library.join("A/Alb");
    std::fs::create_dir_all(&dir).unwrap();
    std::fs::write(dir.join("01 One.mp3"), include_bytes!("fixtures/silence.mp3")).unwrap();
    let token = login(&e).await;
    let _ = version(&e, &token).await;

    // событие прослушивания этого трека есть; потом трек пропал из библиотеки
    e.state
        .db
        .call(|c| {
            c.execute(
                "INSERT INTO play_events(id, username, track_id, duration_ms, listened_ms, started_at, ended_at) \
                 VALUES ('ev1','owner','s1',100000,100000,0,100000)",
                [],
            )?;
            Ok(())
        })
        .await
        .unwrap();
    {
        let mut inner = e.fake.inner.lock().unwrap();
        inner.songs.clear();
        inner.count = 0;
        inner.last_scan = "scan-gone".into();
    }
    let _ = wait_stamp(&e, &token, "scan-gone").await;
    let unavailable: Vec<String> = e
        .state
        .db
        .call(|c| {
            let mut stmt = c.prepare("SELECT track_id FROM unavailable_tracks")?;
            let rows = stmt.query_map([], |r| r.get::<_, String>(0))?;
            rows.collect::<rusqlite::Result<Vec<_>>>()
        })
        .await
        .unwrap();
    assert_eq!(unavailable, ["s1"]);
    let initialized: Option<String> = e
        .state
        .db
        .call(|c| {
            Ok(c.query_row("SELECT value FROM stats_library_state WHERE key='initialized'", [], |r| {
                r.get::<_, String>(0)
            })
            .ok())
        })
        .await
        .unwrap();
    assert_eq!(initialized.as_deref(), Some("1"));
}

#[tokio::test]
async fn external_tags_override_file_and_snapshot() {
    let e = env_with(base_inner()).await;
    let dir = e.library.join("A/Alb");
    std::fs::create_dir_all(&dir).unwrap();
    std::fs::write(dir.join("01 One.mp3"), include_bytes!("fixtures/silence.mp3")).unwrap();
    let external = json!({
        "title": "External", "artists": ["Ext Artist"], "album": "Ext Album",
        "album_artist": "Ext Album Artist", "album_artists": [], "track": 7, "disc": 0,
        "year": 1999, "genre": "ExtGenre", "has_cover": false, "duration_ms": 50000,
    });
    e.state
        .db
        .call(move |c| {
            c.execute(
                "INSERT INTO tracks_meta(rel_path, tags, updated_at) VALUES ('A/Alb/01 One.mp3', ?1, 0)",
                [external.to_string()],
            )?;
            Ok(())
        })
        .await
        .unwrap();
    let token = login(&e).await;

    // чтение тегов трека идёт из внешнего хранилища, файл не тронут
    let (status, body) = send(&e.app, get_req("/api/tracks/s1/tags", Some(&token))).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    assert_eq!(body["tags"]["title"], "External");
    assert_eq!(body["tags"]["artists"], json!(["Ext Artist"]));

    // снимок тоже показывает внешние метаданные вместо показаний Navidrome из файла
    let v = version(&e, &token).await;
    let part = fetch_part(&e, &token, v["version"].as_str().unwrap(), "songs-0.json.gz").await;
    assert_eq!(part[0]["title"], "External");
    assert_eq!(part[0]["album"], "Ext Album");
    assert_eq!(part[0]["artist"], "Ext Artist");
    assert_eq!(part[0]["artists"][0]["name"], "Ext Artist");
    assert_eq!(part[0]["track"], 7);
    assert_eq!(part[0]["year"], 1999);
    assert_eq!(part[0]["genre"], "ExtGenre");
    let albums = fetch_part(&e, &token, v["version"].as_str().unwrap(), "albums.json.gz").await;
    assert_eq!(albums[0]["name"], "Ext Album");
    assert_eq!(albums[0]["artist"], "Ext Album Artist");
    assert_eq!(albums[0]["year"], 1999);
}

// время нужно только для set_mtime через SystemTime в сигнатурах выше
#[allow(dead_code)]
fn _unused(_t: SystemTime) {}

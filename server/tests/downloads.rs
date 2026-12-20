//! Скачивание по ссылкам и подписки через поддельный бот music-dl:
//! очередь заданий, callback с токеном, раскладка файлов, подписки и опрос.

use std::{
    collections::HashMap,
    path::PathBuf,
    sync::{Arc, Mutex},
    time::Duration,
};

use axum::{
    body::Body,
    extract::{Path as AxumPath, Query, State},
    http::{Request, StatusCode},
    routing::{delete, get, post},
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

async fn fake_ping(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let salt = q.get("s").cloned().unwrap_or_default();
    let want = format!("{:x}", md5::compute(format!("secret{salt}")));
    let good = q.get("u").is_some_and(|u| u == "owner") && q.get("t").is_some_and(|t| *t == want);
    if good { ok(json!({})) } else { failed(40, "Wrong username or password") }
}

async fn fake_ok() -> Json<Value> {
    ok(json!({}))
}

async fn fake_status() -> Json<Value> {
    ok(json!({ "scanStatus": { "count": 0, "lastScan": "x", "scanning": false } }))
}

async fn fake_search() -> Json<Value> {
    ok(json!({ "searchResult3": { "song": [] } }))
}

async fn fake_albums() -> Json<Value> {
    ok(json!({ "albumList2": { "album": [] } }))
}

#[derive(Default)]
struct BotInner {
    files_by_url: HashMap<String, Vec<(String, Vec<u8>)>>,
    jobs: HashMap<String, Vec<(String, Vec<u8>)>>,
    deleted: Vec<String>,
    releases: Value,
    release_infos: HashMap<String, Value>,
    counter: usize,
}

#[derive(Clone)]
struct Bot {
    inner: Arc<Mutex<BotInner>>,
}

async fn bot_submit(State(bot): State<Bot>, Json(body): Json<Value>) -> Json<Value> {
    let url = body["url"].as_str().unwrap_or("").to_owned();
    let mut inner = bot.inner.lock().unwrap();
    inner.counter += 1;
    let id = format!("remote{}", inner.counter);
    let files = inner.files_by_url.get(&url).cloned().unwrap_or_default();
    inner.jobs.insert(id.clone(), files);
    Json(json!({ "id": id }))
}

async fn bot_files(State(bot): State<Bot>, AxumPath(job): AxumPath<String>) -> Json<Value> {
    let inner = bot.inner.lock().unwrap();
    let names: Vec<String> = inner
        .jobs
        .get(&job)
        .map(|files| files.iter().map(|(n, _)| n.clone()).collect())
        .unwrap_or_default();
    Json(json!({ "files": names }))
}

async fn bot_file(
    State(bot): State<Bot>,
    AxumPath((job, name)): AxumPath<(String, String)>,
) -> Result<Vec<u8>, StatusCode> {
    let inner = bot.inner.lock().unwrap();
    match inner.jobs.get(&job).and_then(|files| files.iter().find(|(n, _)| *n == name)) {
        Some((_, bytes)) => Ok(bytes.clone()),
        None => Err(StatusCode::NOT_FOUND),
    }
}

async fn bot_delete(State(bot): State<Bot>, AxumPath(job): AxumPath<String>) -> Json<Value> {
    bot.inner.lock().unwrap().deleted.push(job);
    Json(json!({}))
}

async fn bot_releases(State(bot): State<Bot>, Json(_body): Json<Value>) -> Json<Value> {
    Json(bot.inner.lock().unwrap().releases.clone())
}

async fn bot_release_info(State(bot): State<Bot>, Json(body): Json<Value>) -> Json<Value> {
    let url = body["url"].as_str().unwrap_or("");
    let inner = bot.inner.lock().unwrap();
    Json(inner.release_infos.get(url).cloned().unwrap_or_else(|| json!({ "date": "", "tracks": [] })))
}

struct Env {
    app: Router,
    state: AppState,
    library: PathBuf,
    bot: Bot,
    _tmp: tempfile::TempDir,
}

fn tagged_mp3(title: &str, artist: &str, album: &str, track: u32) -> Vec<u8> {
    let tmp = tempfile::tempdir().unwrap();
    let path = tmp.path().join("song.mp3");
    std::fs::write(&path, include_bytes!("fixtures/silence.mp3")).unwrap();
    let mut file = Probe::open(&path).unwrap().guess_file_type().unwrap().read().unwrap();
    if file.primary_tag().is_none() {
        file.insert_tag(lofty::tag::Tag::new(file.primary_tag_type()));
    }
    let tag = file.primary_tag_mut().unwrap();
    for (key, value) in [
        (ItemKey::TrackTitle, title.to_string()),
        (ItemKey::TrackArtist, artist.to_string()),
        (ItemKey::AlbumTitle, album.to_string()),
        (ItemKey::TrackNumber, track.to_string()),
    ] {
        tag.remove_key(key);
        tag.push(TagItem::new(key, ItemValue::Text(value)));
    }
    file.save_to_path(&path, Default::default()).unwrap();
    drop(file);
    std::fs::read(&path).unwrap()
}

async fn env_with(downloads_enabled: bool) -> Env {
    let tmp = tempfile::tempdir().unwrap();
    let bot = Bot { inner: Arc::new(Mutex::new(BotInner::default())) };

    let bot_router = Router::new()
        .route("/api/v1/jobs", post(bot_submit))
        .route("/api/v1/jobs/{job}/files", get(bot_files))
        .route("/api/v1/jobs/{job}/files/{name}", get(bot_file))
        .route("/api/v1/jobs/{job}", delete(bot_delete))
        .route("/api/v1/releases", post(bot_releases))
        .route("/api/v1/release-info", post(bot_release_info))
        .with_state(bot.clone());
    let bot_listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let bot_url = format!("http://{}", bot_listener.local_addr().unwrap());
    tokio::spawn(async move { axum::serve(bot_listener, bot_router).await.unwrap() });

    let nd = Router::new()
        .route("/rest/ping", get(fake_ping))
        .route("/rest/startScan", get(fake_ok))
        .route("/rest/getScanStatus", get(fake_status))
        .route("/rest/search3", get(fake_search))
        .route("/rest/getAlbumList2", get(fake_albums));
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let nd_url = format!("http://{}", listener.local_addr().unwrap());
    tokio::spawn(async move { axum::serve(listener, nd).await.unwrap() });

    let root = tmp.path().to_path_buf();
    let cfg = Config::from_lookup(|k| match k {
        "LIBRA_DATA_DIR" => Some(root.join("core").display().to_string()),
        "LIBRA_LIBRARY_DIR" => Some(root.join("library").display().to_string()),
        "LIBRA_UPLOAD_DIR" => Some(root.join("upload").display().to_string()),
        "LIBRA_NAVIDROME_URL" => Some(nd_url.clone()),
        "LIBRA_LINK_DOWNLOADS_ENABLED" => Some(if downloads_enabled { "true".into() } else { "false".into() }),
        "LIBRA_MUSICDL_URL" => Some(bot_url.clone()),
        "LIBRA_MUSICDL_TOKEN" => Some("test-token".into()),
        "LIBRA_TIMEZONE" => Some("UTC".into()),
        _ => None,
    })
    .unwrap();
    cfg.ensure_dirs().unwrap();
    let library = cfg.library_dir.clone();
    let state = AppState::build(cfg).unwrap();
    Env { app: build_app(state.clone()), state, library, bot, _tmp: tmp }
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

async fn downloads_list(e: &Env, token: &str) -> Value {
    let (status, body) = send(&e.app, get_req("/api/downloads", Some(token))).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    body
}

async fn wait_downloads(e: &Env, token: &str, what: &str, pred: impl Fn(&Value) -> bool) -> Value {
    let mut last = Value::Null;
    for _ in 0..100 {
        last = downloads_list(e, token).await;
        if pred(&last) {
            return last;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    panic!("не дождались {what}: {last}");
}

async fn job_token(e: &Env, jid: &str) -> String {
    let jid = jid.to_owned();
    e.state
        .db
        .call(move |c| c.query_row("SELECT token FROM dl_jobs WHERE id=?1", [&jid], |r| r.get::<_, String>(0)))
        .await
        .unwrap()
}

#[tokio::test]
async fn download_flow_through_musicdl_callback() {
    let e = env_with(true).await;
    let url = "https://music.youtube.com/watch?v=abc";
    {
        let mut inner = e.bot.inner.lock().unwrap();
        inner.files_by_url.insert(url.to_string(), vec![("01 One.mp3".into(), tagged_mp3("One", "A", "Al", 1))]);
    }
    let token = login(&e).await;

    let (status, body) = send(&e.app, req("POST", "/api/downloads", Some(&token), Some(json!({ "url": "https://example.com/x" })))).await;
    assert_eq!(status, StatusCode::BAD_REQUEST, "{body}");
    assert!(body["detail"].as_str().unwrap().contains("поддерживаются"), "{body}");

    let (status, body) = send(&e.app, req("POST", "/api/downloads", Some(&token), Some(json!({ "url": url })))).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    assert_eq!(body["status"], "queued");
    let jid = body["id"].as_str().unwrap().to_owned();
    let saved_token = job_token(&e, &jid).await;
    wait_bot_job(&e, "remote1").await;

    // неверный токен callback — 403, правильный токен обычного задания нет
    let (status, _) = send(
        &e.app,
        req("POST", &format!("/api/internal/downloads/{jid}"), None, Some(json!({ "token": "wrong", "status": "finished", "id": "remote1" }))),
    )
    .await;
    assert_eq!(status, StatusCode::FORBIDDEN);

    let (status, body) = send(
        &e.app,
        req(
            "POST",
            &format!("/api/internal/downloads/{jid}"),
            None,
            Some(json!({ "token": saved_token, "status": "finished", "id": "remote1", "title": "One", "done": 1, "total": 1 })),
        ),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "{body}");

    let list = wait_downloads(&e, &token, "done", |v| {
        v["jobs"].as_array().is_some_and(|jobs| jobs.iter().any(|j| j["status"] == "done"))
    })
    .await;
    let job = list["jobs"].as_array().unwrap().iter().find(|j| j["id"] == jid).unwrap().clone();
    assert_eq!(job["done"], 1, "{job}");
    assert!(e.library.join("A/Al/01 One.mp3").exists());
    assert_eq!(e.bot.inner.lock().unwrap().deleted, ["remote1"]);

    // повторная закачка того же — дубль при раскладке, задание всё равно done со skipped
    let (status, body) = send(&e.app, req("POST", "/api/downloads", Some(&token), Some(json!({ "url": url })))).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    let jid2 = body["id"].as_str().unwrap().to_owned();
    let token2 = job_token(&e, &jid2).await;
    wait_bot_job(&e, "remote2").await;
    send(
        &e.app,
        req(
            "POST",
            &format!("/api/internal/downloads/{jid2}"),
            None,
            Some(json!({ "token": token2, "status": "finished", "id": "remote2", "done": 1, "total": 1 })),
        ),
    )
    .await;
    let list2 = wait_downloads(&e, &token, "second done", |v| {
        v["jobs"].as_array().is_some_and(|jobs| jobs.iter().filter(|j| j["status"] == "done").count() >= 2)
    })
    .await;
    let job2 = list2["jobs"].as_array().unwrap().iter().find(|j| j["id"] == jid2).unwrap().clone();
    assert_eq!(job2["skipped"], 1, "{job2}");
}

#[tokio::test]
async fn subscriptions_baseline_then_new_release_enqueued() {
    let e = env_with(true).await;
    let sub_url = "https://music.youtube.com/channel/UC123";
    let album_url = "https://music.youtube.com/album/BB";
    let yesterday = {
        let ts = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_secs() as i64
            - 86400;
        chrono::DateTime::from_timestamp(ts, 0).unwrap().format("%Y-%m-%d").to_string()
    };
    {
        let mut inner = e.bot.inner.lock().unwrap();
        inner.releases = json!({ "title": "Author", "entries": [
            { "id": "r1", "url": "https://music.youtube.com/album/AA", "title": "Old" },
        ] });
        inner.release_infos.insert(album_url.to_string(), json!({ "date": yesterday, "tracks": [] }));
    }
    let token = login(&e).await;

    let (status, body) = send(
        &e.app,
        req("POST", "/api/subscriptions", Some(&token), Some(json!({ "url": "https://music.youtube.com/watch?v=x" }))),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST, "{body}");

    let (status, body) = send(
        &e.app,
        req("POST", "/api/subscriptions", Some(&token), Some(json!({ "url": sub_url, "backfill": false }))),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "{body}");
    let sid = body["id"].as_str().unwrap().to_owned();
    assert_eq!(body["title"], sub_url);

    // дубль подписки запрещён
    let (status, body) = send(
        &e.app,
        req("POST", "/api/subscriptions", Some(&token), Some(json!({ "url": sub_url }))),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST, "{body}");
    assert!(body["detail"].as_str().unwrap().contains("уже есть"), "{body}");

    // первая проверка — база: ничего не качается, ready=true
    let list = wait_downloads(&e, &token, "baseline", |v| {
        v["subscriptions"].as_array().is_some_and(|s| s.iter().any(|x| x["id"] == sid && x["ready"] == true))
    })
    .await;
    assert!(list["jobs"].as_array().unwrap().is_empty(), "{list}");

    // появился новый релиз — опрос ставит его в очередь загрузок
    {
        let mut inner = e.bot.inner.lock().unwrap();
        inner.releases = json!({ "title": "Author", "entries": [
            { "id": "r1", "url": "https://music.youtube.com/album/AA", "title": "Old" },
            { "id": "r2", "url": album_url, "title": "New" },
        ] });
    }
    let (status, body) = send(&e.app, req("POST", "/api/subscriptions/poll", Some(&token), None)).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    assert_eq!(body["polled"], 1);
    let list = wait_downloads(&e, &token, "new job", |v| {
        v["jobs"].as_array().is_some_and(|jobs| jobs.iter().any(|j| j["url"] == album_url))
    })
    .await;
    assert!(list["jobs"].as_array().unwrap().iter().any(|j| j["url"] == album_url), "{list}");

    // правка ссылки и удаление
    let new_sub_url = "https://vk.com/artist/author1";
    let (status, body) = send(
        &e.app,
        req("PATCH", &format!("/api/subscriptions/{sid}"), Some(&token), Some(json!({ "url": new_sub_url }))),
    )
    .await;
    assert_eq!(status, StatusCode::OK, "{body}");
    assert_eq!(body["url"], new_sub_url);
    assert_eq!(body["title"], new_sub_url);

    let (status, body) = send(&e.app, req("DELETE", &format!("/api/subscriptions/{sid}"), Some(&token), None)).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    let list = downloads_list(&e, &token).await;
    assert!(list["subscriptions"].as_array().unwrap().is_empty());
}

#[tokio::test]
async fn downloads_disabled_reports_not_configured() {
    let e = env_with(false).await;
    let token = login(&e).await;
    let list = downloads_list(&e, &token).await;
    assert_eq!(list["link_downloads"], false);
    assert!(list["jobs"].as_array().unwrap().is_empty());
    let (status, body) = send(
        &e.app,
        req("POST", "/api/downloads", Some(&token), Some(json!({ "url": "https://music.youtube.com/watch?v=abc" }))),
    )
    .await;
    assert_eq!(status, StatusCode::SERVICE_UNAVAILABLE, "{body}");
}

async fn wait_bot_job(e: &Env, remote: &str) {
    for _ in 0..100 {
        if e.bot.inner.lock().unwrap().jobs.contains_key(remote) {
            return;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    panic!("бот не получил задание {remote}");
}

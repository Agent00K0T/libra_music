//! Сквозные тесты: настоящий Router, поддельный Navidrome и поддельный «старый сервер» на локальных портах.

use std::collections::HashMap;

use axum::{
    body::Body,
    extract::Query,
    http::{Method, Request, StatusCode, Uri},
    routing::get,
    Json, Router,
};
use http_body_util::BodyExt;
use libra_server::{
    build_app,
    config::Config,
    db::{has_column, Db},
    state::AppState,
};
use serde_json::{json, Value};
use tower::ServiceExt;

/// Минимальный Subsonic: пользователь owner / пароль secret.
async fn fake_ping(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let salt = q.get("s").cloned().unwrap_or_default();
    let want = format!("{:x}", md5::compute(format!("secret{salt}")));
    let ok = q.get("u").map(|u| u == "owner").unwrap_or(false)
        && q.get("t").map(|t| *t == want).unwrap_or(false);
    if ok {
        Json(json!({ "subsonic-response": { "status": "ok", "version": "1.16.1" } }))
    } else {
        Json(json!({ "subsonic-response": { "status": "failed",
            "error": { "code": 40, "message": "Wrong username or password" } } }))
    }
}

async fn fake_scan(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    if q.get("fullScan").map(String::as_str) == Some("true") {
        Json(json!({"subsonic-response":{"status":"failed", "error":{"code":0,"message":"уже сканируется"}}}))
    } else {
        Json(json!({"subsonic-response":{"status":"ok"}}))
    }
}

async fn fake_album(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let songs: Vec<_> = (0..101).map(|i| json!({"id":format!("song-{i}")})).collect();
    if q.get("id").map(String::as_str) != Some("album") {
        return Json(json!({"subsonic-response":{"status":"failed", "error":{"code":70,"message":"нет альбома"}}}));
    }
    Json(json!({"subsonic-response":{"status":"ok", "album":{"song":songs}}}))
}

async fn fake_star(Query(q): Query<Vec<(String, String)>>) -> Json<Value> {
    let ids = q.iter().filter(|(k, _)| k == "id").count();
    assert!(ids == 100 || ids == 1);
    Json(json!({"subsonic-response":{"status":"ok"}}))
}

async fn fake_song(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let path = if q.get("id").map(String::as_str) == Some("unsafe") { "/music/../outside.mp3" } else { "/music/sample.mp3" };
    Json(json!({"subsonic-response":{"status":"ok","song":{"id":"song","path":path}}}))
}

async fn fake_artist(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let albums = if q.get("id").map(String::as_str) == Some("empty") { json!([]) } else { json!([{"name":"Later", "year":2024,"coverArt":"late"},{"name":"Early", "year":2000,"coverArt":"early"}]) };
    Json(json!({"subsonic-response":{"status":"ok","artist":{"name":"Example", "album":albums}}}))
}

async fn fake_search() -> Json<Value> { Json(json!({"subsonic-response":{"status":"ok","searchResult3":{"song":[]}}})) }

async fn fake_media_image() -> ([(axum::http::HeaderName, &'static str); 1], Vec<u8>) {
    let mut bytes = std::io::Cursor::new(Vec::new());
    image::DynamicImage::ImageRgb8(image::RgbImage::from_pixel(8,8,image::Rgb([1,2,3]))).write_to(&mut bytes,image::ImageFormat::Png).unwrap();
    ([(axum::http::header::CONTENT_TYPE,"image/png")],bytes.into_inner())
}

async fn fake_media_video() -> ([(axum::http::HeaderName, &'static str); 1], &'static [u8]) {
    ([(axum::http::header::CONTENT_TYPE,"video/mp4")],include_bytes!("fixtures/clip.mp4"))
}

async fn fake_cover(Query(q): Query<HashMap<String, String>>) -> ([(axum::http::HeaderName, &'static str); 1], Vec<u8>) {
    let data = if q.get("id").is_none_or(|id| id.is_empty() || id == "missing") { b"placeholder".to_vec() } else {
        let mut bytes = std::io::Cursor::new(Vec::new());
        image::DynamicImage::ImageRgb8(image::RgbImage::from_pixel(200,100,image::Rgb([30,60,90]))).write_to(&mut bytes,image::ImageFormat::Png).unwrap();
        bytes.into_inner()
    };
    ([(axum::http::header::CONTENT_TYPE, "image/png")],data)
}

async fn fake_itunes(Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    assert_eq!(q.get("term").map(String::as_str), Some("test"));
    match q.get("entity").map(String::as_str) {
        Some("musicArtist") => Json(json!({"results":[{"artistName":"Artist","artistLinkUrl":"https://music.apple.com/artist/1?x=y"}]})),
        Some("album") => Json(json!({"results":[{"collectionId":1,"collectionName":"Album","artistName":"Artist","trackCount":2,"releaseDate":"2025-01-01","artworkUrl100":"https://x/100x100bb.jpg","collectionViewUrl":"https://music.apple.com/a?i=1"}]})),
        Some("song") => Json(json!({"results":[{"collectionId":1}, {"collectionId":2,"collectionName":"Second"}]})),
        _ => panic!("неожиданный тип поиска"),
    }
}

async fn serve(app: Router) -> String {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(listener, app).await.unwrap();
    });
    format!("http://{addr}")
}

async fn legacy_echo(method: Method, uri: Uri, body: String) -> Json<Value> {
    Json(json!({ "legacy": true, "method": method.as_str(), "uri": uri.to_string(), "body": body }))
}

struct Env {
    app: Router,
    state: AppState,
    _tmp: tempfile::TempDir,
}

async fn env_with(legacy: Option<String>) -> Env {
    env_with_plugins(legacy, "").await
}

async fn env_with_plugins(legacy: Option<String>, enabled: &str) -> Env {
    let tmp = tempfile::tempdir().unwrap();
    let nd_url = serve(Router::new().route("/rest/ping", get(fake_ping)).route("/rest/startScan", get(fake_scan)).route("/rest/getAlbum", get(fake_album)).route("/rest/getSong", get(fake_song)).route("/rest/getArtist", get(fake_artist)).route("/rest/search3", get(fake_search)).route("/rest/getCoverArt", get(fake_cover)).route("/rest/star", get(fake_star)).route("/itunes", get(fake_itunes)).route("/image",get(fake_media_image)).route("/video.mp4",get(fake_media_video))).await;
    let root = tmp.path().to_path_buf();
    let cfg = Config::from_lookup(|k| match k {
        "LIBRA_DATA_DIR" => Some(root.join("core").display().to_string()),
        "LIBRA_LIBRARY_DIR" => Some(root.join("library").display().to_string()),
        "LIBRA_UPLOAD_DIR" => Some(root.join("upload").display().to_string()),
        "LIBRA_NAVIDROME_URL" => Some(nd_url.clone()),
        "LIBRA_ITUNES_SEARCH_URL" => Some(format!("{nd_url}/itunes")),
        "LIBRA_SERVER_PLUGINS" => Some(enabled.to_owned()),
        "LIBRA_LEGACY_URL" => legacy.clone(),
        _ => None,
    })
    .unwrap();
    cfg.ensure_dirs().unwrap();
    let state = AppState::build(cfg).unwrap();
    Env {
        app: build_app(state.clone()),
        state,
        _tmp: tmp,
    }
}

async fn env() -> Env {
    env_with(None).await
}

async fn env_apple() -> Env {
    let e = env_with_plugins(None,"apple").await;
    let dir = e.state.cfg.plugin_dir.join("apple");
    tokio::fs::create_dir_all(&dir).await.unwrap();
    std::os::unix::fs::symlink(env!("CARGO_BIN_EXE_libra-apple-plugin"),dir.join("libra-apple-plugin")).unwrap();
    tokio::fs::write(dir.join("plugin.json"),include_bytes!("../plugins/apple/plugin.json")).await.unwrap();
    e
}

#[tokio::test]
async fn python_plugin_runs_through_language_independent_protocol() {
    let e = env_with_plugins(None,"sample").await;
    let token = login(&e).await;
    let dir = e.state.cfg.plugin_dir.join("sample");
    tokio::fs::create_dir_all(&dir).await.unwrap();
    tokio::fs::write(dir.join("plugin.py"),include_bytes!("fixtures/plugin_echo.py")).await.unwrap();
    tokio::fs::write(dir.join("plugin.json"),json!({"id":"sample","type":"common","protocol":1,"server":{"command":["python3","plugin.py"],"capabilities":["echo"]},"clients":{"android":{},"linux":{}}}).to_string()).await.unwrap();
    let request = |uri: &str, auth: bool| {
        let mut b = Request::builder().method("POST").uri(uri).header("content-type","application/json");
        if auth { b = b.header("authorization",format!("Bearer {token}")); }
        b.body(Body::from(json!({"text":"Привет"}).to_string())).unwrap()
    };
    assert_eq!(send(&e.app,request("/api/plugins/sample/echo",false)).await.0,StatusCode::UNAUTHORIZED);
    let (status,result) = send(&e.app,request("/api/plugins/sample/echo",true)).await;
    assert_eq!(status,StatusCode::OK);
    assert_eq!(result,json!({"method":"echo","input":{"text":"Привет"},"user":"owner","secret_visible":false}));
    assert_eq!(send(&e.app,request("/api/plugins/sample/not-allowed",true)).await.0,StatusCode::SERVICE_UNAVAILABLE);
    assert_eq!(send(&e.app,request("/api/plugins/disabled/echo",true)).await.0,StatusCode::SERVICE_UNAVAILABLE);
    let (status,catalog) = send(&e.app,get_req("/api/plugins",Some(&token))).await;
    assert_eq!(status,StatusCode::OK);
    assert_eq!(catalog,json!({"plugins":[{"id":"sample","type":"common","protocol":1,"server":true,"clients":["android","linux"],"name":"","description":"","version":"","has_icon":false,"permissions":[],"settings":[],"events":[],"ui":null,"removable":false,"i18n":{}}]}));
}

#[tokio::test]
async fn catalog_distinguishes_server_and_platform_components() {
    let e = env_with_plugins(None,"serveronly,phone").await;
    let token = login(&e).await;
    for (id,manifest) in [
        ("serveronly",json!({"id":"serveronly","type":"server","protocol":1,"server":{"command":["true"],"capabilities":[]},"clients":{"android":{}}})),
        ("phone",json!({"id":"phone","type":"platform","protocol":1,"clients":{"android":{}}})),
    ] {
        let dir = e.state.cfg.plugin_dir.join(id);
        tokio::fs::create_dir_all(&dir).await.unwrap();
        tokio::fs::write(dir.join("plugin.json"),manifest.to_string()).await.unwrap();
    }
    assert_eq!(send(&e.app,get_req("/api/plugins",None)).await.0,StatusCode::UNAUTHORIZED);
    let (_,catalog) = send(&e.app,get_req("/api/plugins",Some(&token))).await;
    assert_eq!(catalog,json!({"plugins":[{"id":"serveronly","type":"server","protocol":1,"server":true,"clients":[],"name":"","description":"","version":"","has_icon":false,"permissions":[],"settings":[],"events":[],"ui":null,"removable":false,"i18n":{}},{"id":"phone","type":"platform","protocol":1,"server":false,"clients":["android"],"name":"","description":"","version":"","has_icon":false,"permissions":[],"settings":[],"events":[],"ui":null,"removable":false,"i18n":{}}]}));
    let req = Request::builder().method("POST").uri("/api/plugins/phone/echo").header("content-type","application/json")
        .header("authorization",format!("Bearer {token}")).body(Body::from("{}")).unwrap();
    assert_eq!(send(&e.app,req).await.0,StatusCode::SERVICE_UNAVAILABLE);
}

#[tokio::test]
async fn broken_plugin_returns_error_without_stopping_server() {
    let e = env_with_plugins(None,"broken").await;
    let token = login(&e).await;
    let dir = e.state.cfg.plugin_dir.join("broken");
    tokio::fs::create_dir_all(&dir).await.unwrap();
    tokio::fs::write(dir.join("plugin.py"),"print('not json')\n").await.unwrap();
    tokio::fs::write(dir.join("plugin.json"),json!({"id":"broken","type":"server","protocol":1,"server":{"command":["python3","plugin.py"],"capabilities":["echo"]}}).to_string()).await.unwrap();
    let req = Request::builder().method("POST").uri("/api/plugins/broken/echo")
        .header("content-type","application/json").header("authorization",format!("Bearer {token}"))
        .body(Body::from("{}" )).unwrap();
    assert_eq!(send(&e.app,req).await.0,StatusCode::SERVICE_UNAVAILABLE);
    assert_eq!(send(&e.app,get_req("/api/health",None)).await.0,StatusCode::OK);
}

#[tokio::test]
async fn plugin_artifact_rejects_symlink_and_internal_method_is_not_public() {
    let e = env_with_plugins(None,"badfile").await;
    let dir = e.state.cfg.plugin_dir.join("badfile");
    tokio::fs::create_dir_all(&dir).await.unwrap();
    tokio::fs::write(dir.join("plugin.py"),"import json,os,sys\nr=json.loads(sys.stdin.readline())\nos.symlink('/etc/passwd',os.path.join(os.environ['LIBRA_PLUGIN_WORK_DIR'],'artifact.jpg'))\nprint(json.dumps({'jsonrpc':'2.0','id':r['id'],'result':{'file':'artifact.jpg'}}))\n").await.unwrap();
    tokio::fs::write(dir.join("plugin.json"),json!({"id":"badfile","type":"server","protocol":1,"server":{"command":["python3","plugin.py"],"capabilities":[],"internal_capabilities":["make"]}}).to_string()).await.unwrap();
    let result = libra_server::plugins::call_artifact(&e.state.cfg,"badfile","make","owner",json!({}),65).await.unwrap();
    assert!(result.file().is_err());
    assert!(libra_server::plugins::call_user(&e.state.cfg,"badfile","make","owner",json!({})).await.is_err());
}

#[tokio::test]
async fn rust_apple_plugin_answers_existing_search_route() {
    let e = env_with_plugins(None,"apple").await;
    let token = login(&e).await;
    let dir = e.state.cfg.plugin_dir.join("apple");
    tokio::fs::create_dir_all(&dir).await.unwrap();
    let program = env!("CARGO_BIN_EXE_libra-apple-plugin");
    std::os::unix::fs::symlink(program,dir.join("libra-apple-plugin")).unwrap();
    tokio::fs::write(dir.join("plugin.json"),include_bytes!("../plugins/apple/plugin.json")).await.unwrap();
    let (status,result) = send(&e.app,get_req("/api/apple/search/artists?q=test",Some(&token))).await;
    assert_eq!(status,StatusCode::OK,"{result}");
    assert_eq!(result,json!([{"artist":"Artist","url":"https://music.apple.com/artist/1"}]));
    let (status,result) = send(&e.app,get_req("/api/apple/search/albums?q=test",Some(&token))).await;
    assert_eq!(status,StatusCode::OK,"{result}");
    assert_eq!(result.as_array().unwrap().len(),2);
}

#[tokio::test]
async fn rust_apple_plugin_downloads_images_and_video_inside_its_workspace() {
    let e = env_apple().await;
    let base = e.state.cfg.itunes_search_url.trim_end_matches("/itunes");
    let image = libra_server::plugins::call_artifact(&e.state.cfg,"apple","apple.image","owner",json!({"url":format!("{base}/image")}),65).await.unwrap();
    assert_eq!(image.result["mime"],"image/png");
    let path = image.file().unwrap();
    assert!(path.exists());
    assert!(image::load_from_memory(&tokio::fs::read(&path).await.unwrap()).is_ok());
    drop(image);
    assert!(!path.exists());
    let video = libra_server::plugins::call_artifact(&e.state.cfg,"apple","apple.video","owner",json!({"url":format!("{base}/video.mp4")}),650).await.unwrap();
    assert_eq!(video.result["mime"],"video/mp4");
    let bytes = tokio::fs::read(video.file().unwrap()).await.unwrap();
    assert_eq!(&bytes[4..8],b"ftyp");
    assert!(libra_server::plugins::call_user(&e.state.cfg,"apple","apple.video","owner",json!({"url":format!("{base}/video.mp4")})).await.is_err());
}

#[tokio::test]
async fn apple_disabled_does_not_run_provider() {
    let e = env().await;
    let token = login(&e).await;
    assert_eq!(send(&e.app,get_req("/api/apple/search/artists?q=test",Some(&token))).await.0,StatusCode::SERVICE_UNAVAILABLE);
}

#[tokio::test]
async fn apple_page_and_import_use_selected_python_plugin() {
    let e = env_with_plugins(None,"apple").await;
    let token = login(&e).await;
    let dir = e.state.cfg.plugin_dir.join("apple");
    tokio::fs::create_dir_all(&dir).await.unwrap();
    tokio::fs::write(dir.join("apple.py"),include_bytes!("fixtures/plugin_apple.py")).await.unwrap();
    tokio::fs::write(dir.join("plugin.json"),json!({"id":"apple","type":"server","protocol":1,"server":{"command":["python3","apple.py"],"capabilities":["apple.page","apple.search.artists"]}}).to_string()).await.unwrap();
    let request = |uri: &str, body: Value| Request::builder().method("POST").uri(uri).header("content-type","application/json")
        .header("authorization",format!("Bearer {token}")).body(Body::from(body.to_string())).unwrap();
    let (status,page) = send(&e.app,request("/api/apple/page",json!({"url":"https://music.apple.com/artist/example"}))).await;
    assert_eq!(status,StatusCode::OK);
    assert_eq!(page,json!({"image":"","photo":"","logo":"","videos":{}}));
    let (status,_) = send(&e.app,request("/api/apple/import",json!({"owner_type":"artist","url":"https://music.apple.com/artist/example"}))).await;
    assert_eq!(status,StatusCode::NOT_FOUND);
    let (status,result) = send(&e.app,get_req("/api/apple/search/artists?q=test",Some(&token))).await;
    assert_eq!(status,StatusCode::OK);
    assert_eq!(result[0]["artist"],"От плагина");
}

#[tokio::test]
async fn apple_import_receives_media_from_python_plugin_and_cleans_workspace() {
    let e = env_with_plugins(None,"apple").await;
    let token = login(&e).await;
    let dir = e.state.cfg.plugin_dir.join("apple");
    tokio::fs::create_dir_all(&dir).await.unwrap();
    tokio::fs::write(dir.join("apple.py"),include_bytes!("fixtures/plugin_apple.py")).await.unwrap();
    tokio::fs::write(dir.join("clip.mp4"),include_bytes!("fixtures/clip.mp4")).await.unwrap();
    let base = e.state.cfg.itunes_search_url.trim_end_matches("/itunes");
    tokio::fs::write(dir.join("config.json"),json!({"base":base}).to_string()).await.unwrap();
    tokio::fs::write(dir.join("plugin.json"),json!({"id":"apple","type":"server","protocol":1,"server":{"command":["python3","apple.py"],"capabilities":["apple.page"],"internal_capabilities":["apple.image","apple.video"]}}).to_string()).await.unwrap();
    let request = |body: Value| Request::builder().method("POST").uri("/api/apple/import").header("content-type","application/json")
        .header("authorization",format!("Bearer {token}")).body(Body::from(body.to_string())).unwrap();
    let (status,result) = send(&e.app,request(json!({"owner_type":"artist","artist":"Example","url":"https://music.apple.com/artist/example","kinds":["photo"]}))).await;
    assert_eq!(status,StatusCode::OK,"{result}");
    assert_eq!(result["imported"]["photo"]["mime"],"image/png");
    let (status,result) = send(&e.app,request(json!({"owner_type":"album","key":"record","url":"https://music.apple.com/album/example","kinds":["animated"]}))).await;
    assert_eq!(status,StatusCode::OK,"{result}");
    assert_eq!(result["imported"]["animated"]["mime"],"video/mp4");
    let tmp = e.state.cfg.data_dir.join("tmp");
    assert_eq!(std::fs::read_dir(tmp).unwrap().count(),0);
    let req = Request::builder().method("POST").uri("/api/plugins/apple/apple.video").header("content-type","application/json")
        .header("authorization",format!("Bearer {token}")).body(Body::from("{}")).unwrap();
    assert_eq!(send(&e.app,req).await.0,StatusCode::SERVICE_UNAVAILABLE);
}

async fn send(app: &Router, req: Request<Body>) -> (StatusCode, Value) {
    let resp = app.clone().oneshot(req).await.unwrap();
    let status = resp.status();
    let bytes = resp.into_body().collect().await.unwrap().to_bytes();
    (
        status,
        serde_json::from_slice(&bytes).unwrap_or(Value::Null),
    )
}

fn get_req(uri: &str, bearer: Option<&str>) -> Request<Body> {
    let mut b = Request::builder().uri(uri);
    if let Some(t) = bearer {
        b = b.header("authorization", format!("Bearer {t}"));
    }
    b.body(Body::empty()).unwrap()
}

fn login_req(user: &str, pass: &str) -> Request<Body> {
    Request::builder()
        .method("POST")
        .uri("/api/auth/login")
        .header("content-type", "application/json")
        .body(Body::from(
            json!({ "username": user, "password": pass, "device": "test" }).to_string(),
        ))
        .unwrap()
}

async fn login(e: &Env) -> String {
    let (status, body) = send(&e.app, login_req("owner", "secret")).await;
    assert_eq!(status, StatusCode::OK, "{body}");
    body["token"].as_str().unwrap().to_string()
}

#[tokio::test]
async fn library_rescan_requires_login_and_reports_navidrome_errors() {
    let e = env().await;
    let token = login(&e).await;
    let request = |uri: &str, auth: bool| {
        let mut b = Request::builder().method("POST").uri(uri);
        if auth { b = b.header("authorization", format!("Bearer {token}")); }
        b.body(Body::empty()).unwrap()
    };
    assert_eq!(send(&e.app, request("/api/library/rescan", false)).await.0, StatusCode::UNAUTHORIZED);
    assert_eq!(send(&e.app, request("/api/library/rescan", true)).await, (StatusCode::OK, json!({"ok":true})));
    assert_eq!(send(&e.app, request("/api/library/rescan?full=true", true)).await, (StatusCode::CONFLICT, json!({"detail":"уже сканируется"})));
}

#[tokio::test]
async fn snapshot_file_is_streamed_with_expected_headers() {
    let e = env().await;
    let token = login(&e).await;
    let dir = e.state.cfg.data_dir.join("snapshot/abc123");
    tokio::fs::create_dir_all(&dir).await.unwrap();
    tokio::fs::write(dir.join("songs-0.json.gz"), b"compressed-data").await.unwrap();
    let uri = "/api/library/snapshot/abc123/songs-0.json.gz";
    assert_eq!(send(&e.app, get_req(uri, None)).await.0, StatusCode::UNAUTHORIZED);
    let response = e.app.clone().oneshot(get_req(uri, Some(&token))).await.unwrap();
    assert_eq!(response.status(), StatusCode::OK);
    assert_eq!(response.headers()["content-encoding"], "gzip");
    assert_eq!(response.headers()["cache-control"], "private, max-age=604800, immutable");
    assert_eq!(response.into_body().collect().await.unwrap().to_bytes(), &b"compressed-data"[..]);
    assert_eq!(send(&e.app, get_req("/api/library/snapshot/abc123/missing", Some(&token))).await.0, StatusCode::NOT_FOUND);
    assert_eq!(send(&e.app, get_req("/api/library/snapshot/abc_123/songs-0.json.gz", Some(&token))).await.0, StatusCode::NOT_FOUND);
}

#[tokio::test]
async fn library_disk_reports_space_for_library_and_requires_login() {
    let e = env().await;
    let token = login(&e).await;
    assert_eq!(send(&e.app, get_req("/api/library/disk", None)).await.0, StatusCode::UNAUTHORIZED);
    let (status, body) = send(&e.app, get_req("/api/library/disk", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    let total = body["total"].as_u64().unwrap();
    let free = body["free"].as_u64().unwrap();
    assert!(total > 0 && free <= total);
}

#[tokio::test]
async fn import_album_favorites_batches_songs_and_checks_authentication() {
    let e = env().await;
    let token = login(&e).await;
    let request = |album: &str, auth: bool| {
        let mut b = Request::builder().method("POST").uri("/api/favorites/import-album").header("content-type", "application/json");
        if auth { b = b.header("authorization", format!("Bearer {token}")); }
        b.body(Body::from(json!({"album_id":album}).to_string())).unwrap()
    };
    assert_eq!(send(&e.app, request("album", false)).await.0, StatusCode::UNAUTHORIZED);
    assert_eq!(send(&e.app, request("album", true)).await, (StatusCode::OK, json!({"starred":101})));
    assert_eq!(send(&e.app, request("missing", true)).await.0, StatusCode::NOT_FOUND);
}

#[tokio::test]
async fn media_keys_are_filtered_and_other_methods_reach_legacy() {
    let legacy = serve(Router::new().fallback(legacy_echo)).await;
    let e = env_with(Some(legacy)).await;
    let token = login(&e).await;
    e.state.db.call(|c| {
        c.execute("INSERT INTO media(owner_type,owner_key,kind,file,mime,updated_at) VALUES ('album','a','animated','a','video/mp4',1),('album','b','photo','b','image/png',1),('artist','c','animated','c','video/mp4',1)", [])?;
        Ok(())
    }).await.unwrap();
    assert_eq!(send(&e.app, get_req("/api/media/album/keys", None)).await.0, StatusCode::UNAUTHORIZED);
    assert_eq!(send(&e.app, get_req("/api/media/album/keys", Some(&token))).await.1, json!(["a"]));
    assert_eq!(send(&e.app, get_req("/api/media/album/keys?kind=photo", Some(&token))).await.1, json!(["b"]));
    let req = Request::builder().method("PUT").uri("/api/media/album/keys").body(Body::empty()).unwrap();
    assert_eq!(send(&e.app, req).await.1["legacy"], true);
}

#[tokio::test]
async fn media_crop_validates_bounds_and_updates_existing_media() {
    let e = env().await;
    let token = login(&e).await;
    e.state.db.call(|c| { c.execute("INSERT INTO media(owner_type,owner_key,kind,file,mime,updated_at) VALUES ('artist','x','header','f','image/png',1)", [])?; Ok(()) }).await.unwrap();
    let req = |key: &str, value: Value| Request::builder().method("PUT").uri(format!("/api/media/artist/header/crop?key={key}"))
        .header("authorization",format!("Bearer {token}"))
        .header("content-type","application/json").body(Body::from(value.to_string())).unwrap();
    assert_eq!(send(&e.app, req("x", json!({"x":0.8,"y":0,"w":0.5,"h":1}))).await.0, StatusCode::BAD_REQUEST);
    assert_eq!(send(&e.app, req("x", json!({"x":0,"y":0,"w":2,"h":1}))).await.0, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(send(&e.app, req("missing", json!({"x":0,"y":0,"w":1,"h":1}))).await.0, StatusCode::NOT_FOUND);
    assert_eq!(send(&e.app, req("x", json!({"x":0.25,"y":0,"w":0.5,"h":1}))).await.1, json!({"ok":true}));
    let saved = e.state.db.call(|c| c.query_row("SELECT crop FROM media WHERE owner_key='x'", [], |r| r.get::<_, String>(0))).await.unwrap();
    assert_eq!(serde_json::from_str::<Value>(&saved).unwrap(), json!({"x":0.25,"y":0.0,"w":0.5,"h":1.0}));
}

#[tokio::test]
async fn media_file_streams_existing_image_and_forwards_unknown_methods() {
    let legacy = serve(Router::new().fallback(legacy_echo)).await;
    let e = env_with(Some(legacy)).await;
    let token = login(&e).await;
    tokio::fs::write(e.state.cfg.media_dir().join("photo.png"), b"image-data").await.unwrap();
    e.state.db.call(|c| { c.execute("INSERT INTO media(owner_type,owner_key,kind,file,mime,updated_at) VALUES ('artist','x','photo','photo.png','image/png',1)", [])?; Ok(()) }).await.unwrap();
    let uri = "/api/media/artist/photo?key=x";
    assert_eq!(send(&e.app, get_req(uri, None)).await.0, StatusCode::UNAUTHORIZED);
    let response = e.app.clone().oneshot(get_req(uri, Some(&token))).await.unwrap();
    assert_eq!(response.status(), StatusCode::OK);
    assert_eq!(response.headers()["content-type"], "image/png");
    assert_eq!(response.into_body().collect().await.unwrap().to_bytes(), &b"image-data"[..]);
    assert_eq!(send(&e.app, get_req("/api/media/artist/photo?key=missing", Some(&token))).await.0, StatusCode::NOT_FOUND);
    let req = Request::builder().method("PATCH").uri(uri).body(Body::empty()).unwrap();
    assert_eq!(send(&e.app, req).await.1["legacy"], true);
}

#[tokio::test]
async fn media_delete_removes_file_and_record() {
    let e = env().await;
    let token = login(&e).await;
    let path = e.state.cfg.media_dir().join("photo.png");
    tokio::fs::write(&path, b"image-data").await.unwrap();
    e.state.db.call(|c| { c.execute("INSERT INTO media(owner_type,owner_key,kind,file,mime,updated_at) VALUES ('artist','x','photo','photo.png','image/png',1)", [])?; Ok(()) }).await.unwrap();
    let req = || Request::builder().method("DELETE").uri("/api/media/artist/photo?key=x").header("authorization",format!("Bearer {token}")).body(Body::empty()).unwrap();
    assert_eq!(send(&e.app, req()).await, (StatusCode::OK, json!({"ok":true})));
    assert!(!path.exists());
    assert_eq!(send(&e.app, req()).await.0, StatusCode::NOT_FOUND);
}

#[tokio::test]
async fn media_info_normalizes_unicode_keys_and_returns_metadata() {
    let e = env().await;
    let token = login(&e).await;
    e.state.db.call(|c| { c.execute("INSERT INTO media(owner_type,owner_key,kind,file,mime,source,crop,updated_at) VALUES ('artist','strasse','photo','photo.png','image/png','upload','{\"x\":0.5}',42)", [])?; Ok(()) }).await.unwrap();
    let (status, body) = send(&e.app, get_req("/api/media/artist?artist=Stra%C3%9Fe", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(body, json!({"key":"strasse","media":{"photo":{"mime":"image/png","source":"upload","updated_at":42,"crop":{"x":0.5}}}}));
    assert_eq!(send(&e.app, get_req("/api/media/other", Some(&token))).await.0, StatusCode::BAD_REQUEST);
    assert_eq!(send(&e.app, get_req("/api/media/other?key=x", Some(&token))).await.1, json!({"key":"x","media":{}}));
    assert_eq!(send(&e.app, get_req("/api/media/artist", None)).await.0, StatusCode::UNAUTHORIZED);
}

#[tokio::test]
async fn media_url_upload_requires_login_and_rejects_local_address() {
    let e = env().await;
    let token = login(&e).await;
    let req = |auth: bool| {
        let mut b = Request::builder().method("PUT").uri("/api/media/artist/photo/url?key=example").header("content-type","application/json");
        if auth { b = b.header("authorization",format!("Bearer {token}")); }
        b.body(Body::from(json!({"url":"http://127.0.0.1/image.png"}).to_string())).unwrap()
    };
    assert_eq!(send(&e.app,req(false)).await.0,StatusCode::UNAUTHORIZED);
    assert_eq!(send(&e.app,req(true)).await.0,StatusCode::BAD_REQUEST);
}

fn multipart_file(mime: &str, data: &[u8]) -> Vec<u8> {
    let mut body = format!("--example-boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"test\"\r\nContent-Type: {mime}\r\n\r\n").into_bytes();
    body.extend_from_slice(data);
    body.extend_from_slice(b"\r\n--example-boundary--\r\n");
    body
}

#[tokio::test]
async fn media_file_upload_stores_images_and_transcodes_video() {
    let e = env().await;
    let token = login(&e).await;
    let request = |path: &str, mime: &str, data: &[u8]| Request::builder().method("PUT").uri(path)
        .header("authorization",format!("Bearer {token}"))
        .header("content-type","multipart/form-data; boundary=example-boundary")
        .body(Body::from(multipart_file(mime,data))).unwrap();
    let mut bytes = std::io::Cursor::new(Vec::new());
    image::DynamicImage::ImageRgba8(image::RgbaImage::from_pixel(8,8,image::Rgba([1,2,3,100]))).write_to(&mut bytes,image::ImageFormat::Png).unwrap();
    let image = bytes.into_inner();
    let (status, data) = send(&e.app,request("/api/media/artist/photo?key=person","image/png",&image)).await;
    assert_eq!(status,StatusCode::OK,"{data}");
    assert_eq!(data["mime"],"image/png");
    let response = e.app.clone().oneshot(get_req("/api/media/artist/photo?key=person",Some(&token))).await.unwrap();
    assert_eq!(response.into_body().collect().await.unwrap().to_bytes(), image);
    let (status, data) = send(&e.app,request("/api/media/album/animated?key=album","video/mp4",include_bytes!("fixtures/clip.mp4"))).await;
    assert_eq!(status,StatusCode::OK,"{data}");
    assert_eq!(data["mime"],"video/mp4");
    let response = e.app.clone().oneshot(get_req("/api/media/album/animated?key=album",Some(&token))).await.unwrap();
    assert_eq!(response.headers()["content-type"],"video/mp4");
    let body = response.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(&body[4..8],b"ftyp");
    let (status, _) = send(&e.app,request("/api/media/artist/photo?key=person","image/png",b"corrupted")).await;
    assert_eq!(status,StatusCode::BAD_REQUEST);
}

#[tokio::test]
#[ignore = "нужен доступ к публичному тестовому сайту"]
async fn media_url_upload_downloads_and_stores_public_image() {
    let e = env().await;
    let token = login(&e).await;
    let req = Request::builder().method("PUT").uri("/api/media/artist/photo/url?key=example")
        .header("content-type","application/json").header("authorization",format!("Bearer {token}"))
        .body(Body::from(json!({"url":"https://httpbin.org/image/png"}).to_string())).unwrap();
    let (status, data) = send(&e.app,req).await;
    assert_eq!(status,StatusCode::OK,"{data}");
    assert_eq!(data["mime"],"image/png");
    let (status, data) = send(&e.app,get_req("/api/media/artist?key=example",Some(&token))).await;
    assert_eq!(status,StatusCode::OK);
    assert_eq!(data["media"]["photo"]["mime"],"image/png");
}

#[tokio::test]
async fn apple_artist_search_maps_results() {
    let e = env_apple().await;
    let token = login(&e).await;
    assert_eq!(send(&e.app, get_req("/api/apple/search/artists?q=test", None)).await.0, StatusCode::UNAUTHORIZED);
    assert_eq!(send(&e.app, get_req("/api/apple/search/artists?q=test", Some(&token))).await.1, json!([{"artist":"Artist","url":"https://music.apple.com/artist/1"}]));
}

#[tokio::test]
async fn apple_album_search_merges_songs_and_removes_duplicates() {
    let e = env_apple().await;
    let token = login(&e).await;
    let (status, data) = send(&e.app, get_req("/api/apple/search/albums?q=test", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(data.as_array().unwrap().len(), 2);
    assert_eq!(data[0], json!({"artist":"Artist","album":"Album","year":"2025","tracks":2,"artwork_small":"https://x/100x100bb.jpg","artwork":"https://x/3000x3000bb.jpg","url":"https://music.apple.com/a"}));
    assert_eq!(data[1]["album"], "Second");
}

#[tokio::test]
async fn apple_page_requires_login_and_rejects_non_apple_addresses() {
    let e = env().await;
    let token = login(&e).await;
    let request = |auth: bool| {
        let mut b = Request::builder().method("POST").uri("/api/apple/page").header("content-type", "application/json");
        if auth { b = b.header("authorization", format!("Bearer {token}")); }
        b.body(Body::from(json!({"url":"https://example.com/album"}).to_string())).unwrap()
    };
    assert_eq!(send(&e.app, request(false)).await.0, StatusCode::UNAUTHORIZED);
    assert_eq!(send(&e.app, request(true)).await.0, StatusCode::BAD_REQUEST);
}

#[tokio::test]
async fn apple_import_rejects_non_apple_address() {
    let e = env().await;
    let token = login(&e).await;
    let req = Request::builder().method("POST").uri("/api/apple/import").header("content-type","application/json")
        .header("authorization",format!("Bearer {token}"))
        .body(Body::from(json!({"owner_type":"artist","url":"https://example.com/"}).to_string())).unwrap();
    assert_eq!(send(&e.app,req).await.0,StatusCode::BAD_REQUEST);
}

#[tokio::test]
async fn track_tags_reads_local_audio_and_rejects_outside_paths() {
    let e = env().await;
    let token = login(&e).await;
    tokio::fs::write(e.state.cfg.library_dir.join("sample.mp3"), include_bytes!("fixtures/silence.mp3")).await.unwrap();
    assert_eq!(send(&e.app, get_req("/api/tracks/song/tags", None)).await.0, StatusCode::UNAUTHORIZED);
    let (status, data) = send(&e.app, get_req("/api/tracks/song/tags", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(data["path"], "sample.mp3");
    assert_eq!(data["tags"]["title"], "Test song");
    assert_eq!(data["tags"]["artists"], json!(["Example"]));
    assert_eq!(data["tags"]["album"], "Record");
    assert_eq!(data["tags"]["track"], 2);
    assert_eq!(data["tags"]["year"], 2024);
    assert_eq!(send(&e.app, get_req("/api/tracks/unsafe/tags", Some(&token))).await.0, StatusCode::BAD_GATEWAY);
}

#[tokio::test]
async fn track_file_streams_ranges_and_names_managed_tracks() {
    let legacy = serve(Router::new().fallback(legacy_echo)).await;
    let e = env_with(Some(legacy)).await;
    let token = login(&e).await;
    tokio::fs::write(e.state.cfg.library_dir.join("sample.mp3"), b"0123456789").await.unwrap();
    let uri = "/api/tracks/song/file";
    assert_eq!(send(&e.app, get_req(uri, None)).await.0, StatusCode::UNAUTHORIZED);
    let req = Request::builder().uri(uri).header("authorization",format!("Bearer {token}")).header("range","bytes=2-5").body(Body::empty()).unwrap();
    let response = e.app.clone().oneshot(req).await.unwrap();
    assert_eq!(response.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(response.headers()["content-disposition"], "attachment; filename*=UTF-8''sample.mp3");
    assert_eq!(response.into_body().collect().await.unwrap().to_bytes(), &b"2345"[..]);
    tokio::fs::write(e.state.cfg.library_dir.join("sample.mp3"), include_bytes!("fixtures/silence.mp3")).await.unwrap();
    e.state.db.call(|c| { c.execute("INSERT INTO tracks_meta(rel_path, album_group) VALUES ('sample.mp3','album')", [])?; Ok(()) }).await.unwrap();
    let response = e.app.clone().oneshot(get_req(uri, Some(&token))).await.unwrap();
    assert_eq!(response.status(), StatusCode::OK);
    assert_eq!(response.headers()["content-disposition"], "attachment; filename*=UTF-8''02%20Test%20song.mp3");
}

#[tokio::test]
async fn track_file_embeds_cover_without_altering_original() {
    use lofty::{file::TaggedFileExt, probe::Probe};
    let e = env().await;
    let token = login(&e).await;
    let original = e.state.cfg.library_dir.join("sample.mp3");
    let source = include_bytes!("fixtures/silence.mp3");
    tokio::fs::write(&original, source).await.unwrap();
    let art = "0123456789abcdef0123456789abcdef";
    let dir = e.state.cfg.artwork_dir.join("01").join(art);
    tokio::fs::create_dir_all(&dir).await.unwrap();
    image::RgbImage::from_pixel(8,8,image::Rgb([30,60,90])).save(dir.join("original.png")).unwrap();
    e.state.db.call(move |c| { c.execute("INSERT INTO tracks_meta(rel_path, art) VALUES ('sample.mp3',?1)", [art])?; Ok(()) }).await.unwrap();
    let response = e.app.clone().oneshot(get_req("/api/tracks/song/file", Some(&token))).await.unwrap();
    assert_eq!(response.status(), StatusCode::OK);
    let bytes = response.into_body().collect().await.unwrap().to_bytes();
    let downloaded = e.state.cfg.data_dir.join("download.mp3");
    tokio::fs::write(&downloaded, bytes).await.unwrap();
    let audio = Probe::open(&downloaded).unwrap().guess_file_type().unwrap().read().unwrap();
    assert_eq!(audio.primary_tag().unwrap().pictures().len(), 1);
    assert_eq!(tokio::fs::read(original).await.unwrap(), source);
    assert_eq!(std::fs::read_dir(e.state.cfg.data_dir.join("tmp")).unwrap().count(), 0);
}

#[tokio::test]
async fn art_route_returns_scaled_cover_or_original_and_caches_publicly() {
    let e = env().await;
    let art = "0123456789abcdef0123456789abcdef";
    let dir = e.state.cfg.artwork_dir.join("01").join(art);
    tokio::fs::create_dir_all(&dir).await.unwrap();
    image::RgbImage::from_pixel(200, 100, image::Rgb([30,60,90])).save(dir.join("original.png")).unwrap();
    let uri = format!("/api/art/{art}/96");
    let response = e.app.clone().oneshot(get_req(&uri, None)).await.unwrap();
    assert_eq!(response.status(), StatusCode::OK);
    assert_eq!(response.headers()["content-type"], "image/webp");
    assert_eq!(response.headers()["cache-control"], "public, max-age=31536000, immutable");
    let body = response.into_body().collect().await.unwrap().to_bytes();
    let img = image::load_from_memory(&body).unwrap();
    assert_eq!((img.width(), img.height()), (96,48));
    let req = Request::builder().uri(&uri).header("range","bytes=0-3").body(Body::empty()).unwrap();
    let partial = e.app.clone().oneshot(req).await.unwrap();
    assert_eq!(partial.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(partial.into_body().collect().await.unwrap().to_bytes(), &body[..4]);
    let uri = format!("/api/art/{art}/512");
    let response = e.app.clone().oneshot(get_req(&uri, None)).await.unwrap();
    assert_eq!(response.headers()["content-type"], "image/png");
    assert_eq!(send(&e.app, get_req("/api/art/invalid/96", None)).await.0, StatusCode::NOT_FOUND);
}

#[tokio::test]
async fn cover_serves_art_hash_and_navidrome_identifiers() {
    let legacy = serve(Router::new().fallback(legacy_echo)).await;
    let e = env_with(Some(legacy)).await;
    let token = login(&e).await;
    let art = "0123456789abcdef0123456789abcdef";
    let dir = e.state.cfg.artwork_dir.join("01").join(art);
    tokio::fs::create_dir_all(&dir).await.unwrap();
    image::RgbImage::from_pixel(8,8,image::Rgb([30,60,90])).save(dir.join("original.png")).unwrap();
    let uri = format!("/api/covers/{art}?size=96");
    assert_eq!(send(&e.app, get_req(&uri, None)).await.0, StatusCode::UNAUTHORIZED);
    let response = e.app.clone().oneshot(get_req(&uri, Some(&token))).await.unwrap();
    assert_eq!(response.status(), StatusCode::OK);
    assert_eq!(response.headers()["content-type"], "image/png");
    assert_eq!(response.headers()["cache-control"], "private, max-age=2592000");
    assert_eq!(send(&e.app, get_req(&format!("/api/covers/{art}?size=1"), Some(&token))).await.0, StatusCode::UNPROCESSABLE_ENTITY);
    let response = e.app.clone().oneshot(get_req("/api/covers/legacy-id?size=96", Some(&token))).await.unwrap();
    assert_eq!(response.status(), StatusCode::OK);
    assert_eq!(response.headers()["content-type"], "image/webp");
    assert!(e.state.cfg.cover_cache_dir.join("legacy-id/original").exists());
    assert_eq!(send(&e.app, get_req("/api/covers/missing", Some(&token))).await.0, StatusCode::NOT_FOUND);
    e.state.db.call(move |c| { c.execute("INSERT INTO tracks_meta(rel_path, art) VALUES ('sample.mp3',?1)", [art])?; Ok(()) }).await.unwrap();
    let response = e.app.clone().oneshot(get_req("/api/covers/mf-song_1?size=96", Some(&token))).await.unwrap();
    assert_eq!(response.status(), StatusCode::OK);
    assert_eq!(response.headers()["content-type"], "image/png");
}

#[tokio::test]
async fn artist_cover_prefers_uploaded_photo_then_oldest_album() {
    let e = env().await;
    let token = login(&e).await;
    assert_eq!(send(&e.app, get_req("/api/artists/one/cover", None)).await.0, StatusCode::UNAUTHORIZED);
    image::RgbImage::from_pixel(8,8,image::Rgb([30,60,90])).save(e.state.cfg.media_dir().join("photo.png")).unwrap();
    e.state.db.call(|c| { c.execute("INSERT INTO media(owner_type,owner_key,kind,file,mime,updated_at) VALUES ('artist','example','photo','photo.png','image/png',42)", [])?; Ok(()) }).await.unwrap();
    let response = e.app.clone().oneshot(get_req("/api/artists/one/cover", Some(&token))).await.unwrap();
    assert_eq!(response.status(),StatusCode::OK);
    assert_eq!(response.headers()["content-type"],"image/png");
    e.state.db.call(|c| { c.execute("DELETE FROM media", [])?; Ok(()) }).await.unwrap();
    let response = e.app.clone().oneshot(get_req("/api/artists/one/cover?size=96", Some(&token))).await.unwrap();
    // Без загруженного вручную фото исполнителя обложка альбома больше не подставляется
    assert_eq!(response.status(),StatusCode::NOT_FOUND);
    assert_eq!(send(&e.app, get_req("/api/artists/empty/cover", Some(&token))).await.0, StatusCode::NOT_FOUND);
}

#[tokio::test]
async fn trash_delete_group_removes_only_current_users_group() {
    let e = env().await;
    let token = login(&e).await;
    let root = &e.state.cfg.trash_dir;
    tokio::fs::create_dir_all(root.join("g1")).await.unwrap();
    tokio::fs::create_dir_all(root.join("g2")).await.unwrap();
    for path in ["g1/a", "g1/b", "g2/c"] { tokio::fs::write(root.join(path), b"test").await.unwrap(); }
    e.state.db.call(|c| { c.execute("INSERT INTO trash VALUES ('a','g1','owner','a','g1/a',4,'{}',1,999),('b','g1','other','b','g1/b',4,'{}',1,999),('c','g2','owner','c','g2/c',4,'{}',1,999)", [])?; Ok(()) }).await.unwrap();
    let req = || Request::builder().method("DELETE").uri("/api/trash/g1").header("authorization",format!("Bearer {token}")).body(Body::empty()).unwrap();
    assert_eq!(send(&e.app, req()).await, (StatusCode::OK, json!({"erased":1})));
    assert!(!root.join("g1/a").exists());
    assert!(root.join("g1/b").exists() && root.join("g2/c").exists());
    assert_eq!(send(&e.app, req()).await.1, json!({"erased":0}));
}

#[tokio::test]
async fn trash_delete_all_removes_only_current_users_files() {
    let e = env().await;
    let token = login(&e).await;
    let root = &e.state.cfg.trash_dir;
    tokio::fs::create_dir_all(root.join("g")).await.unwrap();
    tokio::fs::write(root.join("g/a"), b"test").await.unwrap();
    tokio::fs::write(root.join("g/b"), b"test").await.unwrap();
    e.state.db.call(|c| { c.execute("INSERT INTO trash VALUES ('a','g','owner','a','g/a',4,'{}',1,999),('b','g','other','b','g/b',4,'{}',1,999)", [])?; Ok(()) }).await.unwrap();
    let req = Request::builder().method("DELETE").uri("/api/trash").header("authorization",format!("Bearer {token}")).body(Body::empty()).unwrap();
    assert_eq!(send(&e.app, req).await, (StatusCode::OK, json!({"erased":1})));
    assert!(!root.join("g/a").exists() && root.join("g/b").exists());
}

#[tokio::test]
async fn trash_list_groups_files_and_cleans_expired_entries() {
    let e = env().await;
    let token = login(&e).await;
    let root = &e.state.cfg.trash_dir;
    tokio::fs::create_dir_all(root.join("old")).await.unwrap();
    tokio::fs::write(root.join("old/a"), b"expired").await.unwrap();
    e.state.db.call(|c| { c.execute("INSERT INTO trash VALUES ('a','old','other','a','old/a',7,'{}',1,1),('b','new','owner','b','new/b',4,'{\"title\":\"Альбом\",\"kind\":\"album\"}',2,9999999999999),('c','new','owner','c','new/c',3,'{\"extra\":true}',2,9999999999999)", [])?; Ok(()) }).await.unwrap();
    let (status, data) = send(&e.app, get_req("/api/trash", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(data, json!([{"id":"new","kind":"album","title":"Альбом","artist":"","cover":"","tracks":1,"size":7,"deleted_at":2,"expires_at":9999999999999i64}]));
    assert!(!root.join("old/a").exists());
    assert_eq!(send(&e.app, get_req("/api/trash", None)).await.0, StatusCode::UNAUTHORIZED);
}

#[tokio::test]
async fn trash_restore_preserves_existing_file_and_makes_track_available() {
    let e = env().await;
    let token = login(&e).await;
    let root = &e.state.cfg.trash_dir;
    let library = &e.state.cfg.library_dir;
    tokio::fs::create_dir_all(root.join("g")).await.unwrap();
    tokio::fs::create_dir_all(library.join("album")).await.unwrap();
    tokio::fs::write(root.join("g/a"), b"restored").await.unwrap();
    let old_time = std::time::UNIX_EPOCH + std::time::Duration::from_secs(1_600_000_000);
    std::fs::File::options().write(true).open(root.join("g/a")).unwrap().set_times(std::fs::FileTimes::new().set_modified(old_time)).unwrap();
    tokio::fs::write(library.join("album/song.mp3"), b"existing").await.unwrap();
    e.state.db.call(|c| { c.execute("INSERT INTO trash VALUES ('a','g','owner','album/song.mp3','g/a',8,'{\"track\":{\"id\":\"song1\"}}',1,9999999999999)", [])?; c.execute("INSERT INTO unavailable_tracks VALUES ('song1')", [])?; Ok(()) }).await.unwrap();
    let req = || Request::builder().method("POST").uri("/api/trash/g/restore").header("authorization",format!("Bearer {token}")).body(Body::empty()).unwrap();
    assert_eq!(send(&e.app, req()).await, (StatusCode::OK, json!({"restored":1})));
    assert_eq!(tokio::fs::read(library.join("album/song.mp3")).await.unwrap(), b"existing");
    assert_eq!(tokio::fs::read(library.join("album/song (2).mp3")).await.unwrap(), b"restored");
    assert_eq!(std::fs::metadata(library.join("album/song (2).mp3")).unwrap().modified().unwrap(), old_time);
    assert!(!root.join("g/a").exists());
    assert_eq!(e.state.db.call(|c| c.query_row("SELECT count(*) FROM unavailable_tracks WHERE track_id='song1'", [], |r| r.get::<_,i64>(0))).await.unwrap(), 0);
    assert_eq!(send(&e.app, req()).await.0, StatusCode::NOT_FOUND);
}

#[tokio::test]
async fn settings_are_private_persistent_and_replaceable() {
    let e = env().await;
    let token = login(&e).await;
    let put = |key: &str, value: Value| {
        Request::builder()
            .method("PUT")
            .uri(format!("/api/settings/{key}"))
            .header("authorization", format!("Bearer {token}"))
            .header("content-type", "application/json")
            .body(Body::from(value.to_string()))
            .unwrap()
    };
    assert_eq!(
        send(&e.app, get_req("/api/settings", None)).await.0,
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        send(
            &e.app,
            put("theme", json!({"цвет": "синий", "nested": [1, true]}))
        )
        .await
        .0,
        StatusCode::OK
    );
    let (_, settings) = send(&e.app, get_req("/api/settings", Some(&token))).await;
    assert_eq!(
        settings["theme"],
        json!({"цвет": "синий", "nested": [1, true]})
    );
    assert_eq!(
        send(&e.app, put("theme", json!("dark"))).await.0,
        StatusCode::OK
    );
    assert_eq!(
        send(&e.app, get_req("/api/settings", Some(&token))).await.1,
        json!({"theme": "dark"})
    );
    assert_eq!(
        send(&e.app, put(&"a".repeat(101), json!(1))).await.0,
        StatusCode::BAD_REQUEST
    );
    e.state
        .db
        .call(|c| {
            c.execute(
                "INSERT INTO user_settings VALUES ('other','private','123',0)",
                [],
            )?;
            Ok(())
        })
        .await
        .unwrap();
    assert_eq!(
        send(&e.app, get_req("/api/settings", Some(&token))).await.1,
        json!({"theme": "dark"})
    );
}

#[tokio::test]
async fn events_and_history_preserve_listening_rules() {
    let e = env().await;
    let token = login(&e).await;
    let submit = |events: Value| Request::builder().method("POST").uri("/api/events")
        .header("authorization", format!("Bearer {token}"))
        .header("content-type", "application/json")
        .body(Body::from(events.to_string())).unwrap();
    let events = json!([
        {"id":"event-001", "track_id":"one", "album_id":"album-1", "artists":["Музыкант"], "duration_ms":10000, "listened_ms":10000, "started_at":1000, "ended_at":1000},
        {"id":"event-002", "track_id":"two", "duration_ms":10000, "listened_ms":1000, "started_at":2000, "ended_at":3000}
    ]);
    assert_eq!(send(&e.app, submit(events.clone())).await.1, json!({"added":2}));
    assert_eq!(send(&e.app, submit(events)).await.1, json!({"added":0}));
    let (_, history) = send(&e.app, get_req("/api/history", Some(&token))).await;
    assert_eq!(history[0]["id"], "event-002");
    assert_eq!(history[0]["counted"], false);
    assert_eq!(history[1]["listened_ms"], 5000);
    assert_eq!(history[1]["counted"], true);
    assert_eq!(history[1]["artists"], json!(["Музыкант"]));
    assert_eq!(send(&e.app, get_req("/api/stats/frequent", Some(&token))).await.1, json!([{"album_id":"album-1", "plays":1}]));
    assert_eq!(send(&e.app, get_req("/api/history?before=2000", Some(&token))).await.1.as_array().unwrap().len(), 1);
    e.state.db.call(|c| { c.execute("INSERT INTO unavailable_tracks VALUES ('one')", [])?; Ok(()) }).await.unwrap();
    assert_eq!(send(&e.app, get_req("/api/stats/frequent", Some(&token))).await.1, json!([]));
    assert_eq!(send(&e.app, get_req("/api/history", Some(&token))).await.1.as_array().unwrap().len(), 1);
    assert_eq!(send(&e.app, submit(json!([{"id":"bad", "track_id":"x", "duration_ms":1,"listened_ms":1,"started_at":1,"ended_at":2}]))).await.0, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(send(&e.app, get_req("/api/history", None)).await.0, StatusCode::UNAUTHORIZED);
}

#[tokio::test]
async fn stats_reports_counted_plays_and_rejects_bad_period() {
    let e = env().await;
    let token = login(&e).await;
    e.state.db.call(|c| { c.execute("INSERT INTO play_events(id,username,track_id,title,album,album_id,artists,artist_ids,duration_ms,listened_ms,started_at,ended_at) VALUES ('event-001','owner','one','Song','Album','a','[\"Artist\"]','[\"artist-1\"]',100000,50000,1,50001),('event-002','owner','two','Hidden','Album','a','[\"Artist\"]','[\"artist-1\"]',100000,100000,2,100002)", [])?; c.execute("INSERT INTO unavailable_tracks VALUES ('two')", [])?; Ok(()) }).await.unwrap();
    assert_eq!(send(&e.app,get_req("/api/stats",None)).await.0,StatusCode::UNAUTHORIZED);
    assert_eq!(send(&e.app,get_req("/api/stats?period=bad",Some(&token))).await.0,StatusCode::BAD_REQUEST);
    let (status, data) = send(&e.app,get_req("/api/stats?period=all",Some(&token))).await;
    assert_eq!(status,StatusCode::OK);
    assert_eq!(data["plays"],1);
    assert_eq!(data["minutes"],2.5);
    assert_eq!(data["top_tracks"][0]["id"],"one");
}

#[tokio::test]
async fn stats_widget_exposes_all_periods_and_top_artist() {
    let e = env().await;
    let token = login(&e).await;
    e.state.db.call(|c| { c.execute("INSERT INTO play_events(id,username,track_id,title,artists,artist_ids,duration_ms,listened_ms,started_at,ended_at) VALUES ('event-001','owner','one','Song','[\"Artist\"]','[\"id1\"]',100000,50000,1,50001)", [])?; Ok(()) }).await.unwrap();
    assert_eq!(send(&e.app,get_req("/api/stats/widget",None)).await.0,StatusCode::UNAUTHORIZED);
    let (status,data) = send(&e.app,get_req("/api/stats/widget",Some(&token))).await;
    assert_eq!(status,StatusCode::OK);
    assert_eq!(data["all"]["top_artist"],"Artist");
    assert_eq!(data["all"]["top_artist_id"],"id1");
    assert!(data.get("today").is_some() && data.get("week").is_some() && data.get("month").is_some());
}

#[tokio::test]
async fn health() {
    let e = env().await;
    let (status, body) = send(&e.app, get_req("/api/health", None)).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(body, json!({ "ok": true, "version": "0.1.0" }));
}

#[tokio::test]
async fn login_me_logout_roundtrip() {
    let e = env().await;
    let (status, body) = send(&e.app, login_req("owner", "secret")).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(body["username"], "owner");
    assert_eq!(body["subsonic"]["u"], "owner");
    assert_eq!(body["subsonic"]["s"].as_str().unwrap().len(), 16);
    let token = body["token"].as_str().unwrap().to_string();

    let (status, me) = send(&e.app, get_req("/api/auth/me", Some(&token))).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(me, json!({ "username": "owner" }));

    // тот же токен в адресе (для <img>/<video>)
    let (status, _) = send(
        &e.app,
        get_req(&format!("/api/auth/me?token={token}"), None),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let logout = Request::builder()
        .method("POST")
        .uri("/api/auth/logout")
        .header("authorization", format!("Bearer {token}"))
        .body(Body::empty())
        .unwrap();
    let (status, body) = send(&e.app, logout).await;
    assert_eq!((status, body), (StatusCode::OK, json!({ "ok": true })));

    let (status, body) = send(&e.app, get_req("/api/auth/me", Some(&token))).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);
    assert_eq!(body["detail"], "сессия истекла, войдите снова");
}

#[tokio::test]
async fn wrong_password_is_401() {
    let e = env().await;
    let (status, body) = send(&e.app, login_req("owner", "nope")).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);
    assert_eq!(body["detail"], "неверный логин или пароль");
}

#[tokio::test]
async fn missing_token_and_expired_session_are_401() {
    let e = env().await;
    let (status, body) = send(&e.app, get_req("/api/auth/me", None)).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);
    assert_eq!(body["detail"], "нужен вход");

    e.state
        .db
        .call(|c| {
            c.execute(
                "INSERT INTO sessions(token, username, created_at, expires_at, device, nd_salt, nd_token) \
                 VALUES ('old','owner',0,1,'','','')",
                [],
            )
            .map(|_| ())
        })
        .await
        .unwrap();
    let (status, _) = send(&e.app, get_req("/api/auth/me", Some("old"))).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);
}

#[tokio::test]
async fn bad_json_is_422_like_fastapi() {
    let e = env().await;
    let req = Request::builder()
        .method("POST")
        .uri("/api/auth/login")
        .header("content-type", "application/json")
        .body(Body::from(r#"{"username":"owner"}"#))
        .unwrap();
    let (status, body) = send(&e.app, req).await;
    assert_eq!(status, StatusCode::UNPROCESSABLE_ENTITY);
    assert!(body["detail"].is_string());
}

#[tokio::test]
async fn unknown_route_without_legacy_is_404() {
    let e = env().await;
    let (status, body) = send(&e.app, get_req("/api/nothing", None)).await;
    assert_eq!(status, StatusCode::NOT_FOUND);
    assert_eq!(body, json!({ "detail": "Not Found" }));
}

#[tokio::test]
async fn unknown_routes_are_proxied_to_legacy() {
    let legacy = serve(Router::new().fallback(legacy_echo)).await;
    let e = env_with(Some(legacy)).await;

    let (status, body) = send(&e.app, get_req("/api/nothing-here?days=7", Some("x"))).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(body["legacy"], true);
    assert_eq!(body["method"], "GET");
    assert_eq!(body["uri"], "/api/nothing-here?days=7");

    // oneshot обходит hyper, поэтому длину тела указываем сами, как это делает настоящий клиент
    let post = Request::builder()
        .method("POST")
        .uri("/api/nothing-here")
        .header("content-length", "5")
        .body(Body::from("hello"))
        .unwrap();
    let (status, body) = send(&e.app, post).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        (body["method"].as_str(), body["body"].as_str()),
        (Some("POST"), Some("hello"))
    );

    // перенесённые маршруты старый сервер не видит
    let (status, body) = send(&e.app, get_req("/api/health", None)).await;
    assert_eq!(status, StatusCode::OK);
    assert!(body.get("legacy").is_none());
}

#[tokio::test]
async fn migrates_a_database_made_by_the_python_server() {
    let tmp = tempfile::tempdir().unwrap();
    let path = tmp.path().join("libra.db");
    {
        let c = rusqlite::Connection::open(&path).unwrap();
        c.execute_batch(
            "CREATE TABLE play_events (id TEXT PRIMARY KEY, username TEXT NOT NULL, track_id TEXT NOT NULL,
                 duration_ms INTEGER NOT NULL, listened_ms INTEGER NOT NULL,
                 started_at INTEGER NOT NULL, ended_at INTEGER NOT NULL);
             CREATE TABLE sessions (token TEXT PRIMARY KEY, username TEXT NOT NULL,
                 created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, device TEXT);
             CREATE TABLE karaoke (x TEXT);
             INSERT INTO sessions VALUES ('t','owner',0,9999999999,'phone');",
        )
        .unwrap();
    }
    for _ in 0..2 {
        // повторный запуск ничего не ломает
        let db = Db::open(&path).unwrap();
        let (genre, salt, karaoke, version, kept) = db
            .call(|c| {
                Ok((
                    has_column(c, "play_events", "genre")?,
                    has_column(c, "sessions", "nd_salt")?,
                    c.query_row(
                        "SELECT count(*) FROM sqlite_master WHERE name='karaoke'",
                        [],
                        |r| r.get::<_, i64>(0),
                    )?,
                    c.query_row("PRAGMA user_version", [], |r| r.get::<_, i64>(0))?,
                    c.query_row("SELECT count(*) FROM sessions WHERE token='t'", [], |r| {
                        r.get::<_, i64>(0)
                    })?,
                ))
            })
            .await
            .unwrap();
        assert!(genre && salt);
        assert_eq!((karaoke, version, kept), (0, 1, 1));
    }
}

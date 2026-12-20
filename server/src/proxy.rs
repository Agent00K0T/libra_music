//! Всё, что ещё не перенесено на Rust, уходит на старый Python-сервер (`LIBRA_LEGACY_URL`).
//! Тело запроса и ответа передаются потоком, поэтому загрузки и скачивания zip не копятся в памяти.
//! Когда последний маршрут перенесён, прокси убирается вместе с настройкой.

use axum::{
    body::Body,
    extract::{Request, State},
    http::{header, HeaderMap, HeaderName},
    response::Response,
};

use crate::{error::ApiError, state::AppState};

const HOP_BY_HOP: [&str; 8] = [
    "connection",
    "keep-alive",
    "proxy-authenticate",
    "proxy-authorization",
    "te",
    "trailer",
    "transfer-encoding",
    "upgrade",
];

fn is_hop_by_hop(name: &HeaderName) -> bool {
    HOP_BY_HOP.contains(&name.as_str())
}

pub async fn proxy(State(st): State<AppState>, req: Request) -> Result<Response, ApiError> {
    let Some(base) = st.cfg.legacy_url.as_deref() else {
        return Err(ApiError::NotFound("Not Found".into()));
    };

    let (parts, body) = req.into_parts();
    let path_and_query = parts.uri.path_and_query().map(|p| p.as_str()).unwrap_or("/");
    let url = format!("{}{}", base.trim_end_matches('/'), path_and_query);

    let mut headers = HeaderMap::new();
    for (name, value) in parts.headers.iter() {
        if *name != header::HOST && !is_hop_by_hop(name) {
            headers.append(name.clone(), value.clone());
        }
    }

    // Пустое тело не отправляем потоком: reqwest сделал бы из GET запрос с chunked.
    let has_body = parts
        .headers
        .get(header::CONTENT_LENGTH)
        .map(|v| v.as_bytes() != b"0")
        .unwrap_or(false)
        || parts.headers.contains_key(header::TRANSFER_ENCODING);

    let mut request = st.http.request(parts.method.clone(), &url).headers(headers);
    if has_body {
        request = request.body(reqwest::Body::wrap_stream(body.into_data_stream()));
    }

    let upstream = request
        .send()
        .await
        .map_err(|e| ApiError::Upstream(format!("старый сервер недоступен: {e}")))?;

    let mut response = Response::builder().status(upstream.status());
    for (name, value) in upstream.headers() {
        // CORS выставляет сам Rust-сервер: иначе заголовки продублируются
        if is_hop_by_hop(name) || name.as_str().starts_with("access-control-") {
            continue;
        }
        response = response.header(name, value);
    }
    response
        .body(Body::from_stream(upstream.bytes_stream()))
        .map_err(|e| ApiError::Internal(format!("ответ прокси: {e}")))
}

//! Вход по токену: Bearer-заголовок или `?token=` (для <img>/<video>, где заголовок не передать).
//! Экстрактор `Credentials` — прямой аналог `Depends(auth)`: хендлеру, которому нужен пользователь,
//! достаточно принять `creds: Credentials`.

use axum::{
    extract::FromRequestParts,
    http::{header, request::Parts},
};
use rusqlite::{params, OptionalExtension};

use crate::{error::ApiError, nd::Credentials, state::AppState, util::now_secs};

/// Токен из значения заголовка `Authorization: Bearer ...` (регистр префикса не важен).
pub fn strip_bearer(value: &str) -> Option<String> {
    let prefix = value.get(..7)?;
    if prefix.eq_ignore_ascii_case("bearer ") {
        Some(value[7..].trim().to_string())
    } else {
        None
    }
}

fn header_token(parts: &Parts) -> Option<String> {
    let value = parts.headers.get(header::AUTHORIZATION)?.to_str().ok()?;
    strip_bearer(value)
}

fn query_token(parts: &Parts) -> Option<String> {
    let query = parts.uri.query()?;
    serde_urlencoded::from_str::<Vec<(String, String)>>(query)
        .ok()?
        .into_iter()
        .find(|(k, _)| k == "token")
        .map(|(_, v)| v)
}

impl FromRequestParts<AppState> for Credentials {
    type Rejection = ApiError;

    async fn from_request_parts(parts: &mut Parts, state: &AppState) -> Result<Self, ApiError> {
        let token = header_token(parts)
            .or_else(|| query_token(parts))
            .filter(|t| !t.is_empty())
            .ok_or_else(|| ApiError::Unauthorized("нужен вход".into()))?;

        let row = state
            .db
            .call(move |c| {
                c.query_row(
                    "SELECT username, nd_salt, nd_token, expires_at FROM sessions WHERE token=?1",
                    params![token],
                    |r| {
                        Ok((
                            r.get::<_, String>(0)?,
                            r.get::<_, String>(1)?,
                            r.get::<_, String>(2)?,
                            r.get::<_, i64>(3)?,
                        ))
                    },
                )
                .optional()
            })
            .await?;

        match row {
            Some((username, salt, token, expires_at)) if expires_at >= now_secs() => {
                Ok(Credentials { username, salt, token })
            }
            _ => Err(ApiError::Unauthorized("сессия истекла, войдите снова".into())),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bearer_parsing() {
        assert_eq!(strip_bearer("Bearer abc"), Some("abc".into()));
        assert_eq!(strip_bearer("bearer   abc  "), Some("abc".into()));
        assert_eq!(strip_bearer("Basic abc"), None);
        assert_eq!(strip_bearer("Bear"), None);
        assert_eq!(strip_bearer("Привет мир"), None); // не паникует на границе символов
    }
}

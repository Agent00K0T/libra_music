//! Мелкие помощники: время и случайные строки.

use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use rand::RngCore;
use std::time::{SystemTime, UNIX_EPOCH};

pub fn now_secs() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

fn random_bytes(n: usize) -> Vec<u8> {
    let mut buf = vec![0u8; n];
    rand::rngs::OsRng.fill_bytes(&mut buf);
    buf
}

/// Аналог `secrets.token_hex(n)`: `n` случайных байт в виде 2n шестнадцатеричных знаков.
pub fn random_hex(n: usize) -> String {
    random_bytes(n).iter().map(|b| format!("{b:02x}")).collect()
}

/// Аналог `secrets.token_urlsafe(n)`: `n` случайных байт в base64url без `=`.
pub fn token_urlsafe(n: usize) -> String {
    URL_SAFE_NO_PAD.encode(random_bytes(n))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hex_and_token_have_expected_shape() {
        assert_eq!(random_hex(8).len(), 16);
        assert!(random_hex(8).chars().all(|c| c.is_ascii_hexdigit()));
        // 32 байта -> 43 знака base64url без заполнения, как у Python
        assert_eq!(token_urlsafe(32).len(), 43);
        assert_ne!(token_urlsafe(32), token_urlsafe(32));
    }
}

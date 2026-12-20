//! Серверный компонент Apple Music по общему протоколу плагинов Libra.
use serde_json::{json, Value};
use std::io::{self, BufRead, Write};

#[tokio::main]
async fn main() {
    let mut line = String::new();
    let response = match io::stdin().lock().read_line(&mut line) {
        Ok(_) => match serde_json::from_str::<Value>(&line) {
            Ok(request) => process(request).await,
            Err(_) => {
                json!({"jsonrpc":"2.0","id":null,"error":{"code":-32700,"message":"неверный JSON"}})
            }
        },
        Err(_) => {
            json!({"jsonrpc":"2.0","id":null,"error":{"code":-32600,"message":"ошибка чтения"}})
        }
    };
    let mut out = io::stdout().lock();
    let _ = serde_json::to_writer(&mut out, &response);
    let _ = writeln!(out);
}

async fn process(request: Value) -> Value {
    let id = request.get("id").cloned().unwrap_or(Value::Null);
    let Some(method) = request.get("method").and_then(Value::as_str) else {
        return json!({"jsonrpc":"2.0","id":id,"error":{"code":-32600,"message":"нет метода"}});
    };
    if request.get("jsonrpc").and_then(Value::as_str) != Some("2.0") {
        return json!({"jsonrpc":"2.0","id":id,"error":{"code":-32600,"message":"неверная версия"}});
    }
    let input = request
        .pointer("/params/input")
        .cloned()
        .unwrap_or(Value::Null);
    let endpoint = std::env::var("LIBRA_ITUNES_SEARCH_URL")
        .unwrap_or_else(|_| "https://itunes.apple.com/search".into());
    match libra_server::routes::apple::plugin_dispatch(method, input, &endpoint).await {
        Ok(result) => json!({"jsonrpc":"2.0","id":id,"result":result}),
        Err(e) => {
            json!({"jsonrpc":"2.0","id":id,"error":{"code":-32000,"message":e.to_string(),"data":{"http_status":e.status().as_u16()}}})
        }
    }
}

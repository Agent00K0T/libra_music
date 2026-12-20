<div align="center">

<img src=".github/images/logo.svg" alt="Libra Music" width="96" height="96">

# Libra Music

[Русский](README.md) · English

**A self-hosted music streaming app for your own library** — a Rust server with shared Kotlin Multiplatform / Compose apps for Linux and Android.

[![Release](https://img.shields.io/github/v/release/Agent00K0T/libra_music?style=flat-square)](https://github.com/Agent00K0T/libra_music/releases)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue?style=flat-square)](LICENSE)
![Platforms](https://img.shields.io/badge/platforms-Linux%20%7C%20Android-informational?style=flat-square)
![Stack](https://img.shields.io/badge/stack-Rust%20%7C%20Kotlin%20Compose-purple?style=flat-square)

</div>

<p align="center">
  <img src=".github/images/desktop-3.png" alt="Libra Music desktop artist page" width="700">
</p>
<p align="center">
  <img src=".github/images/desktop.png" alt="Libra Music player" width="320">
  &nbsp;&nbsp;
  <img src=".github/images/desktop-2.png" alt="Libra Music favorites" width="320">
</p>

> This project was vibe-coded with AI primarily for personal use. Use it at your own risk — rough edges and bugs are possible.

```
 Android (Kotlin/Compose) ─┐                         ┌─ Navidrome (Docker)   catalog & streaming
 Linux (Compose Desktop) ──┴─ HTTPS ─── Proxy ───────┤
                                                     └─ libra-core (Rust)    tags, uploads, stats,
                                                        covers, ReplayGain, plugins
```

## Notable features

- **Material You dynamic colors** from system wallpaper, current cover art, or a custom color.
- **Real-time spectrum visualizer**.
- **ReplayGain** (off by default) — *Track* or *Album* volume leveling. The server reads existing tags or measures loudness in the background without modifying audio files.
- **Built-in tag editor** with multi-artist support and cover replacement on click/tap (file, clipboard, or URL).
- **Music uploads to the server** directly from the app.
- **Listening statistics** with history, a weekday × time-of-day heatmap, and an Android home widget.
- **Offline favorites on Android**, configurable music cache, and streaming quality selection (original or bandwidth-saving).
- **Flexible server connection modes** (configured in `ServerConnection.kt`): direct URL, multi-address failover, custom HTTP headers, and self-signed TLS.
- **Plugin support** (server and client extensions) with their own settings, icons, and per-language files (`i18n/<lang>.json`).

## Prebuilt releases

Prebuilt binaries and checksums (`SHA256SUMS.txt`) are published on the [Releases](https://github.com/Agent00K0T/libra_music/releases) page:

- **Linux (server):** `libra-server-linux-x64`
- **Linux (desktop client):** `libra-music-linux-x64.tar.gz`
- **Android:** `libra-music-android.apk`

## Structure

| Directory | Contents |
|---|---|
| `server/` | **libra-core** Rust service |
| `client/` | Android and Linux apps (Kotlin Multiplatform + Compose) |
| `deploy/` | Example Docker Compose, Navidrome, and proxy configs |
| `tools/` | Helper scripts for checks and packaging |
| `docs/` | Documentation and license register |

## Build from source

Requires Rust/Cargo for the server, JDK 21 and Android SDK for the clients:

```bash
make build-server   # server binary in dist/server-public/
make build-android  # debug-signed APK
make build-linux    # Linux desktop build
make build-all      # all targets

# release-signed APK (requires LIBRA_ANDROID_KEYSTORE and LIBRA_ANDROID_PASSWORD_FILE)
make build-android-signed

# server tests
cargo test --locked --manifest-path server/Cargo.toml
```

See `config/server.env.example` for server configuration. Keep your real settings in `config/server.env` (ignored by Git).

## License

Libra Music project code is released under the [MIT License](LICENSE). Third-party components retain their own licenses — see the [license register](docs/third-party/LICENSE-REGISTER.md) (in Russian).

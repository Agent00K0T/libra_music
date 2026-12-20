<div align="center">

<img src=".github/images/logo.svg" alt="Libra Music" width="96" height="96">

# Libra Music

Русский · [English](README.en.md)

**Личный музыкальный стриминг для собственной библиотеки** — сервер на Rust и приложения для Linux и Android с общим интерфейсом.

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

> Проект создан с помощью ИИ («навайбкоден») в первую очередь для личного пользования. Используйте на свой страх и риск — баги и неровности возможны.

```
 Android (Kotlin/Compose) ─┐                         ┌─ Navidrome (Docker)   каталог и стриминг
 Linux (Compose Desktop) ──┴─ HTTPS ─── Прокси ──────┤
                                                     └─ libra-core (Rust)    теги, загрузка, статистика,
                                                        обложки, ReplayGain, плагины
```

## Чем отличается

- **Динамические цвета Material You** — подстраиваются под обои, обложку трека или выбранный вручную цвет.
- **Визуализатор спектра** в реальном времени.
- **ReplayGain** (по умолчанию выключен) — выравнивание громкости *по треку* или *по альбому*. Сервер читает готовые теги или один раз в фоне измеряет громкость без изменения исходных файлов.
- **Встроенный редактор тегов** с поддержкой нескольких исполнителей на трек и заменой обложки по клику (файл, буфер обмена или ссылка).
- **Загрузка своей музыки на сервер** прямо из приложения.
- **Статистика прослушиваний** с историей, тепловой картой «день недели × время суток» и виджетом на Android.
- **Офлайн-«Любимое» на Android**, кэш музыки и выбор качества (оригинал или экономия трафика).
- **Гибкое подключение к серверу** (настраивается в `ServerConnection.kt`): прямой адрес, несколько адресов с автопереключением, свои HTTP-заголовки и самоподписанный TLS.
- **Поддержка плагинов** (серверных и клиентских) с собственными настройками, иконками и файлами переводов (`i18n/<язык>.json`).

## Готовые сборки

Актуальные пакеты и контрольные суммы (`SHA256SUMS.txt`) публикуются в разделе [Releases](https://github.com/Agent00K0T/libra_music/releases):

- **Linux (сервер):** `libra-server-linux-x64`
- **Linux (клиент):** `libra-music-linux-x64.tar.gz`
- **Android:** `libra-music-android.apk`

## Структура проекта

| Папка | Назначение |
|---|---|
| `server/` | Сервер **libra-core** на Rust |
| `client/` | Приложения для Android и Linux (Kotlin Multiplatform + Compose) |
| `deploy/` | Примеры Docker Compose, конфигурации Navidrome и прокси |
| `tools/` | Вспомогательные скрипты проверок и упаковки |
| `docs/` | Документация и реестр лицензий |

## Сборка из исходников

Нужны Rust/Cargo для сервера, JDK 21 и Android SDK для клиентов:

```bash
make build-server   # сервер в dist/server-public/
make build-android  # APK для разработки
make build-linux    # приложение для Linux
make build-all      # всё сразу

# подписанный APK (нужны LIBRA_ANDROID_KEYSTORE и LIBRA_ANDROID_PASSWORD_FILE)
make build-android-signed

# тесты сервера
cargo test --locked --manifest-path server/Cargo.toml
```

Пример настроек сервера — `config/server.env.example`. Свои настройки храните в `config/server.env` (он исключён из Git).

## Лицензия

Собственный код Libra Music распространяется под [лицензией MIT](LICENSE). Сторонние компоненты сохраняют свои лицензии — подробности в [реестре лицензий](docs/third-party/LICENSE-REGISTER.md).

# libra-core — сервер Libra Music на Rust

Сервис рядом с Navidrome: теги и раскладка файлов, загрузки, статистика и история
прослушиваний, обложки и медиа, корзина, снимок библиотеки для приложений,
скачивание по ссылкам и подписки через личный сервис music-dl.

Все 61 маршрут API перенесены с прежней реализации (чек-лист — в `contract/PORTING.md`).
Отдача треков и метаданные приложения обслуживает этот сервис; Navidrome отвечает
за сканирование файлов, идентификаторы треков и Subsonic-поиск, которым пользуется
сервер. Метаданные правок хранятся в общей базе (`tracks_meta`) и фоном записываются
обратно в файлы вместе с обложкой в максимальном разрешении.

## Сборка и запуск

```sh
cargo build --release --locked   # бинари: libra-server, libra-apple-plugin
make -C .. build-server          # то же через Makefile проекта
```

Настройки — переменные окружения `LIBRA_*` (примеры: `config/server.env.example`
в корне проекта и `packaging/server/server.env.example` для контейнерной установки).
База `libra.db` общая с прежней версией; миграции идемпотентны.

## Плагины

Серверные компоненты подключаются по протоколу из [docs/plugins.md](docs/plugins.md):
отдельный процесс на вызов, JSON-RPC 2.0, пакеты типов `server`/`common`/`platform`.
Apple Music вынесен в отдельный Rust-компонент (`libra-apple-plugin`, пакет в
`plugins/apple/`); собирается `tools/package_apple_plugin.py`. Старые пакеты через
Python entry points напрямую не совместимы.

## Лицензии

Ведомость зависимостей: `THIRD_PARTY_LICENSES.md`, полные тексты:
`THIRD_PARTY_LICENSES.txt` (генерация текстов — `tools/check-rust-notices.sh` в корне проекта).

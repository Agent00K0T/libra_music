# Дополнительные исходники сервера (Rust)

Архив `libra-core-extra-sources-test.tar.zst` дополняет `libra-core-debian-sources-test.tar.zst` и сам по себе не является окончательным юридическим заключением.

В архиве:

- vendored зависимости Rust-сервера (`cargo vendor` строго по `server/Cargo.lock`, контрольные суммы crates.io сверяются при сборке);
- `Cargo.lock`, ведомость лицензий (`THIRD_PARTY_LICENSES.md`) и полные тексты лицензий (`THIRD_PARTY_LICENSES.txt`, сгенерированы cargo-about);
- конфигурация cargo-about (`about.toml`, `about.hbs`) и вывод `rustc --version --verbose` для идентификации тулчейна;
- `SHA256SUMS` по всем файлам архива.

Не входит: Navidrome, Caddy, базовый Debian-образ и его пакеты (для них — архив исходников Debian), сам код проекта (он в репозитории). Лицензии стандартной библиотеки Rust покрыты текстами в `THIRD_PARTY_LICENSES.txt` для crates; перед распространением бинарного файла необходимо дополнительно проверить состав конкретной сборки.

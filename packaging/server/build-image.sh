#!/usr/bin/env bash
# Только перечисленные исходники попадают в контекст контейнера.
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
engine=${CONTAINER_ENGINE:-podman}
image=${LIBRA_SERVER_IMAGE:-localhost/libra-core:test}
cd "$project"
test -f server/THIRD_PARTY_LICENSES.txt || { echo 'Нет server/THIRD_PARTY_LICENSES.txt: перегенерируйте cargo-about (make check-rust-notices).' >&2; exit 1; }
command -v "$engine" >/dev/null || { echo "Не найден контейнерный движок: $engine" >&2; exit 1; }
{
  printf '%s\0' packaging/server/Containerfile server/Cargo.toml server/Cargo.lock \
    server/THIRD_PARTY_LICENSES.md server/THIRD_PARTY_LICENSES.txt server/plugins/apple/plugin.json
  find server/src -type f -name '*.rs' -print0
  find server/src -type f -name '*.sql' -print0
} | tar --null -T - -cf - | "$engine" build -f packaging/server/Containerfile -t "$image" -

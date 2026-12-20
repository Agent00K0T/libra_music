#!/usr/bin/env bash
set -euo pipefail
project=$(cd "$(dirname "$0")/.." && pwd)
command -v cargo-about >/dev/null || { echo 'Для проверки лицензий установите cargo-about 0.9.3.' >&2; exit 1; }
mkdir -p "$project/dist"
work=$(mktemp -d "$project/dist/.notices.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
cd "$project/server"
cargo about generate --locked --fail about.hbs -o "$work/THIRD_PARTY_LICENSES.txt"
if ! cmp -s THIRD_PARTY_LICENSES.txt "$work/THIRD_PARTY_LICENSES.txt"; then
  echo 'Отчёт лицензий Rust устарел. Обновите его и проверьте изменения.' >&2
  exit 1
fi
echo 'Отчёт лицензий Rust соответствует Cargo.lock.'

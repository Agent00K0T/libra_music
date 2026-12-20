#!/usr/bin/env bash
# Исходники Rust-зависимостей сервера: vendored crates и тексты лицензий.
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
output="$project/dist/packages-test"
mkdir -p "$output"
command -v zstd >/dev/null || { echo 'Для упаковки исходников установите zstd.' >&2; exit 1; }
work=$(mktemp -d "$output/.libra-extra.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
cargo vendor --locked --manifest-path "$project/server/Cargo.toml" "$work/vendor" > "$work/vendor-config.toml"
cp "$project/server/Cargo.lock" "$project/server/THIRD_PARTY_LICENSES.txt" \
   "$project/server/THIRD_PARTY_LICENSES.md" "$project/server/about.toml" "$project/server/about.hbs" "$work/"
rustc --version --verbose > "$work/rustc-version.txt"
(cd "$work" && find . -type f -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS)
# Архив нельзя писать внутрь архивируемого каталога: tar увидит изменившийся файл.
archive_tmp=$(mktemp "$output/.libra-extra-archive.XXXXXXXX.tar.zst")
trap 'rm -rf -- "$work"; rm -f -- "$archive_tmp"' EXIT
tar -C "$work" -cf - . | zstd -q -f -T2 -1 -o "$archive_tmp"
mv -f -- "$archive_tmp" "$output/libra-core-extra-sources-test.tar.zst"
printf 'Архив исходников Rust: %s\n' "$output/libra-core-extra-sources-test.tar.zst"

#!/usr/bin/env bash
# Контрольные суммы существующих пробных файлов; происхождение файлов проверяется отдельно.
set -euo pipefail
project=$(cd "$(dirname "$0")/.." && pwd)
cd "$project/dist/packages-test"
files=(
  libra-core-test.tar
  libra-core-debian-sources-test.tar.zst
  libra-core-extra-sources-test.tar.zst
  libra-core-test.spdx.json
  libra-server-setup-test.tar.gz
  libra-music-android-signed-test.apk
  libra-music-test.flatpak
  libra-linux-component-sources-test.tar
  libra-skiko-sources-experimental.tar.gz
  libra-linux-install-ru.md
  libra-linux-install-en.md
)
for file in "${files[@]}"; do
    [[ -s "$file" ]] || { echo "Нет готового файла: $file" >&2; exit 1; }
done
tmp=$(mktemp .SHA256SUMS-test.XXXXXXXX)
trap 'rm -f -- "$tmp"' EXIT
sha256sum "${files[@]}" > "$tmp"
sha256sum -c --status "$tmp"
mv -f -- "$tmp" SHA256SUMS-test
echo 'Контрольные суммы пробных пакетов: dist/packages-test/SHA256SUMS-test'

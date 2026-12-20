#!/usr/bin/env bash
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
engine=${CONTAINER_ENGINE:-podman}
image=${LIBRA_SERVER_IMAGE:-localhost/libra-core:test}
output="$project/dist/packages-test"
mkdir -p "$output"
work=$(mktemp -d "$output/.libra-save.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
if [[ "$engine" == docker ]]; then
  "$engine" save -o "$work/libra-core-test.tar" "$image"
else
  "$engine" save --format docker-archive -o "$work/libra-core-test.tar" "$image"
fi
# Установочные файлы сохраняют структуру репозитория и не включают пользовательскую конфигурацию.
tar -C "$project" -czf "$work/libra-server-setup-test.tar.gz" \
  packaging/server/compose.yaml packaging/server/compose.https.yaml packaging/server/Caddyfile packaging/server/Caddyfile.ip \
  packaging/server/Containerfile packaging/server/build-image.sh \
  packaging/server/setup.sh packaging/server/create-admin.sh packaging/server/start-https.sh packaging/server/server.env.example \
  packaging/server/README.md packaging/server/README.en.md deploy/navidrome.toml LICENSE \
  server/THIRD_PARTY_LICENSES.md server/THIRD_PARTY_LICENSES.txt server/about.toml server/about.hbs
mv -f -- "$work/libra-core-test.tar" "$output/libra-core-test.tar"
mv -f -- "$work/libra-server-setup-test.tar.gz" "$output/libra-server-setup-test.tar.gz"

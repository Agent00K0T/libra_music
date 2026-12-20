#!/usr/bin/env bash
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
engine=${CONTAINER_ENGINE:-podman}
image=${LIBRA_SERVER_IMAGE:-localhost/libra-core:test}
"$project/packaging/server/collect-debian-sources.sh"
source_key=$("$project/packaging/server/debian-source-key.sh")
source_dir="$project/dist/packages-test/debian-sources/$source_key"
output="$project/dist/packages-test"
command -v zstd >/dev/null || { echo 'Для упаковки исходников установите zstd.' >&2; exit 1; }
work=$(mktemp -d "$output/.libra-sources.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
tar -C "$source_dir" -cf - . | zstd -q -T2 -1 -o "$work/libra-core-debian-sources-test.tar.zst"
python3 "$project/tools/check-debian-source-archive.py" "$work/libra-core-debian-sources-test.tar.zst"
mv -f -- "$work/libra-core-debian-sources-test.tar.zst" "$output/libra-core-debian-sources-test.tar.zst"
printf 'Архив исходников Debian: %s\n' "$output/libra-core-debian-sources-test.tar.zst"

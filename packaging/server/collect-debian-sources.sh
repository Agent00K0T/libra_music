#!/usr/bin/env bash
# Получает исходные пакеты точных версий из пробного серверного образа.
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
engine=${CONTAINER_ENGINE:-podman}
image=${LIBRA_SERVER_IMAGE:-localhost/libra-core:test}
source_key=$("$project/packaging/server/debian-source-key.sh")
output="$project/dist/packages-test/debian-sources/$source_key"
mkdir -p "$output"
if [[ -f "$output/SHA256SUMS" && -f "$output/missing.txt" && ! -s "$output/missing.txt" ]] &&
   (cd "$output" && sha256sum --quiet -c SHA256SUMS); then
  echo "Проверенные исходники этого образа уже собраны: $output"
  exit 0
fi
"$engine" image inspect "$image" --format '{{.Id}}' > "$output/first-image-id.txt"
"$engine" run --rm --user 0:0 -v "$output:/sources:rw" --entrypoint sh "$image" -c '
set -eu
sed -i "s/^Types: deb$/Types: deb deb-src/" /etc/apt/sources.list.d/debian.sources
apt-get update -qq
cd /sources
dpkg-query -W -f="\${source:Package}=\${source:Version}\\n" | LC_ALL=C sort -u > packages.txt
: > missing.txt
while IFS= read -r package; do
  [ -n "$package" ] || continue
  if ! apt-get source --download-only "$package" >> download.log 2>&1; then
    printf "%s\\n" "$package" >> missing.txt
  fi
done < packages.txt
if [ -s missing.txt ]; then
  echo "Не удалось получить некоторые исходные пакеты: /sources/missing.txt" >&2
  exit 1
fi
find . -maxdepth 1 -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS
echo "Исходные пакеты получены: $(wc -l < packages.txt)"
'

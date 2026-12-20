#!/usr/bin/env bash
# Подготовка каталогов пробной установки. Существующие настройки не перезаписываются.
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
base=${1:-}
engine=${CONTAINER_ENGINE:-podman}
if [[ -z "$base" || "$base" != /* || "$base" == *"'"* || "$base" == *$'\n'* || "$base" == *$'\r'* ]]; then
  echo "Использование: $0 /абсолютный/путь/к/данным" >&2
  echo 'Путь не должен содержать одинарную кавычку или перевод строки.' >&2
  exit 1
fi
if [[ -e "$base/server.env" || -L "$base/server.env" ]]; then
  echo "Настройки уже существуют: $base/server.env; они не изменены." >&2
  exit 1
fi
command -v "$engine" >/dev/null || { echo "Не найден контейнерный движок: $engine" >&2; exit 1; }
mkdir -p "$base/storage/music" "$base/storage/trash" "$base/core/plugins" "$base/navidrome" "$base/upload" "$base/caddy/data" "$base/caddy/config"
if [[ -L "$base/storage/music" || -L "$base/storage/trash" ]]; then
  echo 'Папки music и trash не должны быть символическими ссылками.' >&2; exit 1
fi
if command -v findmnt >/dev/null && [[ $(findmnt -n -o TARGET -T "$base/storage/music") != "$(findmnt -n -o TARGET -T "$base/storage/trash")" ]]; then
  echo 'Музыка и корзина должны находиться на одном подключённом хранилище.' >&2; exit 1
fi
if [[ ! -e "$base/navidrome/navidrome.toml" && ! -L "$base/navidrome/navidrome.toml" ]]; then
  install -m 600 "$project/deploy/navidrome.toml" "$base/navidrome/navidrome.toml"
fi
userns=host
http_port=80
https_port=443
if [[ "$engine" == podman ]]; then
  userns=keep-id
  http_port=8080
  https_port=8443
fi
umask 077
(set -o noclobber; cat > "$base/server.env" <<ENV
LIBRA_STORAGE_DIR='$base/storage'
LIBRA_CORE_DATA_DIR='$base/core'
LIBRA_NAVIDROME_DATA_DIR='$base/navidrome'
LIBRA_UPLOAD_DIR='$base/upload'
LIBRA_CADDY_DATA_DIR='$base/caddy/data'
LIBRA_CADDY_CONFIG_DIR='$base/caddy/config'
LIBRA_UID=$(id -u)
LIBRA_GID=$(id -g)
LIBRA_USERNS_MODE=$userns
LIBRA_HTTP_PORT=$http_port
LIBRA_HTTPS_PORT=$https_port
LIBRA_PUBLIC_DOMAIN=
LIBRA_SERVER_IMAGE=localhost/libra-core:test
LIBRA_SERVER_PLUGINS=apple
LIBRA_LINK_DOWNLOADS_ENABLED=false
LIBRA_MUSICDL_URL=http://127.0.0.1:8830
LIBRA_MUSICDL_TOKEN=
ENV
)
echo "Настройки сохранены: $base/server.env"
echo "Пробный запуск (без HTTPS): $engine compose --env-file '$base/server.env' -f '$project/packaging/server/compose.yaml' up -d"

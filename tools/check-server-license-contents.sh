#!/usr/bin/env bash
# Проверяет состав пробного образа: бинари Rust-сервера и уведомления о лицензиях.
set -euo pipefail
engine=${CONTAINER_ENGINE:-podman}
image=${LIBRA_SERVER_IMAGE:-localhost/libra-core:test}
"$engine" run --rm --entrypoint sh "$image" -c '
set -eu
test -x /usr/local/bin/libra-server
test -x /opt/libra/plugins/apple/libra-apple-plugin
test -s /usr/share/doc/libra-server/THIRD_PARTY_LICENSES.txt
test -s /usr/share/doc/libra-server/THIRD_PARTY_LICENSES.md
echo "Бинари сервера и уведомления о лицензиях на месте."
'
"$engine" run --rm --entrypoint sh "$image" -c '
set -eu
dpkg-query -W -f='\''${binary:Package}\n'\'' | while IFS= read -r name; do
  name=${name%:*}
  if [ ! -f "/usr/share/doc/$name/copyright" ] && [ ! -f "/usr/share/doc/$name/copyright.gz" ]; then
    echo "нет copyright: $name" >&2
    exit 1
  fi
done
echo "copyright-файлы Debian-пакетов в наличии."
'

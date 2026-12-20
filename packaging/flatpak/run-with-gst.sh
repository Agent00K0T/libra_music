#!/usr/bin/env bash
# Запуск локальной копии Flatpak с предоставленной пользователем совместимой библиотекой LGPL.
set -euo pipefail
if [[ $# != 1 || ! -f "$1" ]]; then
    echo "Usage: $0 /absolute/path/to/modified-gst1-java-core.jar" >&2
    exit 2
fi
jar=$(realpath -- "$1")
jar_dir=$(dirname -- "$jar")
[[ "$jar_dir" != *:* ]] || { echo 'The JAR directory must not contain a colon.' >&2; exit 2; }
command -v flatpak >/dev/null || { echo 'Flatpak is required.' >&2; exit 1; }
exec flatpak run --filesystem="$jar_dir:ro" --command=sh music.libra.Libra -c '
set -eu
replacement=$1
work=$(mktemp -d /var/tmp/libra-lgpl-XXXXXXXX)
trap '\''rm -rf -- "$work"'\'' EXIT HUP INT TERM
cp -R /app/lib/libra-music/. "$work/"
set -- "$work"/lib/app/gst1-java-core-*.jar
[ "$#" -eq 1 ] && [ -f "$1" ] || { echo "Expected exactly one gst1-java-core JAR." >&2; exit 1; }
cp -- "$replacement" "$1"
"$work/bin/libra-music"
' sh "$jar"

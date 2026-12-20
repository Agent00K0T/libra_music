#!/usr/bin/env bash
# Устанавливает проверенный Skiko в отдельный каталог сборки приложения.
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
source="$project/dist/skiko-no-dng-output/libskiko-linux-x64.so"
app="$project/client/composeApp/build/compose/binaries/main/app/libra-music/lib/app"
expected=aed4759932b714ab26537c8a74bf9c3ecc3d3d9938f1a523b0f61e40cc18284d
[[ -d "$app" && -f "$source" ]] || { echo 'Сначала соберите приложение и Skiko без DNG.' >&2; exit 1; }
printf '%s  %s\n' "$expected" "$source" | sha256sum -c --status || { echo 'Библиотека Skiko отличается от проверенной.' >&2; exit 1; }
# Переименование не изменяет библиотеку, если она открыта другим процессом.
tmp=$(mktemp "$app/.libskiko.XXXXXXXX")
install -m 755 "$source" "$tmp"
printf '%s' "$expected" > "$tmp.sha256"
mv -f -- "$tmp" "$app/libskiko-linux-x64.so"
mv -f -- "$tmp.sha256" "$app/libskiko-linux-x64.so.sha256"
echo 'В каталог сборки приложения установлена проверенная библиотека Skiko без DNG.'

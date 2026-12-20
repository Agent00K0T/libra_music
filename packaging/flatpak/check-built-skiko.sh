#!/usr/bin/env bash
# Проверяет, что упаковщик сохранил нативную библиотеку и её сумму.
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
[[ $# == 1 ]] || { echo "Использование: $0 КАТАЛОГ-FLATPAK" >&2; exit 1; }
source="$project/client/composeApp/build/compose/binaries/main/app/libra-music/lib/app/libskiko-linux-x64.so"
packed="$1/files/lib/libra-music/lib/app/libskiko-linux-x64.so"
[[ -f "$source" && -f "$packed" && -f "$packed.sha256" ]] || { echo 'Не найдена библиотека Skiko или её контрольная сумма.' >&2; exit 1; }
cmp -s "$source" "$packed" || { echo 'Упакованная библиотека Skiko отличается от проверенной.' >&2; exit 1; }
expected=$(cat "$packed.sha256")
[[ "$expected" =~ ^[0-9a-f]{64}$ ]] || { echo 'Неверный формат контрольной суммы Skiko.' >&2; exit 1; }
printf '%s  %s\n' "$expected" "$packed" | sha256sum -c --status || { echo 'Контрольная сумма Skiko в Flatpak не совпадает.' >&2; exit 1; }
echo 'Библиотека Skiko и её контрольная сумма в Flatpak совпадают с проверенной сборкой.'

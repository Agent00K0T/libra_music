#!/usr/bin/env bash
# Защита от устаревания уведомлений для проверенного Skiko x86-64.
set -euo pipefail
project=$(cd "$(dirname "$0")/.." && pwd)
cd "$project"
binary=client/composeApp/build/compose/binaries/main/app/libra-music/lib/app/libskiko-linux-x64.so
notice=docs/third-party/client-notices/skia-native
[[ -f "$binary" ]] || { echo 'Не найдена собранная библиотека Skiko.' >&2; exit 1; }
printf '%s  %s\n' \
 aed4759932b714ab26537c8a74bf9c3ecc3d3d9938f1a523b0f61e40cc18284d "$binary" \
 5f787c1dee3c56547f09ccc2906ab5f5293c4d8dd6c8654e573216c38e908dbd docs/third-party/client-notices/skia-a00c390e98-LICENSE.txt \
 e687d7eaab009e3f7f2659533c8c9f83382c34b7fe25822ebb1c066f60105164 "$notice/SHA256SUMS" | sha256sum -c --status || { echo 'Изменились Skiko или его уведомления: требуется повторная проверка лицензий.' >&2; exit 1; }
(cd "$notice" && sha256sum -c --status SHA256SUMS) || { echo 'Изменились уведомления встроенных библиотек Skia.' >&2; exit 1; }
echo 'Уведомления Skia соответствуют проверенной бинарной версии Skiko.'

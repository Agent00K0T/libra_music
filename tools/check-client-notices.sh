#!/usr/bin/env bash
# Уведомления upstream, отсутствующие в самих опубликованных JAR.
set -euo pipefail
project=$(cd "$(dirname "$0")/.." && pwd)
cd "$project"
lock=client/composeApp/gradle.lockfile
grep -Eq '^org\.jetbrains\.kotlinx:kotlinx-io-core-jvm:0\.8\.0=.*desktopRuntimeClasspath' "$lock" || { echo 'Обновите уведомление kotlinx-io.' >&2; exit 1; }
grep -Eq '^org\.jetbrains\.skiko:skiko-awt:0\.9\.22\.2=.*desktopRuntimeClasspath' "$lock" || { echo 'Обновите уведомление Skiko.' >&2; exit 1; }
grep -Eq '^org\.jetbrains\.kotlinx:kotlinx-coroutines-core-jvm:1\.10\.2=.*desktopRuntimeClasspath' "$lock" || { echo 'Обновите уведомление kotlinx.coroutines.' >&2; exit 1; }
grep -Eq '^org\.jetbrains\.kotlinx:kotlinx-serialization-json-jvm:1\.9\.0=.*desktopRuntimeClasspath' "$lock" || { echo 'Обновите уведомление kotlinx.serialization.' >&2; exit 1; }
grep -Eq '^com\.squareup\.okhttp3:okhttp-android:5\.2\.1=.*releaseRuntimeClasspath' "$lock" || { echo 'Обновите исходный список доменов OkHttp для Android.' >&2; exit 1; }
grep -Eq '^com\.squareup\.okhttp3:okhttp-jvm:5\.2\.1=.*desktopRuntimeClasspath' "$lock" || { echo 'Обновите исходный список доменов OkHttp для Linux.' >&2; exit 1; }
printf '%s  %s\n' \
 a126623d2c0c1ca21814828749243869ae2c44c7f6a56ef6074bb87f430b659e docs/third-party/client-notices/kotlinx-io-0.8.0-NOTICE.txt \
 35dd077c24768b53625101cfcc0ad853ae7e2abc08bd2a111a0267760d1406d8 docs/third-party/client-notices/skiko-0.9.22.2-NOTICE.txt \
 1ab6de67ef738bffae63f9aa6a8798a35e87341c83ea28d09c8dc8ca6993232a docs/third-party/client-notices/kotlinx-coroutines-1.10.2-NOTICE.txt \
 ec77bba5c852830abfdefcdefbf4a22577ff4df79ec323a898d5100ca1d6f8d6 docs/third-party/client-notices/kotlinx-serialization-1.9.0-NOTICE.txt | sha256sum -c --status || { echo 'Уведомления клиентов не совпадают с проверенными файлами.' >&2; exit 1; }
printf '%s  %s\n' \
 986879fc41f0a5cc65f5e7d88fa68f6f0d9c366bb620418b8b8045f61a134077 docs/third-party/client-notices/okhttp-psl/public_suffix_list.dat \
 3f3d9e0024b1921b067d6f7f88deb4a60cbe7a78e76c64e3f1d7fc3b779b9d04 docs/third-party/client-notices/okhttp-psl/MPL-2.0.txt | sha256sum -c --status || { echo 'Изменились исходный список OkHttp или текст MPL.' >&2; exit 1; }
echo 'Уведомления kotlinx-io, Skiko, coroutines и serialization соответствуют проверенным версиям.'

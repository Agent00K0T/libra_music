#!/usr/bin/env bash
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
: "${LIBRA_ANDROID_KEYSTORE:?Укажите путь к постоянному ключу в LIBRA_ANDROID_KEYSTORE}"
: "${LIBRA_ANDROID_PASSWORD_FILE:?Укажите путь к файлу пароля в LIBRA_ANDROID_PASSWORD_FILE}"
[[ -f "$LIBRA_ANDROID_KEYSTORE" && -r "$LIBRA_ANDROID_PASSWORD_FILE" ]] || { echo 'Ключ или файл пароля недоступен' >&2; exit 1; }
"$project/tools/check-client-notices.sh"
"$project/tools/check-androidx-source-notices.py"
cd "$project/client"
# Отчёт является инвентаризацией, а не заменяет проверку уведомлений каждого компонента.
./gradlew --init-script ../tools/license-report.init.gradle :composeApp:generateLicenseReport
notice_dir="$project/client/composeApp/build/generated/libra-notices"
rm -rf -- "$notice_dir"
mkdir -p "$notice_dir/third-party"
cp -a composeApp/build/reports/dependency-license/. "$notice_dir/third-party/"
cp "$project/LICENSE" "$notice_dir/LIBRA-LICENSE"
cp "$project/docs/third-party/CLIENT-NOTICES.txt" "$notice_dir/THIRD-PARTY-NOTICES.txt"
cp "$project/docs/third-party/noctalia-LICENSE" "$project/docs/third-party/Apache-2.0.txt" \
   "$project/docs/third-party/GPL-3.0.txt" "$project/docs/third-party/LGPL-3.0.txt" "$notice_dir/third-party/"
cp -a "$project/docs/third-party/client-notices" "$notice_dir/third-party/"
./gradlew :composeApp:assembleRelease -Plibra.includeLicenseReport=true
python3 "$project/tools/check-android-apk-notices.py" composeApp/build/outputs/apk/release/composeApp-release.apk

# Отдельная копия не будет заменена обычной отладочной сборкой.
mkdir -p "$project/dist/packages-test"
install -m 644 composeApp/build/outputs/apk/release/composeApp-release.apk \
  "$project/dist/packages-test/libra-music-android-signed-test.apk"

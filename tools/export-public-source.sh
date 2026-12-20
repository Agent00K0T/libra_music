#!/usr/bin/env bash
# Черновик исходников без истории. Автопроверка не заменяет ручную проверку.
set -euo pipefail
project=$(cd "$(dirname "$0")/.." && pwd)
cd "$project"
for command in git tar gitleaks; do
  command -v "$command" >/dev/null || { echo "Не найдено: $command" >&2; exit 1; }
done
if [[ -n $(git status --porcelain --untracked-files=normal) ]]; then
  echo 'Есть незакоммиченные или новые файлы. Сначала согласуйте итоговый снимок.' >&2
  exit 1
fi
mkdir -p dist/packages-test
work=$(mktemp -d "$project/dist/.public-export.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/source"
git archive --format=tar HEAD | tar -xf - -C "$work/source" \
  --exclude='client/composeApp/src/wasmJsMain' \
  --exclude='client/kotlin-js-store/wasm' \
  --exclude='tools/demo-navidrome.toml' --exclude='tools/demo_events.py' \
  --exclude='tools/devserver.py' --exclude='tools/noctalia-wallpaper-seed.sh' \
  --exclude='tools/web_screenshots.py'
# При обнаружении подозрительных данных архив не создаётся; значения не печатаются.
gitleaks dir "$work/source" --no-banner --redact=100 --exit-code 1 \
  --report-format json --report-path "$work/gitleaks.json"
tar -C "$work/source" -cf - . | gzip -n > "$work/libra-source-candidate.tar.gz"
mv -f "$work/libra-source-candidate.tar.gz" dist/packages-test/libra-source-candidate.tar.gz
printf 'Черновой архив исходников: %s\n' "$project/dist/packages-test/libra-source-candidate.tar.gz"
echo 'Перед публикацией необходима ручная проверка файлов, лицензий и итоговой версии.'

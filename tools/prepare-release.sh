#!/usr/bin/env bash
# Готовит проверочные файлы из одного состояния Git без публикации.
set -euo pipefail
project=$(cd "$(dirname "$0")/.." && pwd)
cd "$project"
: "${JAVA_HOME:?Укажите JAVA_HOME проверенного JDK 21}"
: "${LIBRA_ANDROID_KEYSTORE:?Укажите постоянный ключ Android}"
: "${LIBRA_ANDROID_PASSWORD_FILE:?Укажите файл пароля Android}"
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
[[ -n "$sdk" && -d "$sdk/build-tools" ]] || { echo 'Укажите ANDROID_SDK_ROOT или ANDROID_HOME.' >&2; exit 1; }
[[ -r "$LIBRA_ANDROID_KEYSTORE" && -r "$LIBRA_ANDROID_PASSWORD_FILE" ]] || { echo 'Недоступны ключ или файл пароля Android.' >&2; exit 1; }
for cmd in git make podman flatpak flatpak-builder syft gitleaks cargo-about sha256sum flock python3 xvfb-run; do
  command -v "$cmd" >/dev/null || { echo "Не найдено: $cmd" >&2; exit 1; }
done
mapfile -t signers < <(find "$sdk/build-tools" -mindepth 2 -maxdepth 2 -type f -name apksigner | sort -V)
[[ ${#signers[@]} -gt 0 ]] || { echo 'Не найден apksigner в Android SDK.' >&2; exit 1; }
signer=${signers[${#signers[@]}-1]}
[[ -z $(git status --porcelain --untracked-files=normal) ]] || { echo 'Есть незакоммиченные или новые файлы: нужен единый снимок.' >&2; exit 1; }
commit=$(git rev-parse HEAD)
mkdir -p dist/release-preparation
exec 9>dist/release-preparation/.lock
flock -n 9 || { echo 'Подготовка выпуска уже запущена.' >&2; exit 1; }
work=$(mktemp -d "$project/dist/release-preparation/run.XXXXXXXX")
report="$work/REPORT.md"
printf '# Проверочная подготовка Libra Music\n\nСнимок Git: `%s`\n\n' "$commit" > "$report"
printf 'Проверочные результаты не означают готовности к публикации: лицензии, исходники и ручные проверки ещё требуют оценки.\n\n' >> "$report"
step() {
  local name=$1 log=$2
  shift 2
  printf 'Проверка: %s\n' "$name"
  if "$@" > "$work/$log" 2>&1; then
    printf -- '- Успешно: %s. Журнал: `%s`.\n' "$name" "$log" >> "$report"
  else
    local status=$?
    printf -- '- ОШИБКА: %s (код %s). Журнал: `%s`.\n' "$name" "$status" "$log" >> "$report"
    printf 'Ошибка: %s. Журнал: %s\nОтчёт: %s\n' "$name" "$work/$log" "$report" >&2
    return "$status"
  fi
}
step 'Проверка серверных тестов Rust' server-tests.log cargo test --locked --manifest-path server/Cargo.toml
step 'Сборка пробных пакетов и исходников' build.log make build-test-packages
step 'Сверка лицензий и состава серверного образа' server-licenses.log ./tools/check-server-license-contents.sh
step 'Сверка Rust-зависимостей сервера' rust-notices.log ./tools/check-rust-notices.sh
step 'Подпись Android APK' android-signature.log "$signer" verify --verbose dist/packages-test/libra-music-android-signed-test.apk
step 'Целостность Skiko в Flatpak' skiko-check.log ./packaging/flatpak/check-built-skiko.sh dist/flatpak/build
step 'Редактор обложек с новой Skiko' skiko-crop.log ./tools/test-skiko-crop.sh
step 'Создание и проверка архива исходников' source-export.log make export-public-source
for label in debian fedora; do
  case "$label" in
    debian) vm=${LIBRA_VM_DEBIAN_IMAGE:-$project/dist/vm-tests/debian-overlay.qcow2} ;;
    fedora) vm=${LIBRA_VM_FEDORA_IMAGE:-$project/dist/vm-tests/fedora-overlay.qcow2} ;;
  esac
  if [[ -f "$vm" && -w /dev/kvm ]] && command -v qemu-system-x86_64 >/dev/null && command -v qemu-img >/dev/null && command -v genisoimage >/dev/null; then
    step "Flatpak в подготовленной ВМ $label" "vm-$label.log" ./tools/test-flatpak-vm.sh "$vm" "$label"
  else
    printf -- '- Пропущено: ВМ %s недоступна или нет KVM/инструментов.\n' "$label" >> "$report"
  fi
done
[[ $(git rev-parse HEAD) == "$commit" && -z $(git status --porcelain --untracked-files=normal) ]] || { printf '\nОШИБКА: состояние Git изменилось во время подготовки.\n' >> "$report"; echo "Состояние Git изменилось. Отчёт: $report" >&2; exit 1; }
(cd dist/packages-test && sha256sum -c --status SHA256SUMS-test)
cp dist/packages-test/SHA256SUMS-test "$work/SHA256SUMS"
(cd dist/packages-test && sha256sum libra-source-candidate.tar.gz) >> "$work/SHA256SUMS"
(cd dist/packages-test && sha256sum -c --status "$work/SHA256SUMS")
cat >> "$report" <<'TEXT'

Остаются отдельные проверки перед публикацией:

- Полнота лицензий, исходников и уведомлений для каждого фактического пакета.
- Ручной просмотр исходного архива и конфигураций на личные данные и закрытые материалы.
- Установка и работа приложения на физическом ПК и телефоне, включая реальное воспроизведение и уведомления.
- Проверка внешней серверной установки, HTTPS и восстановления на представительной библиотеке.
- Установка на чистые системы и сочетания Wayland/X11, если они заявляются как поддерживаемые.

Система не публикует проект и не считает эти пункты пройденными автоматически.
TEXT
printf '\nКонтрольные суммы: `%s` (пути относительно `dist/packages-test`).\n' "$work/SHA256SUMS" >> "$report"
printf 'Подготовка пробных файлов завершена. Отчёт: %s\n' "$report"

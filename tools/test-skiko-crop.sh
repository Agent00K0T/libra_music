#!/usr/bin/env bash
# Проверяет редактор обложек с библиотекой Skiko из пробной Linux-сборки.
set -euo pipefail
project=$(cd "$(dirname "$0")/.." && pwd)
: "${JAVA_HOME:?Укажите JAVA_HOME проверенного JDK 21}"
jdk=$(cd "$JAVA_HOME" && pwd)
lib="$project/dist/skiko-no-dng-output"
[[ -f "$lib/libskiko-linux-x64.so" ]] || { echo 'Сначала соберите Skiko без DNG.' >&2; exit 1; }
printf '%s  %s\n' aed4759932b714ab26537c8a74bf9c3ecc3d3d9938f1a523b0f61e40cc18284d "$lib/libskiko-linux-x64.so" | sha256sum -c --status || { echo 'Skiko отличается от проверенного.' >&2; exit 1; }
command -v xvfb-run >/dev/null || { echo 'Не найден xvfb-run для проверки интерфейса.' >&2; exit 1; }
mkdir -p "$project/dist"
work=$(mktemp -d "$project/dist/.skiko-crop-test.XXXXXXXX")
cat > "$work/init.gradle" <<'GRADLE'
allprojects {
    tasks.withType(Test).configureEach {
        systemProperty 'skiko.library.path', System.getenv('LIBRA_TEST_SKIKO')
        outputs.upToDateWhen { false }
    }
}
GRADLE
xvfb-run -a flatpak run --filesystem=home --filesystem="$project" --filesystem="$jdk:ro" --share=network --socket=x11 \
  --env="LIBRA_TEST_PROJECT=$project" --env="LIBRA_TEST_JDK=$jdk" --env="LIBRA_TEST_SKIKO=$lib" --env="LIBRA_TEST_INIT=$work/init.gradle" \
  --command=bash org.gnome.Sdk//49 -c '
    set -euo pipefail
    export JAVA_HOME="$LIBRA_TEST_JDK" PATH="$LIBRA_TEST_JDK/bin:$PATH"
    cd "$LIBRA_TEST_PROJECT"
    exec ./client/gradlew --no-daemon -p client --init-script "$LIBRA_TEST_INIT" :composeApp:desktopTest --tests ru.libra.music.ui.PhotoCropDependencyTest --max-workers=2
  '

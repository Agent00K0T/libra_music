#!/usr/bin/env bash
# Экспериментальная сборка Skiko из исходников без DNG и PIEX. Не устанавливает её.
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
cd "$project"
mkdir -p "$project/dist/skiko-no-dng-cache"
work=$(mktemp -d "$project/dist/.skiko-no-dng.XXXXXXXX")
cache="$project/dist/skiko-no-dng-cache"
sdk=org.gnome.Sdk//49
sdk_commit=faf37bdc962236ef8e61fd0b289fd311f7961cc5a7b4bc11a6e29506d7874003
: "${JAVA_HOME:?Укажите JAVA_HOME для проверенного Temurin 21.0.13.1+2}"
jdk=$(cd "$JAVA_HOME" && pwd)
[[ $(flatpak info --show-commit "$sdk") == "$sdk_commit" ]] || { echo 'Нужна проверенная версия GNOME SDK 49.' >&2; exit 1; }
[[ -x "$jdk/bin/java" ]] || { echo 'Не найден проверенный JDK 21.' >&2; exit 1; }
grep -Fqx 'FULL_VERSION="21.0.13.1+2-LTS"' "$jdk/release" || { echo 'Версия JDK отличается от проверенной.' >&2; exit 1; }
mkdir -p "$cache" "$work/tmp"
fetch() {
    local name=$1 url=$2 hash=$3
    if [[ -f "$cache/$name" ]] && printf '%s  %s\n' "$hash" "$cache/$name" | sha256sum -c --status; then return; fi
    local part="$cache/$name.part"
    curl --fail --location --retry 4 --silent --show-error -o "$part" "$url"
    printf '%s  %s\n' "$hash" "$part" | sha256sum -c --status || { rm -f "$part"; echo "Контрольная сумма $name не совпала." >&2; exit 1; }
    mv "$part" "$cache/$name"
}
fetch skia.tar.gz 'https://github.com/JetBrains/skia/archive/a00c390e98b1a8741f11774c742ff60d767365ac.tar.gz' 1dd869419d837bd6345915fcf50aa74f338cbc33d70f6b07faf325fefd3402ed
fetch skiko.tar.gz 'https://codeload.github.com/JetBrains/skiko/tar.gz/refs/tags/v0.9.22.2' b34ea49eaf4f6038737531c302eb7a32adedbbb842eeb94a855f19620880536e
# Исходники распаковываются только в отдельный каталог сборки.
mkdir -p "$work/skia" "$work/skiko"
tar -xzf "$cache/skia.tar.gz" -C "$work/skia" --strip-components=1
tar -xzf "$cache/skiko.tar.gz" -C "$work/skiko" --strip-components=1
python3 - "$work/skia" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1])
d = {}
exec('def Var(x): return vars[x]\n' + (p / 'DEPS').read_text(), d)
names = {'expat', 'freetype', 'harfbuzz', 'icu', 'libjpeg-turbo', 'libpng', 'libwebp', 'wuffs', 'zlib', 'libavif', 'libgav1', 'highway', 'brotli', 'libyuv', 'opengl-registry', 'egl-registry'}
selected = {k: v for k, v in d['deps'].items() if k.rsplit('/', 1)[-1] in names}
if len(selected) != len(names):
    raise SystemExit('Изменился список исходников Skia.')
(p / 'DEPS-linux-minimal').write_text('deps = ' + repr(selected) + '\n')
PY
TMPDIR="$work/tmp" GIT_SYNC_DEPS_PATH="$work/skia/DEPS-linux-minimal" GIT_SYNC_DEPS_SKIP_EMSDK=1 python3 "$work/skia/tools/git-sync-deps"
python3 - "$work/skiko/skiko" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1])
s = p / 'settings.gradle.kts'
t = s.read_text()
t = t.replace('            classpath("org.jetbrains.compose.internal.build-helpers:publishing:0.1.18")\n', '')
t = t.replace('include("ci")\n', '')
s.write_text(t)
b = p / 'build.gradle.kts'
t = b.read_text().replace('import org.jetbrains.compose.internal.publishing.MavenCentralProperties\n', '')
start = t.find('val mavenCentral = MavenCentralProperties(project)')
if start >= 0:
    end = t.index('tasks.withType<AbstractTestTask>', start)
    t = t[:start] + t[end:]
b.write_text(t)
args = p / 'buildSrc/src/main/kotlin/internal/utils/ArgBuilder.kt'
t = args.read_text()
old = 'file.writeLines(args)'
new = r'file.writeLines(args.map { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" })'
if old in t:
    t = t.replace(old, new)
elif new not in t:
    raise SystemExit('Изменился формат аргументов Skiko.')
args.write_text(t)
link = p / 'buildSrc/src/main/kotlin/LinkSkikoTask.kt'
t = link.read_text()
old = 'repeatedArg(values = objectFiles.files)'
new = 'repeatedArg(values = objectFiles.files.sortedBy { it.absolutePath })'
if old in t:
    t = t.replace(old, new)
elif new not in t:
    raise SystemExit('Изменился формат связывания Skiko.')
link.write_text(t)
PY
flatpak run --filesystem=home --filesystem="$jdk:ro" --share=network --env="LIBRA_SKIKO_WORK=$work" --env="LIBRA_SKIKO_PROJECT=$project" --env="LIBRA_SKIKO_JDK=$jdk" --command=bash "$sdk" -c '
set -euo pipefail
export JAVA_HOME="$LIBRA_SKIKO_JDK" PATH="$LIBRA_SKIKO_JDK/bin:$PATH" TMPDIR="$LIBRA_SKIKO_WORK/tmp"
cd "$LIBRA_SKIKO_WORK/skia"
./bin/gn gen out/Release-linux-x64 --args='"'"'is_official_build=true target_cpu="x64" cc="gcc" cxx="g++" skia_use_dng_sdk=false skia_use_piex=false skia_use_system_expat=false skia_use_system_libjpeg_turbo=false skia_use_system_libpng=false skia_use_system_libwebp=false skia_use_system_zlib=false skia_use_system_freetype2=false skia_use_system_harfbuzz=false skia_pdf_subset_harfbuzz=true skia_use_system_icu=false skia_enable_skottie=true extra_cflags_cc=["-fno-exceptions", "-fno-rtti", "-D_GLIBCXX_USE_CXX11_ABI=0"]'"'"'
ninja -j "${LIBRA_SKIKO_JOBS:-4}" -C out/Release-linux-x64 skia modules
"$LIBRA_SKIKO_PROJECT/client/gradlew" --no-daemon -p "$LIBRA_SKIKO_WORK/skiko/skiko" linkJvmBindingsLinuxX64 -Pskiko.awt.enabled=true -Pskia.dir="$LIBRA_SKIKO_WORK/skia" --max-workers=3 --rerun-tasks
'
binary="$work/skiko/skiko/build/out/link/Release-linux-jvm-x64/libskiko-linux-x64.so"
[[ -s "$binary" ]] || { echo 'Skiko не собран.' >&2; exit 1; }
expected=aed4759932b714ab26537c8a74bf9c3ecc3d3d9938f1a523b0f61e40cc18284d
printf '%s  %s\n' "$expected" "$binary" | sha256sum -c --status || { echo 'Сборка Skiko отличается от проверенной: нужна повторная проверка лицензий и работы.' >&2; exit 1; }
nm -C "$binary" > "$work/skiko-symbols.txt"
if grep -Eq 'dng_|piex::' "$work/skiko-symbols.txt"; then echo 'В библиотеке найдены символы DNG или PIEX.' >&2; exit 1; fi
mkdir -p "$project/dist/skiko-no-dng-output"
install -m 755 "$binary" "$project/dist/skiko-no-dng-output/libskiko-linux-x64.so.new"
mv -f "$project/dist/skiko-no-dng-output/libskiko-linux-x64.so.new" "$project/dist/skiko-no-dng-output/libskiko-linux-x64.so"
printf '%s\n' "$work" > "$project/dist/skiko-no-dng-output/build-dir.txt.new"
mv -f "$project/dist/skiko-no-dng-output/build-dir.txt.new" "$project/dist/skiko-no-dng-output/build-dir.txt"
sha256sum "$binary"
echo "Исходники и результаты сборки: $work"

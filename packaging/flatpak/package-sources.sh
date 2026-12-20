#!/usr/bin/env bash
# Исходники нескольких включённых в пробный Flatpak компонентов; полный аудит выпуска отдельно.
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
cd "$project"
: "${JAVA_HOME:?Укажите JAVA_HOME, использованный для сборки Linux-приложения}"
runtime=client/composeApp/build/compose/binaries/main/app/libra-music/lib/runtime
manifest=packaging/flatpak/music.libra.Libra.yml
lock=client/composeApp/gradle.lockfile
cache=dist/flatpak/source-cache
output=dist/packages-test
mkdir -p "$cache" "$output"

# Не выдаём исходники старых версий за соответствующие новой конфигурации.
fail() { echo "Нельзя собрать архив исходников: $*" >&2; exit 1; }
grep -Fqx '        url: https://download.gnome.org/sources/zenity/4.2/zenity-4.2.2.tar.xz' "$manifest" || fail 'изменилась версия Zenity.'
grep -Fqx '        sha256: 019186a996096ef4fc356e21577b5673f5baa3a29ac8e3d608b753371c18018d' "$manifest" || fail 'изменилась контрольная сумма Zenity.'
grep -Fqx '        commit: 67a7b937895bceec1ae5ccebb10216f63f70ca1b' "$manifest" || fail 'изменилась версия wl-clipboard.'
grep -Eq '^org\.freedesktop\.gstreamer:gst1-java-core:1\.4\.0=.*desktopRuntimeClasspath' "$lock" || fail 'изменилась версия gst1-java-core.'
shopt -s nullglob
gst_jars=(client/composeApp/build/compose/binaries/main/app/libra-music/lib/app/gst1-java-core-*.jar)
[[ ${#gst_jars[@]} == 1 && ${gst_jars[0]##*/} == gst1-java-core-1.4.0-* ]] || fail 'gst1-java-core в приложении не совпадает с версией исходников.'
./tools/check-skiko-native.sh
[[ -r "$JAVA_HOME/release" && -r "$runtime/release" ]] || fail 'нужны JDK и собранное приложение для Linux.'
grep -Fqx 'IMPLEMENTOR="Eclipse Adoptium"' "$JAVA_HOME/release" || fail 'нужен Eclipse Temurin.'
grep -Fqx 'FULL_VERSION="21.0.13.1+2-LTS"' "$JAVA_HOME/release" || fail 'для этого набора исходников нужна версия Temurin 21.0.13.1+2.'
grep -Fqx 'SOURCE=".:git:8799347eca78"' "$JAVA_HOME/release" || fail 'версия исходников Temurin не совпадает.'
grep -Fqx 'JAVA_VERSION="21.0.13.1"' "$runtime/release" || fail 'версия Java в приложении не совпадает.'
cmp -s "$JAVA_HOME/lib/server/libjvm.so" "$runtime/lib/server/libjvm.so" || fail 'виртуальная машина Java не совпадает с собранным приложением.'
cmp -s "$JAVA_HOME/lib/libjava.so" "$runtime/lib/libjava.so" || fail 'библиотека Java не совпадает с собранным приложением.'

download() {
    local name=$1 url=$2 expected=$3 tmp
    if [[ -f "$cache/$name" ]] && printf '%s  %s\n' "$expected" "$cache/$name" | sha256sum -c --status; then
        return
    fi
    tmp=$(mktemp "$cache/.download.XXXXXXXX")
    if ! curl --fail --location --retry 3 --silent --show-error -o "$tmp" "$url" ||
        ! printf '%s  %s\n' "$expected" "$tmp" | sha256sum -c --status; then
        rm -f -- "$tmp"
        echo "Не удалось скачать или проверить $name" >&2
        return 1
    fi
    mv -f -- "$tmp" "$cache/$name"
}

download zenity-4.2.2.tar.xz 'https://download.gnome.org/sources/zenity/4.2/zenity-4.2.2.tar.xz' \
    019186a996096ef4fc356e21577b5673f5baa3a29ac8e3d608b753371c18018d
download OpenJDK21U-jdk-sources_21.0.13.1_2.tar.gz \
    'https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk-sources_21.0.13.1_2.tar.gz' \
    427e3eaec042f61c93258b5a42c86f3ddbad45a2ba95132dd4a3e3c07414bc8c
download gst1-java-core-1.4.0-sources.jar \
    'https://repo.maven.apache.org/maven2/org/freedesktop/gstreamer/gst1-java-core/1.4.0/gst1-java-core-1.4.0-sources.jar' \
    da51b28776901527dbeff1c588e3aec56f0f976cb9211b766297fce1ada694b0

work=$(mktemp -d "$output/.libra-linux-sources.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/sources"
cp "$cache/zenity-4.2.2.tar.xz" "$cache/OpenJDK21U-jdk-sources_21.0.13.1_2.tar.gz" "$work/sources/"
cp "$cache/gst1-java-core-1.4.0-sources.jar" "$work/sources/"

archive_git() {
    local name=$1 remote=$2 commit=$3
    git init -q "$work/$name"
    git -C "$work/$name" remote add origin "$remote"
    git -C "$work/$name" fetch -q --depth=1 origin "$commit"
    [[ $(git -C "$work/$name" rev-parse FETCH_HEAD^{commit}) == "$commit" ]]
    git -C "$work/$name" checkout -q --detach "$commit"
    git -C "$work/$name" archive --format=tar.gz --prefix="$name/" "$commit" > "$work/sources/$name.tar.gz"
}
archive_git wl-clipboard-2.3.0 https://github.com/bugaevc/wl-clipboard.git 67a7b937895bceec1ae5ccebb10216f63f70ca1b
archive_git gst1-java-core-1.4.0 https://github.com/gstreamer-java/gst1-java-core.git 6aa1f3cc93ec276f690fed57f9452bf88101657b

# Все исходные Java-файлы тега должны совпадать с опубликованным Maven source JAR.
python3 - "$work/gst1-java-core-1.4.0/src" "$work/sources/gst1-java-core-1.4.0-sources.jar" docs/third-party/client-notices/gst1-java-core-COPYRIGHT.txt <<'PY'
from pathlib import Path
from zipfile import ZipFile
import re
import sys

src = Path(sys.argv[1])
with ZipFile(sys.argv[2]) as jar:
    names = {name for name in jar.namelist() if name.endswith('.java')}
    local = {str(path.relative_to(src)) for path in src.rglob('*.java')}
    if not names or names != local or any((src / name).read_bytes() != jar.read(name) for name in names):
        sys.exit('Исходники gst1-java-core в Git и Maven различаются.')
    print(f'Исходники gst1-java-core совпадают: {len(names)} Java-файлов')
notices = set()
for path in src.rglob('*.java'):
    for line in path.read_text(encoding='utf-8').splitlines():
        match = re.search(r'Copyright\s*\([cC]\).*', line)
        if match:
            notices.add(match.group(0).strip().rstrip('*/').rstrip())
recorded = set(Path(sys.argv[3]).read_text(encoding='utf-8').splitlines())
if not notices or not notices.issubset(recorded):
    sys.exit('Не все уведомления gst1-java-core включены в выпуск.')
print(f'Уведомления gst1-java-core проверены: {len(notices)}')
PY
cp packaging/flatpak/run-with-gst.sh "$work/sources/"
cp packaging/flatpak/LGPL-RELINK.md "$work/sources/"

cat > "$work/sources/README.txt" <<'EOF'
Исходники отдельных компонентов пробной Linux-сборки Libra Music:

Zenity 4.2.2: https://download.gnome.org/sources/zenity/4.2/zenity-4.2.2.tar.xz
wl-clipboard 2.3.0: https://github.com/bugaevc/wl-clipboard, commit 67a7b937895bceec1ae5ccebb10216f63f70ca1b
gst1-java-core 1.4.0: https://github.com/gstreamer-java/gst1-java-core, commit 6aa1f3cc93ec276f690fed57f9452bf88101657b
Сверенный архив Maven: https://repo.maven.apache.org/maven2/org/freedesktop/gstreamer/gst1-java-core/1.4.0/gst1-java-core-1.4.0-sources.jar
Замена библиотеки в Flatpak: LGPL-RELINK.md и run-with-gst.sh
Eclipse Temurin 21.0.13.1+2: https://github.com/adoptium/temurin21-binaries/releases/tag/jdk-21.0.13.1%2B2
Skiko, Skia и GCC 15.2.0: см. отдельный архив libra-skiko-sources-experimental.tar.gz.
Метаданные Temurin: https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk-sources_21.0.13.1_2.tar.gz.json

Это не полный набор исходников и не полное подтверждение условий распространения.
GNOME Platform устанавливается отдельно; её компоненты и остальные зависимости требуют отдельной проверки.
EOF
(cd "$work/sources" && sha256sum ./*.tar.* ./*.jar ./run-with-gst.sh ./LGPL-RELINK.md > SHA256SUMS && sha256sum -c SHA256SUMS >/dev/null)
tar -C "$work/sources" -cf "$work/libra-linux-component-sources-test.tar" .
mv -f -- "$work/libra-linux-component-sources-test.tar" "$output/libra-linux-component-sources-test.tar"
echo "Исходники отдельных компонентов Linux: $output/libra-linux-component-sources-test.tar"

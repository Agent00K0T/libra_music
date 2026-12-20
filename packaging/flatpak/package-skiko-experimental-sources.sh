#!/usr/bin/env bash
# Пробный архив исходников Skiko; не заменяет проверку полного выпуска.
set -euo pipefail
project=$(cd "$(dirname "$0")/../.." && pwd)
cd "$project"
[[ $# == 1 ]] || { echo "Использование: $0 КАТАЛОГ-СБОРКИ" >&2; exit 1; }
build=$(realpath "$1")
[[ -f "$build/skia/DEPS" && -f "$build/skiko/skiko/build.gradle.kts" ]] || { echo 'Не найден каталог экспериментальной сборки.' >&2; exit 1; }
binary="$build/skiko/skiko/build/out/link/Release-linux-jvm-x64/libskiko-linux-x64.so"
app="$project/client/composeApp/build/compose/binaries/main/app/libra-music/lib/app/libskiko-linux-x64.so"
printf '%s  %s\n' aed4759932b714ab26537c8a74bf9c3ecc3d3d9938f1a523b0f61e40cc18284d "$binary" | sha256sum -c --status || { echo 'Собранный Skiko отличается от проверенного.' >&2; exit 1; }
cmp -s "$binary" "$app" || { echo 'Исходники Skiko не соответствуют библиотеке приложения.' >&2; exit 1; }
cache="$project/dist/skiko-no-dng-cache"
output="$project/dist/packages-test"
mkdir -p "$output" "$cache"
work=$(mktemp -d "$output/.skiko-sources.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/sources"
check_copy() {
    local input=$1 hash=$2
    printf '%s  %s\n' "$hash" "$input" | sha256sum -c --status || { echo "Неверная контрольная сумма: $input" >&2; exit 1; }
    cp "$input" "$work/sources/"
}
fetch() {
    local name=$1 url=$2 hash=$3 part="$cache/$1.part"
    if [[ -f "$cache/$name" ]] && printf '%s  %s\n' "$hash" "$cache/$name" | sha256sum -c --status; then return; fi
    curl --fail --location --retry 4 --silent --show-error -o "$part" "$url"
    printf '%s  %s\n' "$hash" "$part" | sha256sum -c --status || { echo "Неверная контрольная сумма: $name" >&2; exit 1; }
    mv "$part" "$cache/$name"
}
fetch gcc-15.2.0-5115c7e.tar.gz 'https://github.com/gcc-mirror/gcc/archive/5115c7e447fc07457443df874bf57840e8316d5f.tar.gz' 0a1cfcef7d3903f706c94ceba9f49a08bf3acd8ce5258270f7f3016290f7c4ee
fetch freedesktop-sdk-4535d0f.tar.gz 'https://gitlab.com/freedesktop-sdk/freedesktop-sdk/-/archive/4535d0fa4894628fdf49999ac5c2aacd138a6035/freedesktop-sdk-4535d0fa4894628fdf49999ac5c2aacd138a6035.tar.gz' dea5d9ed63b15d98c3e258fbcc9e1f23cb656957fa8491415d2ee2076bfbe02e
check_copy "$cache/skia.tar.gz" 1dd869419d837bd6345915fcf50aa74f338cbc33d70f6b07faf325fefd3402ed
check_copy "$cache/skiko.tar.gz" b34ea49eaf4f6038737531c302eb7a32adedbbb842eeb94a855f19620880536e
check_copy "$cache/gcc-15.2.0-5115c7e.tar.gz" 0a1cfcef7d3903f706c94ceba9f49a08bf3acd8ce5258270f7f3016290f7c4ee
check_copy "$cache/freedesktop-sdk-4535d0f.tar.gz" dea5d9ed63b15d98c3e258fbcc9e1f23cb656957fa8491415d2ee2076bfbe02e
python3 - "$build/skia" "$work" <<'PY'
from pathlib import Path
import re, subprocess, sys
skia, work = map(Path, sys.argv[1:])
d = {}
exec('def Var(x): return vars[x]\n' + (skia / 'DEPS').read_text(), d)
names = 'expat freetype harfbuzz icu libjpeg-turbo libpng libwebp wuffs zlib libavif libgav1 highway brotli libyuv opengl-registry egl-registry'.split()
ninja_dir = skia / 'out/Release-linux-x64'
ninja_files = list(ninja_dir.rglob('*.ninja'))
if not ninja_files:
    raise SystemExit('Не найдены правила сборки Skia.')
inputs = set()
for path in ninja_files:
    for line in path.read_text(errors='replace').splitlines():
        if line.startswith('build '):
            inputs.update(re.findall(r'third_party/externals/([^/\s]+)', line))
if not inputs or inputs - set(names):
    raise SystemExit(f'Неучтённые внешние исходники в правилах Skia: {sorted(inputs - set(names))}')
(work / 'sources/skia-ninja-external-inputs.txt').write_text('\n'.join(sorted(inputs)) + '\n')
print('Внешние каталоги в правилах Ninja покрыты исходными архивами:', ', '.join(sorted(inputs)))
for name in names:
    rel = 'third_party/externals/' + name
    commit = d['deps'][rel].rsplit('@', 1)[1]
    path = skia / rel
    got = subprocess.check_output(['git', '-C', str(path), 'rev-parse', 'HEAD'], text=True).strip()
    if got != commit:
        raise SystemExit(f'Версия {name} не совпадает с DEPS.')
    if subprocess.check_output(['git', '-C', str(path), 'status', '--porcelain'], text=True):
        raise SystemExit(f'В исходниках {name} обнаружены изменения.')
    with (work / 'sources' / (name + '-' + commit + '.tar.gz')).open('wb') as out:
        archive = subprocess.Popen(['git', '-C', str(path), 'archive', '--format=tar.gz', '--prefix=' + name + '/', commit], stdout=out)
        if archive.wait():
            raise SystemExit(f'Не удалось сохранить исходники {name}.')
    print(name, commit)
notices = Path('docs/third-party/client-notices/skia-native')
external = skia / 'third_party/externals'
# Два заголовка Skia содержат отдельную лицензию Khronos, не общий LICENSE Skia.
khronos = (notices / 'khronos-spirv-LICENSE.txt').read_text(encoding='utf-8')
for name in ('spirv.h', 'GLSL.std.450.h'):
    header = (skia / 'src/sksl' / name).read_text(encoding='utf-8')
    if header.split('*/', 1)[0] + '*/\n' != khronos:
        raise SystemExit(f'Лицензия Khronos не совпадает с исходным {name}.')
# Сохраняем авторов всех внутренних исходников и заголовков, попавших в зависимости Ninja.
result = subprocess.run(['ninja', '-C', str(ninja_dir), '-t', 'deps'],
                        stdout=subprocess.PIPE, text=True, check=True)
paths, zlib_paths, external_paths, icu_double_paths = set(), set(), set(), set()
for line in result.stdout.splitlines():
    entry = line.strip()
    if not entry.startswith('../../'):
        continue
    path = (ninja_dir / entry).resolve()
    if path.is_file() and path.is_relative_to(skia):
        if entry.startswith('../../third_party/externals/zlib/'):
            zlib_paths.add(path)
        elif entry.startswith('../../third_party/externals/'):
            external_paths.add(path)
            if entry.startswith('../../third_party/externals/icu/source/i18n/double-conversion'):
                icu_double_paths.add(path)
        elif not entry.startswith('../../third_party/externals/'):
            paths.add(path)
if not paths:
    raise SystemExit('Не найдены зависимости скомпилированных файлов Skia.')
copyrights = set()
for path in paths:
    for line in path.read_text(encoding='utf-8', errors='replace').splitlines()[:60]:
        line = line.strip(' /*#\t')
        if line.lower().startswith('copyright '):
            copyrights.add(line)
recorded = set((notices / 'skia-file-copyrights.txt').read_text(encoding='utf-8').splitlines())
if not copyrights or copyrights - recorded:
    raise SystemExit(f'Не сохранены уведомления Skia: {sorted(copyrights - recorded)}')
print(f'Уведомления авторов Skia проверены: {len(copyrights)}; заголовки Khronos: 2.')
zlib_copyrights = set()
for path in zlib_paths:
    for line in path.read_text(encoding='utf-8', errors='replace').splitlines()[:60]:
        line = line.strip(' /*#\t')
        if line.lower().startswith('copyright ') and re.search(r'\b\d{4}\b', line):
            zlib_copyrights.add(line)
recorded_zlib = set((notices / 'zlib-file-copyrights.txt').read_text(encoding='utf-8').splitlines())
if not zlib_copyrights or zlib_copyrights - recorded_zlib:
    raise SystemExit(f'Не сохранены уведомления zlib: {sorted(zlib_copyrights - recorded_zlib)}')
external_copyrights = set()
for path in external_paths:
    for line in path.read_text(encoding='utf-8', errors='replace').splitlines()[:60]:
        line = line.strip(' /*#\t')
        if line.lower().startswith('copyright ') and re.search(r'\b\d{4}\b', line):
            external_copyrights.add(line)
recorded_external = set((notices / 'external-file-copyrights.txt').read_text(encoding='utf-8').splitlines())
if not external_copyrights or external_copyrights - recorded_external:
    raise SystemExit(f'Не сохранены уведомления внешних компонентов: {sorted(external_copyrights - recorded_external)}')
icu_notices = (notices / 'icu-double-conversion-NOTICES.txt').read_text(encoding='utf-8')
if not icu_double_paths:
    raise SystemExit('Не найдены зависимости ICU double-conversion.')
for path in icu_double_paths:
    header = []
    for line in path.read_text(encoding='utf-8', errors='replace').splitlines():
        if line.startswith('//') or not line.strip():
            header.append(line)
        else:
            break
    if not header or '\n'.join(header).strip() not in icu_notices:
        raise SystemExit(f'Не сохранена лицензия ICU double-conversion: {path.name}.')
print(f'Уведомления zlib: {len(zlib_copyrights)}; внешних компонентов: {len(external_copyrights)}; файлы ICU double-conversion: {len(icu_double_paths)}.')
pairs = {
    'expat/expat/COPYING': 'expat-COPYING.txt',
    'freetype/docs/FTL.TXT': 'freetype-FTL.txt',
    'freetype/LICENSE.TXT': 'freetype-LICENSE.txt',
    'harfbuzz/COPYING': 'harfbuzz-COPYING.txt',
    'icu/LICENSE': 'icu-LICENSE.txt',
    'libjpeg-turbo/LICENSE.md': 'jpeg-LICENSE.md',
    'libpng/LICENSE': 'png-LICENSE.txt',
    'libwebp/COPYING': 'webp-COPYING.txt',
    'libwebp/PATENTS': 'webp-PATENTS.txt',
    'wuffs/LICENSE': 'wuffs-LICENSE.txt',
    'zlib/LICENSE': 'zlib-LICENSE.txt',
}
for source, notice in pairs.items():
    if (external / source).read_bytes() != (notices / notice).read_bytes():
        raise SystemExit(f'Уведомление {notice} не совпадает с исходниками.')
if (skia / 'LICENSE').read_bytes() != Path('docs/third-party/client-notices/skia-a00c390e98-LICENSE.txt').read_bytes():
    raise SystemExit('Лицензия Skia не совпадает с исходниками.')
print('Тексты лицензий сверены с исходниками.')
PY
sdk=org.gnome.Sdk//49
[[ $(flatpak info --show-commit "$sdk") == faf37bdc962236ef8e61fd0b289fd311f7961cc5a7b4bc11a6e29506d7874003 ]] || { echo 'Изменилась версия GNOME SDK.' >&2; exit 1; }
flatpak run --command=cat "$sdk" /usr/manifest.json > "$work/sources/gnome-sdk-manifest.json"
cp packaging/flatpak/build-skiko-no-dng.sh "$work/sources/"
cp "$build/skia/out/Release-linux-x64/args.gn" "$work/sources/skia-args.gn"
sha256sum "$binary" | awk '{print $1}' > "$work/sources/skiko.sha256"
cp -a docs/third-party/client-notices/skia-native "$work/sources/notices"
cp docs/third-party/client-notices/skia-a00c390e98-LICENSE.txt docs/third-party/GPL-3.0.txt "$work/sources/"
cat > "$work/sources/README.txt" <<'TEXT'
Experimental source bundle for the custom Linux Skiko build, not a complete
source bundle for Libra Music or its Flatpak runtime. skia.tar.gz and
skiko.tar.gz are upstream snapshots; the build script applies the local build
changes. The dependency archives are Git snapshots at the revisions in
Skia DEPS. gcc-15.2.0-5115c7e.tar.gz is the GCC source revision identified by
the pinned SDK manifest; freedesktop-sdk-4535d0f.tar.gz includes its build
recipes and GCC patches. The GCC source and SDK archive hashes were recorded
locally after retrieval; they are not independently published checksums.
The SDK manifest also records build prerequisites and their source checksums.
skia-ninja-external-inputs.txt lists external source directories referenced by
the generated Ninja build rules; each listed directory has a source archive.
This checks rule coverage, not which code was linked or every build input.
skiko.sha256 records the binary found in the selected build directory; this
alone does not prove that the bundled sources produced that binary.
Before release, verify corresponding source completeness, all applicable
notices, and that this bundle matches the exact distributed binary. The
included notices describe this custom build but are not a final inventory.
TEXT
(cd "$work/sources" && find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS && sha256sum -c --status SHA256SUMS)
tar -C "$work" -cf - sources | gzip -n > "$work/libra-skiko-sources-experimental.tar.gz"
mv "$work/libra-skiko-sources-experimental.tar.gz" "$output/"
sha256sum "$output/libra-skiko-sources-experimental.tar.gz"

#!/usr/bin/env python3
"""Сверяет вложенные лицензионные файлы runtime-архивов с готовым APK."""
from collections import defaultdict
from hashlib import sha256
from io import BytesIO
from pathlib import Path
from subprocess import run
from zipfile import ZipFile
import sys

project = Path(__file__).resolve().parent.parent
apk_path = Path(sys.argv[1]) if len(sys.argv) == 2 else None
if apk_path is None or not apk_path.is_file():
    sys.exit('Укажите путь к готовому APK.')


def is_notice(name):
    name = name.lower()
    base = name.rsplit('/', 1)[-1]
    return base.startswith(('license', 'licence', 'notice', 'copying')) or name in (
        'meta-inf/al2.0', 'meta-inf/lgpl2.1')


def artifact_notices(archive, prefix=''):
    for info in archive.infolist():
        if info.is_dir():
            continue
        name = info.filename
        if is_notice(name):
            yield prefix + name, archive.read(info)
        elif name == 'classes.jar' or (name.startswith('libs/') and name.endswith('.jar')):
            with ZipFile(BytesIO(archive.read(info))) as inner:
                yield from artifact_notices(inner, prefix + name + '!')


result = run([
    str(project / 'client/gradlew'), '--quiet', '--init-script',
    str(project / 'tools/android-artifacts.init.gradle'), ':composeApp:listReleaseLicenseArtifacts',
], cwd=project / 'client', text=True, capture_output=True)
if result.returncode:
    sys.exit('Не удалось получить Android-зависимости Gradle:\n' + result.stderr)
artifacts = []
for line in result.stdout.splitlines():
    if line.startswith('LIBRA_LICENSE_ARTIFACT\t'):
        _, coordinate, filename = line.split('\t', 2)
        artifacts.append((coordinate, Path(filename)))
if not artifacts:
    sys.exit('Gradle не вернул ни одного Android-архива.')

# У текущего APK есть одна нативная библиотека AndroidX для четырёх архитектур.
# Если состав изменится, его лицензии нужно проверить до выпуска.
graphics = [path for coordinate, path in artifacts if coordinate == 'androidx.graphics:graphics-path:1.0.1']
if len(graphics) != 1:
    sys.exit('Версия или состав нативной библиотеки AndroidX изменились.')
with ZipFile(graphics[0]) as source, ZipFile(apk_path) as apk:
    expected_native = {
        'lib/' + name.removeprefix('jni/'): source.read(name)
        for name in source.namelist()
        if name.startswith('jni/') and name.endswith('.so')
    }
    actual_native = {name: apk.read(name) for name in apk.namelist()
                     if name.startswith('lib/') and name.endswith('.so')}
    if len(expected_native) != 4 or actual_native != expected_native:
        sys.exit('Нативные библиотеки APK отличаются от graphics-path: проверьте состав и лицензии.')
print('Нативные библиотеки Android: 4 файла совпадают с архивом AndroidX graphics-path 1.0.1.')
psl = run([sys.executable, str(project / 'tools/check-okhttp-psl.py'), 'android', str(apk_path)])
if psl.returncode:
    sys.exit('Не прошла проверка исходного списка доменов OkHttp.')

with ZipFile(apk_path) as apk:
    available = {sha256(apk.read(info)).digest() for info in apk.infolist()
                 if not info.is_dir() and info.filename.startswith(('assets/', 'META-INF/'))
                 and is_notice(info.filename)}

missing = defaultdict(list)
count = 0
for coordinate, path in artifacts:
    if path.suffix not in ('.jar', '.aar'):
        sys.exit(f'Неизвестный формат Android-зависимости: {coordinate} ({path.name})')
    with ZipFile(path) as archive:
        for name, data in artifact_notices(archive):
            count += 1
            if sha256(data).digest() not in available:
                missing[coordinate].append(name)
if missing:
    for coordinate, names in sorted(missing.items()):
        print(f'{coordinate}: отсутствуют идентичные файлы: {", ".join(names)}', file=sys.stderr)
    sys.exit('В APK не найдены некоторые уведомления из архивов зависимостей.')
print(f'Проверено Android-архивов: {len(artifacts)}; файлов лицензий и уведомлений: {count}.')
print('Совпадение файлов не доказывает полноту уведомлений исходных проектов или состав APK после оптимизации.')

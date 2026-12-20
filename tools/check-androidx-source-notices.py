#!/usr/bin/env python3
"""Сверяет исходные архивы AndroidX с проверенным снимком и ищет уведомления."""
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
from pathlib import Path
from urllib.request import urlopen
from zipfile import ZipFile
import json
import sys

root = Path(__file__).resolve().parent.parent
snapshot = json.loads((root / 'docs/third-party/androidx-source-snapshot.json').read_text())
lock = root / 'client/composeApp/gradle.lockfile'
coordinates = {
    line.split('=', 1)[0] for line in lock.read_text().splitlines()
    if line.startswith('androidx.') and 'releaseRuntimeClasspath' in line.split('=', 1)[-1].split(',')
}
artifacts = snapshot['artifacts']
if len(artifacts) != len(coordinates) or {a['coordinate'] for a in artifacts} != coordinates:
    sys.exit('Зависимости AndroidX изменились: требуется новая проверка исходников.')
cache = root / 'dist/license-cache/androidx-sources'
cache.mkdir(parents=True, exist_ok=True)
apache = (root / 'docs/third-party/Apache-2.0.txt').read_bytes().strip()

def check(item):
    group, artifact, version = item['coordinate'].split(':')
    name = f'{artifact}-{version}-sources.jar'
    target = cache / f'{group}-{name}'
    if not target.is_file() or sha256(target.read_bytes()).hexdigest() != item['sha256']:
        url = f'https://dl.google.com/dl/android/maven2/{group.replace(".", "/")}/{artifact}/{version}/{name}'
        with urlopen(url, timeout=30) as response:
            data = response.read(20_000_001)
        if len(data) > 20_000_000 or sha256(data).hexdigest() != item['sha256']:
            raise ValueError(f'{item["coordinate"]}: не совпала контрольная сумма исходного архива')
        target.write_bytes(data)
    with ZipFile(target) as jar:
        paths = [name for name in jar.namelist() if not name.endswith('/') and
                 name.rsplit('/', 1)[-1].lower().startswith(('notice', 'license', 'copying'))]
        if len(paths) != item['license_count']:
            raise ValueError(f'{item["coordinate"]}: изменились файлы уведомлений')
        for path in paths:
            data = jar.read(path)
            if sha256(data).hexdigest() != snapshot['license_sha256'] or data.strip() not in apache:
                raise ValueError(f'{item["coordinate"]}: требуется проверить {path}')
    return len(paths)

try:
    with ThreadPoolExecutor(max_workers=8) as pool:
        count = sum(pool.map(check, artifacts))
except Exception as error:
    sys.exit(f'Проверка исходников AndroidX не прошла: {error}')
print(f'Проверено архивов AndroidX: {len(artifacts)}; текстов Apache 2.0: {count}; отдельных NOTICE нет.')
print('Исходные архивы не являются точным перечнем APK и не заменяют проверки репозиториев и готового выпуска.')

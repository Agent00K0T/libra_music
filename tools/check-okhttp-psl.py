#!/usr/bin/env python3
"""Сверяет исходный список доменов с ресурсом OkHttp в пакете."""
# Адаптация формата генератора OkHttp 5.2.1, Copyright (C) 2017 Square, Inc.
# Оригинальный генератор распространяется по Apache-2.0; текст лицензии:
# docs/third-party/Apache-2.0.txt.
# https://github.com/square/okhttp/blob/parent-5.2.1/okhttp/src/jvmTest/kotlin/okhttp3/internal/publicsuffix/PublicSuffixListGenerator.kt
from pathlib import Path
from struct import pack
from zipfile import ZipFile
import sys

root = Path(__file__).resolve().parent.parent
notices = root / 'docs/third-party/client-notices/okhttp-psl'
rules, exceptions = set(), set()
for line in (notices / 'public_suffix_list.dat').read_bytes().splitlines():
    if not line.strip() or line.startswith(b'//'):
        continue
    (exceptions if line.startswith(b'!') else rules).add(line.removeprefix(b'!'))
parts = [b''.join(rule + b'\n' for rule in sorted(group)) for group in (rules, exceptions)]
expected = b''.join(pack('>I', len(part)) + part for part in parts)
def read_member(archive, name):
    try:
        return archive.read(name)
    except KeyError:
        sys.exit(f'В архиве отсутствует файл OkHttp PSL: {name}')

if len(sys.argv) != 3 or sys.argv[1] not in ('android', 'desktop'):
    sys.exit('Укажите android APK или desktop каталог сборки Flatpak.')
if sys.argv[1] == 'android':
    with ZipFile(sys.argv[2]) as apk:
        actual = read_member(apk, 'assets/PublicSuffixDatabase.list')
        for name in ('public_suffix_list.dat', 'MPL-2.0.txt', 'NOTICE.txt'):
            if read_member(apk, 'assets/third-party/client-notices/okhttp-psl/' + name) != (notices / name).read_bytes():
                sys.exit(f'В APK отсутствует или изменён файл OkHttp PSL: {name}')
else:
    app = Path(sys.argv[2]) / 'files'
    jars = list((app / 'lib/libra-music/lib/app').glob('okhttp-jvm-5.2.1-*.jar'))
    if len(jars) != 1:
        sys.exit('Не найден единственный архив OkHttp 5.2.1.')
    with ZipFile(jars[0]) as jar:
        actual = read_member(jar, 'okhttp3/internal/publicsuffix/PublicSuffixDatabase.list')
    for name in ('public_suffix_list.dat', 'MPL-2.0.txt', 'NOTICE.txt'):
        path = app / 'share/licenses/music.libra.Libra/client-notices/okhttp-psl' / name
        if not path.is_file() or path.read_bytes() != (notices / name).read_bytes():
            sys.exit(f'В Flatpak отсутствует или изменён файл OkHttp PSL: {name}')
if actual != expected:
    sys.exit('Ресурс OkHttp не соответствует сохранённому исходному списку.')
print('OkHttp PSL: ресурс воспроизведён из исходного списка, лицензия и уведомление присутствуют.')

#!/usr/bin/env python3
"""Проверить, что переводы содержат те же строки и параметры, что и исходные ресурсы."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1] / 'client/composeApp/src/commonMain/composeResources'
PARAMETER = re.compile(r'%(?:\d+\$)?[sdif]')


def read(path: Path) -> dict[str, str]:
    result = {}
    for node in ET.parse(path).getroot().findall('string'):
        name = node.attrib['name']
        if name in result:
            raise ValueError(f'{path}: повторяется {name}')
        result[name] = ''.join(node.itertext())
    return result


def main() -> int:
    original = read(ROOT / 'values/strings.xml')
    errors = []
    paths = sorted(ROOT.glob('values-*/strings.xml'))
    if not (ROOT / 'values-en/strings.xml').is_file():
        errors.append('Отсутствует английский перевод')
    for path in paths:
        translated = read(path)
        for name in sorted(original.keys() - translated.keys()):
            errors.append(f'{path}: нет {name}')
        for name in sorted(translated.keys() - original.keys()):
            errors.append(f'{path}: лишняя строка {name}')
        for name in original.keys() & translated.keys():
            if sorted(PARAMETER.findall(original[name])) != sorted(PARAMETER.findall(translated[name])):
                errors.append(f'{path}: параметры строки {name} не совпадают')
    if errors:
        print('\n'.join(errors), file=sys.stderr)
        return 1
    print(f'Ресурсы переводов согласованы: {len(original)} строк.')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())

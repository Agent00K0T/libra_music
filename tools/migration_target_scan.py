"""Повторно просканировать папки файлов, ошибочно отмеченных отсутствующими после переноса."""
from __future__ import annotations

import argparse
import json
import re
import sqlite3
import subprocess
from pathlib import Path, PurePosixPath

_ID_PATH = re.compile(r'^[a-f0-9]{2}/[a-f0-9]{32}\.[a-z0-9]+$')


def collect(library: Path, nav_path: Path, journal_path: Path) -> tuple[list[str], list[str]]:
    nav = sqlite3.connect(nav_path.resolve().as_uri() + '?mode=ro', uri=True)
    journal = sqlite3.connect(journal_path.resolve().as_uri() + '?mode=ro', uri=True)
    root = library.resolve(strict=True)
    targets, missing = set(), []
    for track_id, new_path in journal.execute('''SELECT n.track_id,f.new_path FROM migration_nav n
            JOIN migration_files f ON f.old_path=n.old_path'''):
        row = nav.execute('SELECT path,missing,library_id FROM media_file WHERE id=?', (track_id,)).fetchone()
        if row is None or row[0] != new_path:
            raise ValueError('ID или путь записи Navidrome изменился')
        if not row[1]:
            continue
        if not _ID_PATH.fullmatch(new_path):
            raise ValueError('Недопустимый путь ID')
        path = (root / new_path).resolve(strict=True)
        if not path.is_relative_to(root) or not path.is_file():
            raise ValueError('Отсутствует файл, помеченный как отсутствующий')
        missing.append(track_id)
        targets.add(f'{int(row[2])}:{PurePosixPath(new_path).parent}')
    return sorted(targets), missing


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--library', required=True, type=Path)
    ap.add_argument('--navidrome-db', required=True, type=Path)
    ap.add_argument('--journal', required=True, type=Path)
    ap.add_argument('--navidrome-data', required=True, type=Path)
    ap.add_argument('--image', default='deluan/navidrome:0.64.2')
    ap.add_argument('--uid-gid', required=True)
    args = ap.parse_args()
    if not re.fullmatch(r'\d+:\d+', args.uid_gid):
        raise ValueError('Неверные UID:GID')
    targets, missing = collect(args.library, args.navidrome_db, args.journal)
    if targets:
        cmd = ['docker', 'run', '--rm', '--network', 'none', '--user', args.uid_gid,
               '--mount', f'type=bind,source={args.library.resolve()},target=/music,readonly',
               '--mount', f'type=bind,source={args.navidrome_data.resolve()},target=/data',
               args.image, 'scan', '--full', '-c', '/data/navidrome.toml',
               '--musicfolder', '/music', '--datafolder', '/data', '--loglevel', 'error']
        for target in targets:
            cmd.extend(['--target', target])
        subprocess.run(cmd, check=True)
    remaining_targets, remaining = collect(args.library, args.navidrome_db, args.journal)
    print(json.dumps({'initial_missing': len(missing), 'target_folders': len(targets),
                      'remaining_missing': len(remaining), 'remaining_folders': len(remaining_targets)}))
    if remaining:
        raise SystemExit(1)


if __name__ == '__main__':
    main()

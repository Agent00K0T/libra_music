"""Проверка переноса копий выбранных реальных треков в выделенном scratchpad."""
from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import sqlite3
import subprocess
from pathlib import Path

from libra_core.artwork import ArtRegistry
from libra_core.migration_coordinator import MigrationCoordinator
from libra_core.migration_files import FileMigration
from libra_core.migration_navidrome import seed_folders


class MemoryDatabase:
    def __init__(self, conn: sqlite3.Connection):
        self.conn = conn

    def connect(self) -> sqlite3.Connection:
        return self.conn


def clone(path: Path) -> sqlite3.Connection:
    source = sqlite3.connect(path.resolve().as_uri() + '?mode=ro', uri=True)
    dest = sqlite3.connect(':memory:', isolation_level=None)
    source.backup(dest)
    source.close()
    dest.row_factory = sqlite3.Row
    return dest


def checksum(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open('rb') as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--source-root', required=True, type=Path)
    ap.add_argument('--navidrome-db', required=True, type=Path)
    ap.add_argument('--libra-db', required=True, type=Path)
    ap.add_argument('--scratch', required=True, type=Path)
    ap.add_argument('--navidrome-config', type=Path, help='проверить повторное сканирование в изолированном контейнере')
    ap.add_argument('--navidrome-image', default='deluan/navidrome:0.64.2')
    ap.add_argument('--navidrome-executable', type=Path)
    ap.add_argument('--navidrome-loader', type=Path)
    ap.add_argument('--navidrome-bwrap', action='store_true', help='изолированно выполнить Navidrome на ПК')
    ap.add_argument('--seed-folders', action='store_true', help='подготовить ID папок Navidrome до сканирования')
    args = ap.parse_args()
    source_root = args.source_root.resolve(strict=True)
    scratch = args.scratch.resolve(strict=True)
    if scratch == source_root or scratch.is_relative_to(source_root):
        raise ValueError('Scratchpad не должен находиться внутри библиотеки')
    root = scratch / 'music'
    root.mkdir()
    core = clone(args.libra_db)
    if args.navidrome_config:
        data = scratch / 'navdata'
        data.mkdir()
        disk = sqlite3.connect(data / 'navidrome.db', isolation_level=None)
        memory = clone(args.navidrome_db)
        memory.backup(disk)
        memory.close()
        nav = disk
        nav.row_factory = sqlite3.Row
        shutil.copy2(args.navidrome_config, data / 'navidrome.toml')
    else:
        nav = clone(args.navidrome_db)
    rows = nav.execute('''WITH d AS (SELECT pid FROM media_file WHERE missing=0 GROUP BY pid HAVING COUNT(*)>1)
      SELECT DISTINCT m.id,m.path FROM media_file m JOIN d ON d.pid=m.pid
      LEFT JOIN playlist_tracks p ON p.media_file_id=m.id LEFT JOIN annotation a ON a.item_id=m.id
      WHERE m.missing=0 ORDER BY (p.id IS NOT NULL) DESC,(a.item_id IS NOT NULL) DESC LIMIT 8''').fetchall()
    if not rows:
        raise ValueError('Нет подходящих файлов')
    selected = {r['id'] for r in rows}
    placeholders = ','.join('?' for _ in selected)
    nav.execute(f'UPDATE media_file SET missing=1 WHERE id NOT IN ({placeholders})', tuple(selected))
    core.execute('DELETE FROM trash')  # только копия БД; файлы корзины не участвуют в тесте
    expected_content = {}
    for row in rows:
        source = (source_root / row['path']).resolve(strict=True)
        if not source.is_relative_to(source_root) or not source.is_file():
            raise ValueError('Недопустимый исходный путь')
        dest = root / row['path']
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, dest)
        expected_content[row['id']] = checksum(dest)
    tracks_before = {r['id']: (r['title'], r['album_id']) for r in nav.execute(f'SELECT id,title,album_id FROM media_file WHERE id IN ({placeholders})', tuple(selected))}
    playlist_before = [tuple(r) for r in nav.execute('SELECT * FROM playlist_tracks ORDER BY id')]
    annotation_before = [tuple(r) for r in nav.execute('SELECT * FROM annotation ORDER BY user_id,item_id,item_type')]
    art = ArtRegistry(MemoryDatabase(core))
    old_art = {r['id']: art.resolve(r['path']) for r in rows}
    mover = FileMigration(root, scratch / 'migration.sqlite')
    try:
        coordinator = MigrationCoordinator(mover, art, nav)
        coordinator.plan()
        coordinator.apply()
        coordinator.apply()
        if args.seed_folders:
            items = mover.db.execute('''SELECT n.track_id,f.new_path FROM migration_nav n
                JOIN migration_files f ON f.old_path=n.old_path''').fetchall()
            seed_folders(nav, items)
        if args.navidrome_config:
            nav.close()
            if args.navidrome_executable and args.navidrome_loader and args.navidrome_bwrap:
                command = ['bwrap', '--unshare-net', '--ro-bind', '/usr', '/usr', '--ro-bind', '/etc', '/etc',
                           '--symlink', 'usr/lib', '/lib', '--symlink', 'usr/lib', '/lib64', '--proc', '/proc',
                           '--dev', '/dev', '--ro-bind', str(args.navidrome_loader), '/loader',
                           '--ro-bind', str(args.navidrome_executable), '/navidrome', '--ro-bind', str(root), '/music',
                           '--bind', str(data), '/data', '/loader', '/navidrome', 'scan', '--full', '-c', '/data/navidrome.toml',
                           '--musicfolder', '/music', '--datafolder', '/data', '--loglevel', 'error']
            elif args.navidrome_executable and args.navidrome_loader:
                raise ValueError('Для корректных путей Navidrome требуется --navidrome-bwrap')
            elif args.navidrome_executable or args.navidrome_loader:
                raise ValueError('Нужны исполняемый файл Navidrome и его загрузчик')
            else:
                command = ['docker', 'run', '--rm', '--network', 'none', '--user', '0:0',
                           '--mount', f'type=bind,source={root},target=/music,readonly',
                           '--mount', f'type=bind,source={data},target=/data',
                           args.navidrome_image, 'scan', '--full', '-c', '/data/navidrome.toml',
                           '--musicfolder', '/music', '--datafolder', '/data', '--loglevel', 'error']
            completed = subprocess.run(command, capture_output=True, text=True, timeout=300, cwd=scratch)
            if completed.returncode:
                raise RuntimeError('Сканирование копии Navidrome не удалось: ' + completed.stderr[-1000:])
            nav = sqlite3.connect(data / 'navidrome.db', isolation_level=None)
            nav.row_factory = sqlite3.Row
        changed = 0
        for track_id in selected:
            new = nav.execute('SELECT path FROM media_file WHERE id=?', (track_id,)).fetchone()[0]
            rec = nav.execute('SELECT title,album_id,missing FROM media_file WHERE id=?', (track_id,)).fetchone()
            if (rec is None or rec['missing'] or (rec['title'], rec['album_id']) != tracks_before[track_id]
                    or checksum(root / new) != expected_content[track_id] or art.resolve(new) != old_art[track_id]):
                changed += 1
        playlists_ok = playlist_before == [tuple(r) for r in nav.execute('SELECT * FROM playlist_tracks ORDER BY id')]
        annotations_ok = annotation_before == [tuple(r) for r in nav.execute('SELECT * FROM annotation ORDER BY user_id,item_id,item_type')]
        print(json.dumps({'files': len(selected), 'content_or_art_mismatches': changed,
                          'playlists_equal': playlists_ok, 'annotations_equal': annotations_ok}))
        if changed or not playlists_ok or not annotations_ok:
            raise SystemExit(1)
    finally:
        mover.close()


if __name__ == '__main__':
    main()

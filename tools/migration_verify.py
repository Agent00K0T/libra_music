"""Проверка результатов ID-миграции по журналу и защищённому Git-снимку баз."""
from __future__ import annotations

import argparse
import json
import itertools
import sqlite3
import subprocess
from pathlib import Path

from libra_core.artwork import ArtRegistry


class MemoryDatabase:
    def __init__(self, conn: sqlite3.Connection):
        self.conn = conn

    def connect(self) -> sqlite3.Connection:
        return self.conn


def snapshot(repo: Path, ref: str, name: str) -> sqlite3.Connection:
    data = subprocess.run(['git', '--git-dir', str(repo), 'show', f'{ref}:{name}'],
                          check=True, stdout=subprocess.PIPE).stdout
    conn = sqlite3.connect(':memory:', isolation_level=None)
    conn.row_factory = sqlite3.Row
    conn.deserialize(data)
    if conn.execute('PRAGMA quick_check').fetchone()[0] != 'ok':
        raise ValueError('Резервная копия повреждена')
    return conn


def read_copy(path: Path) -> sqlite3.Connection:
    source = sqlite3.connect(path.resolve(strict=True).as_uri() + '?mode=ro', uri=True)
    memory = sqlite3.connect(':memory:', isolation_level=None)
    source.backup(memory)
    source.close()
    memory.row_factory = sqlite3.Row
    if memory.execute('PRAGMA quick_check').fetchone()[0] != 'ok':
        raise ValueError('Рабочая база повреждена')
    return memory


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--library', required=True, type=Path)
    ap.add_argument('--navidrome-db', required=True, type=Path)
    ap.add_argument('--libra-db', required=True, type=Path)
    ap.add_argument('--journal', required=True, type=Path)
    ap.add_argument('--backup-repo', required=True, type=Path)
    args = ap.parse_args()
    root = args.library.resolve(strict=True)
    j = read_copy(args.journal)
    ref = j.execute("SELECT value FROM migration_meta WHERE key='backup_ref'").fetchone()[0]
    if not ref.startswith('refs/heads/snapshot-'):
        raise ValueError('Недопустимая ссылка на резервную копию')
    nav_before, core_before = snapshot(args.backup_repo, ref, 'navidrome.db'), snapshot(args.backup_repo, ref, 'libra.db')
    nav_after, core_after = read_copy(args.navidrome_db), read_copy(args.libra_db)
    before, after = ArtRegistry(MemoryDatabase(core_before)), ArtRegistry(MemoryDatabase(core_after))
    rows = j.execute('''SELECT n.old_path,f.new_path,n.track_id,f.size,f.mtime_ns,f.status
        FROM migration_nav n JOIN migration_files f ON f.old_path=n.old_path''').fetchall()
    trash = j.execute('SELECT old_path,new_path FROM migration_trash').fetchall()
    if not rows or len(rows) != j.execute('SELECT count(*) FROM migration_files').fetchone()[0]:
        raise ValueError('Журнал неполон')
    mappings = {r['old_path']: r['new_path'] for r in rows}
    mappings.update({r['old_path']: r['new_path'] for r in trash})
    failures = {'files': 0, 'nav_paths': 0, 'art': 0, 'album_covers': 0, 'dates': 0, 'trash': 0}
    nav_paths = {r['id']: r['path'] for r in nav_after.execute('SELECT id,path FROM media_file')}
    for r in rows:
        if nav_paths.get(r['track_id']) != r['new_path']:
            failures['nav_paths'] += 1
        old, new = root / r['old_path'], root / r['new_path']
        try:
            st = new.stat()
            if (r['status'] != 'moved' or old.exists() or not new.is_file()
                    or st.st_size != r['size'] or st.st_mtime_ns != r['mtime_ns']):
                failures['files'] += 1
        except OSError:
            failures['files'] += 1
    for old, new in mappings.items():
        registered = before.album(before.group(old)) is not None or before.track_row(old) is not None
        after_registered = after.album(after.group(new)) is not None or after.track_row(new) is not None
        if registered != after_registered or (registered and before.resolve(old) != after.resolve(new)):
            failures['art'] += 1
    # У альбома обложка раньше выбиралась по первому треку по диску и номеру.
    first_tracks = {}
    for row in nav_before.execute('''SELECT id,path,album_id FROM media_file WHERE missing=0
        ORDER BY album_id,coalesce(disc_number,0),coalesce(track_number,0),id'''):
        if row['album_id']:
            first_tracks.setdefault(row['album_id'], row['path'])
    for old in first_tracks.values():
        if old not in mappings:
            failures['album_covers'] += 1
            continue
        old_row = before.album(before.group(old))
        new_row = after.album(after.group(mappings[old]))
        old_own = before.track_row(old)
        if old_row is None and old_own is None:
            if new_row is not None or after.track_row(mappings[old]) is not None:
                failures['album_covers'] += 1
        else:
            old_front = (old_row['art'] if old_row else '') or before.resolve(old)
            new_front = (new_row['art'] if new_row else '') or after.resolve(mappings[old])
            if old_front != new_front:
                failures['album_covers'] += 1
    dates_before = {r['rel_path']: r['file_time'] for r in core_before.execute('SELECT rel_path,file_time FROM file_dates')}
    dates_after = {r['rel_path']: r['file_time'] for r in core_after.execute('SELECT rel_path,file_time FROM file_dates')}
    expected_dates = {mappings.get(path, path): value for path, value in dates_before.items()}
    failures['dates'] = len(set(expected_dates.items()) ^ set(dates_after.items()))
    trash_before = {r['id']: (mappings.get(r['rel_path'], r['rel_path']), r['stored'], r['info']) for r in core_before.execute('SELECT id,rel_path,stored,info FROM trash')}
    trash_after = {r['id']: (r['rel_path'], r['stored'], r['info']) for r in core_after.execute('SELECT id,rel_path,stored,info FROM trash')}
    failures['trash'] = len(set(trash_before.items()) ^ set(trash_after.items()))
    def table(conn, query):
        return [tuple(r) for r in conn.execute(query)]
    columns_before = [r['name'] for r in nav_before.execute('PRAGMA table_info(media_file)')]
    columns_after = [r['name'] for r in nav_after.execute('PRAGMA table_info(media_file)')]
    if columns_before != columns_after:
        raise ValueError('Схема Navidrome изменилась')
    stable_columns = [name for name in columns_before if name not in {'path', 'folder_id', 'updated_at'}]
    selected = ','.join('"' + name.replace('"', '""') + '"' for name in stable_columns)
    left = nav_before.execute('SELECT ' + selected + ' FROM media_file ORDER BY id')
    right = nav_after.execute('SELECT ' + selected + ' FROM media_file ORDER BY id')
    field_changes: dict[str, int] = {}
    for old_row, new_row in itertools.zip_longest(left, right):
        if old_row is None or new_row is None:
            field_changes['record_count'] = field_changes.get('record_count', 0) + 1
            continue
        for name, old_value, new_value in zip(stable_columns, old_row, new_row):
            if old_value != new_value:
                field_changes[name] = field_changes.get(name, 0) + 1
    checks = {
        'media_fields': not field_changes,
        'track_metadata': table(nav_before, 'SELECT id,pid,album_id,title,missing FROM media_file ORDER BY id') == table(nav_after, 'SELECT id,pid,album_id,title,missing FROM media_file ORDER BY id'),
        'albums': table(nav_before, 'SELECT id,name,missing FROM album ORDER BY id') == table(nav_after, 'SELECT id,name,missing FROM album ORDER BY id'),
        'artists': table(nav_before, 'SELECT id,name,missing FROM artist ORDER BY id') == table(nav_after, 'SELECT id,name,missing FROM artist ORDER BY id'),
        'playlist_names': table(nav_before, 'SELECT id,name,public,owner_id FROM playlist ORDER BY id') == table(nav_after, 'SELECT id,name,public,owner_id FROM playlist ORDER BY id'),
        'playlists': table(nav_before, 'SELECT * FROM playlist_tracks ORDER BY id') == table(nav_after, 'SELECT * FROM playlist_tracks ORDER BY id'),
        'annotations': table(nav_before, 'SELECT * FROM annotation ORDER BY user_id,item_id,item_type') == table(nav_after, 'SELECT * FROM annotation ORDER BY user_id,item_id,item_type'),
        'play_events': table(core_before, 'SELECT * FROM play_events ORDER BY id') == table(core_after, 'SELECT * FROM play_events ORDER BY id'),
    }
    print(json.dumps({'tracks': len(rows), 'trash_items': len(trash), 'errors': failures, 'checks': checks, 'field_changes': field_changes}))
    if any(failures.values()) or not all(checks.values()):
        raise SystemExit(1)


if __name__ == '__main__':
    main()

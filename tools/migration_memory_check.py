"""Проверить перенос реестра на копиях двух SQLite-баз, полученных по stdin.

Формат: две базы, перед каждой — 8-байтовая длина big-endian. Исходные файлы
не открываются и не изменяются; отчёт содержит только количества.
"""
from __future__ import annotations

import hashlib
import json
import sqlite3
import struct
import sys
import time
import uuid
from pathlib import Path, PurePosixPath

from libra_core.album_index import AlbumIndex, AmbiguousAlbum
from libra_core.artwork import ArtRegistry
from libra_core.migration_core import apply_core_paths
from libra_core.migration_navidrome import update_paths
from libra_core.tags import AUDIO_EXTS, Tags


def read_database() -> sqlite3.Connection:
    prefix = sys.stdin.buffer.read(8)
    if len(prefix) != 8:
        raise ValueError('Нет длины копии базы')
    size = struct.unpack('>Q', prefix)[0]
    data = bytearray(sys.stdin.buffer.read(size))
    if len(data) != size:
        raise ValueError('Копия базы обрезана')
    # Сериализованная копия находится только в памяти и не использует WAL-файлы.
    data[18:20] = b'\x01\x01'
    db = sqlite3.connect(':memory:', isolation_level=None)
    db.row_factory = sqlite3.Row
    db.deserialize(data)
    return db


class MemoryDatabase:
    def __init__(self, conn: sqlite3.Connection):
        self.conn = conn

    def connect(self) -> sqlite3.Connection:
        return self.conn


def main() -> None:
    started = time.monotonic()
    nav, core = read_database(), read_database()
    registry = ArtRegistry(MemoryDatabase(core))
    rows = nav.execute('''SELECT id,path,coalesce(artist,'') AS artist,coalesce(album_artist,'') AS album_artist,coalesce(album,'') AS album,
        coalesce(album_id,'') AS album_id,coalesce(disc_number,0) AS disc_number,coalesce(track_number,0) AS track_number
        FROM media_file WHERE missing=0 ORDER BY album_id,disc_number,track_number,id''').fetchall()
    pairs, groups, tags, folders = [], {}, {}, {}
    for row in rows:
        old = row['path']
        ident = hashlib.sha256(row['id'].encode()).hexdigest()[:32]
        new = ident[:2] + '/' + ident + Path(old).suffix.lower()
        folder = str(PurePosixPath(old).parent)
        group = 'nd-album:' + row['album_id'] if row['album_id'] else 'folder:' + uuid.uuid5(uuid.NAMESPACE_URL, folder).hex
        if folder in folders and folders[folder] != group:
            raise ValueError('В папке несколько альбомов')
        folders[folder] = group
        pairs.append((old, new))
        groups[old] = group
        tags[old] = Tags(artists=[row['artist']] if row['artist'] else [], album_artist=row['album_artist'], album=row['album'])
    trash_pairs = []
    for row in core.execute('SELECT rel_path,info FROM trash'):
        old = row['rel_path']
        if json.loads(row['info']).get('extra') or Path(old).suffix.lower() not in AUDIO_EXTS:
            continue
        ident = hashlib.sha256(('trash:' + old).encode()).hexdigest()[:32]
        new = ident[:2] + '/' + ident + Path(old).suffix.lower()
        folder = str(PurePosixPath(old).parent)
        groups[old] = folders.get(folder, 'folder:' + uuid.uuid5(uuid.NAMESPACE_URL, folder).hex)
        trash_pairs.append((old, new))
    expected = {old: registry.resolve(old) for old, _ in pairs + trash_pairs}
    known = {old: registry.album(registry.group(old)) is not None or registry.track_row(old) is not None
             for old, _ in pairs + trash_pairs}
    dates = {r['rel_path']: r['file_time'] for r in core.execute('SELECT rel_path,file_time FROM file_dates')}
    playlist_before = [tuple(r) for r in nav.execute('SELECT id,playlist_id,media_file_id FROM playlist_tracks ORDER BY id')]
    annotations_before = [tuple(r) for r in nav.execute('SELECT * FROM annotation ORDER BY user_id,item_id,item_type')]
    tracks_before = [tuple(r) for r in nav.execute('SELECT id,pid,album_id,title,missing FROM media_file ORDER BY id')]
    apply_core_paths(registry, pairs, tags, trash_pairs, groups)
    update_paths(nav, [(r['id'], old, new) for r, (old, new) in zip(rows, pairs)])
    playlist_ok = playlist_before == [tuple(r) for r in nav.execute('SELECT id,playlist_id,media_file_id FROM playlist_tracks ORDER BY id')]
    annotations_ok = annotations_before == [tuple(r) for r in nav.execute('SELECT * FROM annotation ORDER BY user_id,item_id,item_type')]
    tracks_ok = tracks_before == [tuple(r) for r in nav.execute('SELECT id,pid,album_id,title,missing FROM media_file ORDER BY id')]
    mismatched = sum(registry.resolve(new) != expected[old] for old, new in pairs + trash_pairs if known[old])
    date_mismatches = sum(core.execute('SELECT file_time FROM file_dates WHERE rel_path=?', (new,)).fetchone()[0] != dates[old]
                          for old, new in pairs + trash_pairs if old in dates)
    index = AlbumIndex(registry.db)
    ambiguous = 0
    seen = set()
    for tag in tags.values():
        from libra_core.album_index import album_key
        key = album_key(tag)
        if key in seen:
            continue
        seen.add(key)
        try:
            index.find(tag)
        except AmbiguousAlbum:
            ambiguous += 1
    print(json.dumps({'tracks': len(pairs), 'trash': len(trash_pairs), 'art_mismatches': mismatched,
                      'date_mismatches': date_mismatches, 'ambiguous_album_aliases': ambiguous,
                      'playlist_links_unchanged': playlist_ok, 'annotations_unchanged': annotations_ok,
                      'track_ids_and_metadata_unchanged': tracks_ok,
                      'seconds': round(time.monotonic() - started, 2)}, ensure_ascii=False))
    if mismatched or date_mismatches or ambiguous or not (playlist_ok and annotations_ok and tracks_ok):
        raise SystemExit(1)


if __name__ == '__main__':
    main()

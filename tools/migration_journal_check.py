"""Проверить точный журнал переноса на копиях трёх баз в памяти ПК."""
from __future__ import annotations

import json
import uuid
from pathlib import PurePosixPath

from migration_memory_check import MemoryDatabase, read_database
from libra_core.album_index import AlbumIndex, AmbiguousAlbum, album_key
from libra_core.artwork import ArtRegistry
from libra_core.migration_core import apply_core_paths
from libra_core.migration_navidrome import update_paths
from libra_core.tags import Tags


def main() -> None:
    nav, core, journal = read_database(), read_database(), read_database()
    registry = ArtRegistry(MemoryDatabase(core))
    rows = journal.execute('''SELECT n.old_path,f.new_path,n.track_id,n.artist,n.album_artist,n.album,
        n.album_id,n.disc,n.track FROM migration_nav n JOIN migration_files f ON f.old_path=n.old_path
        ORDER BY n.album_id,n.disc,n.track,n.track_id''').fetchall()
    if not rows or len(rows) != journal.execute('SELECT count(*) FROM migration_files').fetchone()[0]:
        raise ValueError('Журнал неполон')
    if journal.execute("SELECT count(*) FROM migration_files WHERE status <> 'planned'").fetchone()[0]:
        raise ValueError('Перенос по журналу уже начался')
    pairs = [(r['old_path'], r['new_path']) for r in rows]
    tags = {r['old_path']: Tags(artists=[r['artist']] if r['artist'] else [],
                                album_artist=r['album_artist'], album=r['album']) for r in rows}
    groups = {r['old_path']: ('nd-album:' + r['album_id'] if r['album_id'] else
              'folder:' + uuid.uuid5(uuid.NAMESPACE_URL, str(PurePosixPath(r['old_path']).parent)).hex) for r in rows}
    trash = journal.execute('SELECT old_path,new_path,album_group FROM migration_trash').fetchall()
    trash_pairs = [(r['old_path'], r['new_path']) for r in trash]
    groups.update({r['old_path']: r['album_group'] for r in trash})
    expected = {old: registry.resolve(old) for old, _ in pairs + trash_pairs}
    known = {old: registry.album(registry.group(old)) is not None or registry.track_row(old) is not None
             for old, _ in pairs + trash_pairs}
    dates = {r['rel_path']: r['file_time'] for r in core.execute('SELECT rel_path,file_time FROM file_dates')}
    playlists = [tuple(r) for r in nav.execute('SELECT * FROM playlist_tracks ORDER BY id')]
    annotations = [tuple(r) for r in nav.execute('SELECT * FROM annotation ORDER BY user_id,item_id,item_type')]
    metadata = [tuple(r) for r in nav.execute('SELECT id,pid,album_id,title,missing FROM media_file ORDER BY id')]
    apply_core_paths(registry, pairs, tags, trash_pairs, groups)
    update_paths(nav, [(r['track_id'], r['old_path'], r['new_path']) for r in rows])
    art_errors = sum(registry.resolve(new) != expected[old] for old, new in pairs + trash_pairs if known[old])
    date_errors = sum(core.execute('SELECT file_time FROM file_dates WHERE rel_path=?', (new,)).fetchone()[0] != dates[old]
                      for old, new in pairs + trash_pairs if old in dates)
    index = AlbumIndex(registry.db)
    seen, ambiguous = set(), 0
    for tag in tags.values():
        key = album_key(tag)
        if key in seen:
            continue
        seen.add(key)
        try:
            index.find(tag)
        except AmbiguousAlbum:
            ambiguous += 1
    playlist_ok = playlists == [tuple(r) for r in nav.execute('SELECT * FROM playlist_tracks ORDER BY id')]
    annotation_ok = annotations == [tuple(r) for r in nav.execute('SELECT * FROM annotation ORDER BY user_id,item_id,item_type')]
    metadata_ok = metadata == [tuple(r) for r in nav.execute('SELECT id,pid,album_id,title,missing FROM media_file ORDER BY id')]
    print(json.dumps({'tracks': len(pairs), 'trash': len(trash_pairs), 'art_errors': art_errors,
                      'date_errors': date_errors, 'ambiguous_albums': ambiguous,
                      'playlist_links_ok': playlist_ok, 'annotations_ok': annotation_ok, 'track_metadata_ok': metadata_ok}))
    if art_errors or date_errors or ambiguous or not (playlist_ok and annotation_ok and metadata_ok):
        raise SystemExit(1)


if __name__ == '__main__':
    main()

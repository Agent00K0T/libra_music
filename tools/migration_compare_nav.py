"""Сводка отличий индекса Navidrome на двух копиях SQLite в памяти."""
import collections
import json
import sys

from migration_memory_check import read_database

old, new = read_database(), read_database()
a = {r['id']: (r['name'], r['missing']) for r in old.execute('SELECT id,name,missing FROM artist')}
b = {r['id']: (r['name'], r['missing']) for r in new.execute('SELECT id,name,missing FROM artist')}
counts = collections.Counter()
for key in a.keys() | b.keys():
    if key not in a:
        counts['new_artist_records'] += 1
    elif key not in b:
        counts['removed_artist_records'] += 1
    else:
        if a[key][0] != b[key][0]:
            counts['artist_names_changed'] += 1
        if a[key][1] != b[key][1]:
            counts['artist_missing_changed'] += 1
            counts['artist_became_missing' if b[key][1] else 'artist_became_present'] += 1
old_media = {r['id']: r['search_participants'] for r in old.execute('SELECT id,search_participants FROM media_file')}
for row in new.execute('SELECT id,search_participants FROM media_file'):
    before, after = old_media.get(row['id']), row['search_participants']
    if before == after:
        continue
    counts['search_changed'] += 1
    counts['search_empty_to_nonempty' if not before and after else 'search_nonempty_to_empty' if before and not after else 'search_other'] += 1
    try:
        a1, b1 = json.loads(before or 'null'), json.loads(after or 'null')
        if isinstance(a1, list) and isinstance(b1, list) and sorted(map(str, a1)) == sorted(map(str, b1)):
            counts['search_same_items_different_order'] += 1
    except (TypeError, ValueError):
        pass
print(json.dumps(counts))

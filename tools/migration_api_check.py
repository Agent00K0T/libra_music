"""Проверка отдачи нескольких треков, обложки, избранного и плейлиста после переноса."""
from __future__ import annotations

import argparse
import json
import sqlite3
import time
from pathlib import Path

import httpx



def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--core-db', required=True, type=Path)
    ap.add_argument('--navidrome-db', required=True, type=Path)
    ap.add_argument('--journal', required=True, type=Path)
    ap.add_argument('--core-url', default='http://127.0.0.1:4534')
    ap.add_argument('--navidrome-url', default='http://127.0.0.1:4533')
    a = ap.parse_args()
    db = sqlite3.connect(a.core_db.resolve().as_uri() + '?mode=ro', uri=True)
    row = db.execute('SELECT token,username,nd_salt,nd_token FROM sessions WHERE expires_at>? ORDER BY created_at DESC LIMIT 1',
                     (int(time.time()),)).fetchone()
    if row is None:
        raise RuntimeError('Нет действующей сессии для проверки')
    token, user, salt, nd_token = row
    j = sqlite3.connect(a.journal.resolve().as_uri() + '?mode=ro', uri=True)
    candidates = j.execute('SELECT n.track_id,f.new_path FROM migration_nav n JOIN migration_files f ON f.old_path=n.old_path LIMIT 50').fetchall()
    nav = sqlite3.connect(a.navidrome_db.resolve().as_uri() + '?mode=ro', uri=True)
    playlist = nav.execute('''SELECT p.id FROM playlist p JOIN user u ON u.id=p.owner_id
        WHERE u.user_name=? AND EXISTS (SELECT 1 FROM playlist_tracks t WHERE t.playlist_id=p.id) LIMIT 1''',
                           (user,)).fetchone()
    cover = ''
    for _, path in candidates:
        result = db.execute('''SELECT coalesce(t.art,a.art,'') FROM art_path_groups g
            LEFT JOIN art_tracks t ON t.path=g.path LEFT JOIN art_albums a ON a.folder=g.album_group
            WHERE g.path=?''', (path,)).fetchone()
        if result and result[0]:
            cover = result[0]
            break
    if not candidates or not cover:
        raise RuntimeError('Нет треков или обложек для проверки')
    params = {'u': user, 's': salt, 't': nd_token, 'v': '1.16.1', 'c': 'libra-check', 'f': 'json'}
    with httpx.Client(timeout=90) as client:
        health = client.get(a.core_url + '/api/health')
        health.raise_for_status()
        headers = {'Authorization': 'Bearer ' + token}
        library = client.get(a.core_url + '/api/library/version', headers=headers)
        library.raise_for_status()
        stats = client.get(a.core_url + '/api/stats/widget', headers=headers)
        stats.raise_for_status()
        artwork = client.get(a.core_url + f'/api/art/{cover}/192')
        artwork.raise_for_status()
        if not artwork.headers.get('content-type', '').startswith('image/') or not artwork.content:
            raise RuntimeError('Сервер вернул некорректную обложку')
        for track_id, _ in candidates[:3]:
            with client.stream('GET', a.navidrome_url + '/rest/stream', params={**params, 'id': track_id},
                               headers={'Range': 'bytes=0-2047'}) as stream:
                stream.raise_for_status()
                if not next(stream.iter_bytes(), b''):
                    raise RuntimeError('Пустой поток трека')
        starred = client.get(a.navidrome_url + '/rest/getStarred2', params=params)
        starred.raise_for_status()
        if starred.json().get('subsonic-response', {}).get('status') != 'ok':
            raise RuntimeError('Избранное не отдано')
        if playlist:
            response = client.get(a.navidrome_url + '/rest/getPlaylist', params={**params, 'id': playlist[0]})
            response.raise_for_status()
            if response.json().get('subsonic-response', {}).get('status') != 'ok':
                raise RuntimeError('Плейлист не отдан')
    print(json.dumps({'health': True, 'library': True, 'statistics': True, 'cover': True,
                      'tracks_streamed': min(3, len(candidates)), 'favorites': True,
                      'playlist_checked': bool(playlist)}))


if __name__ == '__main__':
    main()

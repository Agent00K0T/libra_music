# HTTP API libra-core

Базовый путь `/api`. Авторизация — заголовок `Authorization: Bearer <токен>` или `?token=<токен>`
(для `<img>`, `<video>`, ссылок на скачивание). Ошибки — `{"detail": "текст"}`.
Код: `server/libra_core/app.py`. Тесты: `server/tests/test_api.py`.

## Вход

| Метод | Путь | Что делает |
|---|---|---|
| GET | `/health` | `{ok, version}` |
| POST | `/auth/login` | `{username, password, device}` → `{token, username, subsonic: {u, s, t}}` |
| POST | `/auth/logout` | закрыть сессию |
| GET | `/auth/me` | `{username}` |

## Теги и файлы (id — из Navidrome)

| Метод | Путь | Что делает |
|---|---|---|
| GET | `/tracks/{id}/tags` | теги файла: `title, artists[], album, album_artist, track, disc, year, genre, has_cover, duration_ms` |
| PATCH | `/tracks/{id}/tags` | записать переданные поля и запросить пересканирование; в управляемом ID-хранилище путь файла сохраняется |
| PATCH | `/albums/{id}/tags` | `album, album_artist, year, genre` — во все треки альбома |
| PATCH | `/artists/{id}` | `{name}` — переименовать/объединить исполнителя во всех его треках |
| PUT | `/albums/{id}/cover` | multipart `file` — установить обложку альбома; при включённом хранилище обложек изображение сохраняется отдельно |
| PUT | `/albums/{id}/cover/url` | `{url}` — то же по ссылке: Apple Music или любая картинка/страница с `og:image` (`images.py`: адреса домашней сети не принимаются, до 25 МБ, WebP/GIF/AVIF → JPEG) |
| PUT | `/tracks/{id}/cover` | multipart `file` — обложка одного трека |
| GET | `/tracks/{id}/file` | оригинальный файл (для «Поделиться» и скачивания) |
| GET | `/download/zip` | потоковый zip: `ids=a,b,c` \| `album=` \| `playlist=` \| `artist=` \| `starred=true` |
| POST | `/upload` | multipart `files[]` → разделить исполнителей → разложить → пересканировать; `{results:[{ok, source, path, artists}]}` |
| POST | `/library/rescan` | `?full=true` — полное пересканирование Navidrome |
| POST | `/favorites/import-album` | `{album_id}` — все треки альбома в «Любимое» (star) |

## Статистика и история

| Метод | Путь | Что делает |
|---|---|---|
| POST | `/events` | массив событий `{id, track_id, title, album, album_id, album_artist, artists[], artist_ids[], duration_ms, listened_ms, started_at, ended_at, device, source}`; повтор `id` не дублирует |
| GET | `/stats?period=today\|week\|month\|all` | минуты, прослушивания, дни подряд, топ-исполнитель, топы треков/альбомов/исполнителей (по разам и по времени), по часам и дням, сеансы |
| GET | `/stats/widget` | по каждому периоду: `minutes, streak_days, top_artist` |
| GET | `/history?limit=&before=` | последние события; `counted` — засчитано ли (≥ 50%) |

## Список библиотеки

| Метод | Путь | Что делает |
|---|---|---|
| GET | `/library/version` | `{version, chunks, songs, albums, building?}`; версия — хэш содержимого, новый список строится в фоне после сканирования; `building: true` — клиент спросит ещё раз через 20 с |
| GET | `/library/snapshot/{version}/songs-N.json.gz`, `albums.json.gz` | части списка (gzip) |
| GET | `/library/disk` | `{total, free}` |
| GET | `/stats/frequent?limit=` | часто слушаемые альбомы `[{album_id, plays}]` |

## Удалённое

| Метод | Путь | Что делает |
|---|---|---|
| DELETE | `/tracks/{id}`, `/albums/{id}` | перенести в «Удалённое» на неделю |
| GET | `/trash` | что лежит |
| POST | `/trash/{group}/restore` | вернуть на прежнее место |
| DELETE | `/trash/{group}`, `/trash` | стереть совсем |

## Скачивание и подписки

| Метод | Путь | Что делает |
|---|---|---|
| GET | `/downloads?since=` | `{version, jobs, subscriptions, uploads, link_downloads}`; с `since` ждёт изменения до 50 с |
| POST | `/downloads` | `{url}`; доступно при установленном обработчике ссылок |
| DELETE | `/downloads/finished` | убрать готовые из списка |
| POST | `/subscriptions` | `{url, backfill, artist_id, title}`; без `backfill` первый опрос только запоминает вышедшее |
| DELETE | `/subscriptions/{id}` | отписаться |
| POST | `/subscriptions/poll?sid=` | проверить сейчас |
| POST | `/internal/downloads/{job}` | ход задания от обработчика, вход по токену задания |
| GET | `/tracks/{id}/mood` | `{color}`: цвет пластинки для трека без обложки |

Обработчик ссылок устанавливается отдельно; без него загрузка локальных файлов продолжает работать.

## Настройки между устройствами

`GET /settings` — все; `PUT /settings/{key}` — тело: любой JSON. Используется `theme`:
`{seed, wallpaper_seed}` (`wallpaper_seed` пишет хук Noctalia с ПК).

## Медиа

Ключ владельца: альбом — `исполнитель альбома|альбом`, исполнитель — имя (в нижнем регистре,
NFKC). Можно передать `key=` или `album_artist=&album=` / `artist=`.

| Метод | Путь | Что делает |
|---|---|---|
| GET | `/media/{album\|artist}` | какие медиа есть: `{key, media: {animated\|logo\|photo\|header: {mime, source}}}` |
| GET | `/media/album/keys?kind=animated` | ключи альбомов с анимированной обложкой |
| GET | `/media/{type}/{kind}?key=` | сам файл (видео — H.264 mp4 без звука) |
| PUT | `/media/{type}/{kind}?key=` | multipart `file`: картинка (JPEG/PNG/WebP) или видео (→ ffmpeg → mp4) |
| DELETE | `/media/{type}/{kind}?key=` | удалить |

Загрузить логотип исполнителя (PNG с прозрачностью) вручную:

```bash
curl -G -X PUT -H "Authorization: Bearer $TOKEN" -F file=@logo.png --data-urlencode "key=имя исполнителя" \
  "https://music.example.org/api/media/artist/logo"
```

## Обложки

При включённом хранилище обложек корректно обработанные встроенные картинки извлекаются из музыкальных файлов; повреждённая картинка может остаться в файле. Изображения хранятся отдельно (`<artwork_dir>/<2 знака>/<отпечаток>/`,
`server/src/artwork.rs`): оригинал, ступени размеров (96, 192, 320, 512, 768, 1024, 1536, 2048; до 320 — WebP без потерь,
крупнее — WebP 92) и `embed.jpg` до 1500 px для вшивания. Ступени готовятся сразу при сохранении картинки.
Отпечаток — первые 32 знака sha256 содержимого, одинаковые картинки хранятся один раз.

Реестр в базе: `art_albums` (папка альбома → картинка, `mode`: `shared` — общая на весь альбом, синглы тоже;
`per_track` — у каждого трека своя, у альбома лицевая) и `art_tracks` (файл трека → картинка, только для `per_track`).
Обложка трека — своя запись, иначе картинка альбома. При правке тегов с переездом файла записи едут за ним.

- `GET /api/art/{отпечаток}/{размер}` — без входа, `Cache-Control: public, immutable`: содержимое по адресу не меняется.
  В списке библиотеки (`/api/library/snapshot`) `coverArt` у треков и альбомов — уже отпечаток.
- `GET /api/covers/{coverArt}?size=N&token=…` — старые id Navidrome (`mf-…`, `al-…`): через реестр; папки, которых
  в реестре нет, — по-старому из Navidrome (кэш `<data_dir>/covers/`).
- `GET /api/artists/{id}/cover?size=N&token=…` — загруженное фото исполнителя, а без него обложка самого старого
  альбома: сначала альбомы, потом синглы и EP, релизы без картинки пропускаются. Нет ни одной картинки — 404.
- Импорт (скачивание, загрузка): встроенная обложка уходит в хранилище и вырезается из файла. Первая картинка
  альбома становится общей; трек с другой картинкой делает альбом `per_track`.
- `PUT /api/albums/{id}/cover[/url]` — общая обложка альбома; `PUT /api/tracks/{id}/cover[/url]` — своя у трека
  (остальные треки её не получают). Файлы не меняются, список библиотеки пересобирается (версия реестра в метке).
- Скачать трек и архив: обложка вшивается в отдаваемую копию на лету (`<data_dir>/tmp`, удаляется после отдачи).

`PUT /api/media/{owner_type}/{kind}/url?key=…` с телом `{url}` — фото или логотип по ссылке (как обложка по ссылке).
`PUT /api/media/{owner_type}/{kind}/crop?key=…` с телом `{x, y, w, h}` в долях картинки запоминает кадр для шапки.
Файл не обрезается; при замене картинки кадр сбрасывается.

## Apple Music (только по нажатию)

| Метод | Путь | Что делает |
|---|---|---|
| GET | `/apple/search/albums?q=&country=us` | поиск альбомов (iTunes Search API), обложка в 3000×3000 |
| GET | `/apple/search/artists?q=` | поиск исполнителей (ссылки на страницы) |
| POST | `/apple/page` | `{url}` — что есть на странице: картинка и анимированные видео (HLS) |
| POST | `/apple/import` | `{owner_type, url, album_artist?, album?, artist?, kinds[]}` — забрать анимированную обложку / фото / шапку и сохранить |

## Подписки на авторов и загрузка своих файлов

- `POST /api/subscriptions` `{url, backfill, artist_id, title}`: `backfill` при первой проверке докачивает всё, чего нет в библиотеке. Без него текущий список релизов только запоминается.
- `PATCH /api/subscriptions/{id}` `{url, backfill}`: новая ссылка, список релизов запоминается заново.
- Обработка подписок зависит от установленного расширения. Без обработчика ссылок эти операции недоступны.
- `POST /api/uploads` создаёт загрузку. `POST /api/uploads/{id}/files?name=` принимает один файл телом запроса. `POST /api/uploads/{id}/scan` распаковывает архивы и читает теги. `GET /api/uploads/{id}` отдаёт предварительный список. `POST /api/uploads/{id}/commit` `{compress}` кладёт файлы в библиотеку. `DELETE /api/uploads/{id}` отменяет загрузку.
- Ход загрузок приходит в `uploads` ответа `GET /api/downloads`. Загрузки хранятся в памяти службы и пропадают при её перезапуске; брошенные удаляются через 3 дня.

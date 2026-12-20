CREATE TABLE IF NOT EXISTS sessions (
    token TEXT PRIMARY KEY,
    username TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    device TEXT
);

-- сырые события прослушивания: из них считаются статистика и история
CREATE TABLE IF NOT EXISTS play_events (
    id TEXT PRIMARY KEY,              -- uuid от клиента (повторная отправка не дублирует)
    username TEXT NOT NULL,
    track_id TEXT NOT NULL,
    title TEXT NOT NULL DEFAULT '',
    album TEXT NOT NULL DEFAULT '',
    album_id TEXT NOT NULL DEFAULT '',
    album_artist TEXT NOT NULL DEFAULT '',
    artists TEXT NOT NULL DEFAULT '[]', -- JSON-массив имён исполнителей (уже разделённых)
    artist_ids TEXT NOT NULL DEFAULT '[]',
    duration_ms INTEGER NOT NULL,     -- длительность трека
    listened_ms INTEGER NOT NULL,     -- реально прозвучавшее время
    started_at INTEGER NOT NULL,      -- unix ms
    ended_at INTEGER NOT NULL,        -- unix ms
    device TEXT NOT NULL DEFAULT '',
    source TEXT NOT NULL DEFAULT '',  -- откуда играло: album:<id>, playlist:<id>, shuffle-all, ...
    genre TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS play_events_user_time ON play_events(username, started_at);

-- Треки, исключённые из счётчиков; события и время прослушивания сохраняются.
CREATE TABLE IF NOT EXISTS unavailable_tracks (
    track_id TEXT PRIMARY KEY
);
CREATE TABLE IF NOT EXISTS stats_library_state (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

-- Одна запись на трек: действующие метаданные поверх файла (правки не переписывают
-- аудиофайл), своя обложка, группа альбома и исходная дата файла.
-- tags=NULL — метаданные читаются из самого файла; synced_at — когда запись
-- последний раз записана обратно в файл фоном (updated_at>synced_at — расхождение).
CREATE TABLE IF NOT EXISTS tracks_meta (
    rel_path TEXT PRIMARY KEY,
    tags TEXT,
    art TEXT,
    album_group TEXT,
    file_time REAL,
    updated_at INTEGER NOT NULL DEFAULT 0,
    synced_at INTEGER NOT NULL DEFAULT 0
);

-- последнее переименование артиста: Navidrome по-прежнему знает его под именем из файла,
-- а действующие метаданные — под новым; запоминаем пару артист Navidrome -> действующее имя
CREATE TABLE IF NOT EXISTS artist_aliases (
    artist_id TEXT PRIMARY KEY,
    name TEXT NOT NULL
);

-- удалённые треки: файл лежит в папке корзины, неделю его можно вернуть
CREATE TABLE IF NOT EXISTS trash (
    id TEXT PRIMARY KEY,
    group_id TEXT NOT NULL,           -- альбом удаляется и возвращается целиком
    username TEXT NOT NULL,
    rel_path TEXT NOT NULL,           -- где файл лежал в библиотеке
    stored TEXT NOT NULL,             -- где он сейчас, относительно папки корзины
    size INTEGER NOT NULL,
    info TEXT NOT NULL,               -- JSON для экрана: название, исполнитель, обложка
    deleted_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS trash_expires ON trash(expires_at);

-- скачивание по ссылке и опросы подписок
CREATE TABLE IF NOT EXISTS dl_jobs (
    id TEXT PRIMARY KEY,
    username TEXT NOT NULL,
    url TEXT NOT NULL,
    kind TEXT NOT NULL,
    remote_id TEXT NOT NULL DEFAULT '', -- id задания во внешнем сервисе
    subscription TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL,             -- queued | running | importing | done | failed
    title TEXT NOT NULL DEFAULT '',
    done INTEGER NOT NULL DEFAULT 0,
    total INTEGER NOT NULL DEFAULT 0,
    error TEXT NOT NULL DEFAULT '',
    skipped INTEGER NOT NULL DEFAULT 0, -- дубли, которые не попали в библиотеку
    attempts INTEGER NOT NULL DEFAULT 0, -- сколько раз уже повторяли (не всё скачалось)
    retry_at INTEGER NOT NULL DEFAULT 0, -- когда повторить (мс), 0 — не ждёт повтора
    token TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS subscriptions (
    id TEXT PRIMARY KEY,
    username TEXT NOT NULL,
    url TEXT NOT NULL,
    title TEXT NOT NULL DEFAULT '',
    seen TEXT NOT NULL DEFAULT '[]',  -- JSON: id уже известных релизов
    last_checked INTEGER NOT NULL DEFAULT 0,
    new_total INTEGER NOT NULL DEFAULT 0,
    baseline_done INTEGER NOT NULL DEFAULT 0,
    error TEXT NOT NULL DEFAULT '',
    artist_id TEXT NOT NULL DEFAULT '', -- автор в библиотеке: его фото показывается в списке подписок
    backfill INTEGER NOT NULL DEFAULT 0, -- при первой проверке докачать всё, чего нет в библиотеке
    created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS user_settings (
    username TEXT NOT NULL,
    key TEXT NOT NULL,
    value TEXT NOT NULL,              -- JSON
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (username, key)
);

-- медиа, которое Navidrome не хранит: анимированные обложки, логотипы и фото исполнителей
CREATE TABLE IF NOT EXISTS media (
    owner_type TEXT NOT NULL,         -- 'album' | 'artist'
    owner_key TEXT NOT NULL,          -- нормализованное имя (переживает пересканирование Navidrome)
    kind TEXT NOT NULL,               -- 'animated' | 'logo' | 'photo' | 'header'
    file TEXT NOT NULL,               -- путь относительно media_dir
    mime TEXT NOT NULL,
    source TEXT NOT NULL DEFAULT '',  -- 'upload' | url Apple Music
    crop TEXT,                        -- JSON {x, y, w, h} в долях картинки: кадр для шапки (файл не обрезается)
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (owner_type, owner_key, kind)
);

-- Реестр обложек: схема совместима с server/libra_core/artwork.py.
CREATE TABLE IF NOT EXISTS art_albums (
    folder TEXT PRIMARY KEY,
    art TEXT NOT NULL DEFAULT '',
    mode TEXT NOT NULL DEFAULT 'shared',
    updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS tracks_meta_album_group ON tracks_meta(album_group);

-- Данные выравнивания громкости (ReplayGain): теги из файла или расчёт через ffmpeg ebur128.
-- Сами аудиофайлы не изменяются.
CREATE TABLE IF NOT EXISTS replaygain (
    rel_path TEXT PRIMARY KEY,
    track_gain REAL,
    track_peak REAL,
    album_gain REAL,
    album_peak REAL,
    updated_at INTEGER NOT NULL DEFAULT 0
);

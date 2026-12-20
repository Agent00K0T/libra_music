# Клиент Libra Music (Android и ПК)

**Веб-версия архивная, больше не разрабатывается и не публикуется.** Она исключена из публичного архива; основные платформы — Android и ПК.

Kotlin Multiplatform + Compose Multiplatform 1.9.3, Kotlin 2.2.21, AGP 8.13, Gradle 8.14.3.
Один модуль `client/composeApp`:

| Папка | Что |
|---|---|
| `src/commonMain` | всё общее: модели и API (`data/`), очередь и учёт прослушиваний (`player/`), все экраны (`ui/`) |
| `src/androidMain` | ExoPlayer + MediaSession (`player/Engine.android.kt`, `PlaybackService.kt`), спектр (`SpectrumTap.kt`), офлайн-«Любимое» (`offline/`), виджет (`widget/`), «Поделиться» |
| `src/desktopMain` | приложение для ПК: GStreamer, MPRIS, интеграция с Noctalia |

## Сборка

Нужны JDK 21 и Android SDK. Задайте `JAVA_HOME` и `ANDROID_HOME` для своей установки;
для пробного Flatpak сейчас проверена Eclipse Temurin 21.0.13.1+2. `local.properties` с личным путём к SDK не публикуется.

```bash
cd client
export JAVA_HOME=/путь/к/JDK-21
./gradlew :composeApp:assembleDebug                 # APK: composeApp/build/outputs/apk/debug/composeApp-debug.apk
```

Для проверки релизной сборки на телефоне можно использовать ADB. Обновление поверх установленной версии
возможно только при совпадении ключа подписи; не удаляйте старое приложение без сохранения нужных данных:

```bash
./gradlew :composeApp:assembleRelease
adb install -r composeApp/build/outputs/apk/release/composeApp-release.apk
```

Телефон по Wi-Fi: `adb mdns services` показывает адрес отладки, затем `adb connect <адрес:порт>`.

## Замеры производительности

- Сборка с именами composable-функций в трассе: `./gradlew :composeApp:assembleRelease -Plibra.composeTracing`
  (добавляет `runtime-tracing`, в обычную сборку не входит). После запуска приложения включить:
  `adb shell am broadcast -a androidx.tracing.perfetto.action.ENABLE_TRACING -n ru.libra.music/androidx.tracing.perfetto.TracingReceiver`.
- Трасса: `perfetto` на телефоне с источниками `android.surfaceflinger.frametimeline` (опоздавшие кадры), `linux.ftrace`
  (atrace `gfx view input dalvik`, `atrace_apps: "ru.libra.music"`) и `track_event` (имена composable).
- `dumpsys gfxinfo … framestats` во время сценария не опрашивать: он сам останавливает поток отрисовки на ~120 мс.
- Правило: в простое приложение не должно рисовать кадры. На этом телефоне каждый кадр перерисовывает весь экран,
  поэтому любая бесконечная анимация (индикатор, бегущая строка) — это 120 полных перерисовок в секунду.

## Что где в интерфейсе

- **Музыка**: вкладки «Треки» (кнопка «Перемешать всё»), «Альбомы», «Исполнители», «Плейлисты».
- **Любимое**: встроенный плейлист (= ★ Navidrome); на Android скачивается целиком (настройка).
- **Статистика**: сегодня / неделя / месяц / всё время; время, дни подряд, топ-исполнитель; по часам
  и дням; сеансы; топы. Значок часов вверху — **История**.
- **Ещё**: история, скачивание и подписки, вес библиотеки, настройки (цвета, качество, офлайн, удалённое, выход). На ПК это экран, на телефоне — выдвижное меню слева (кнопка в шапке или свайп).
- **Плеер** (нажать на мини-плеер): обложка (анимированная — идёт только во время игры), ★, ползунок,
  перемешать / повтор, таймер сна, «Поделиться» файлом, очередь, ✎ теги.
- **Меню трека** (⋮): следующим / в очередь / ★ / теги / поделиться / скачать / альбом / исполнители.
- **Альбом**: ✎ — теги всего альбома и обложка из Apple Music; ⤓ — архивом.
- **Исполнитель**: шапка (анимированная / фото / обложка), логотип вместо имени, альбомы и треки
  (в т. ч. где он «при участии»); ✎ — переименовать, фото/шапка со страницы Apple Music.

## Цвета (Material You)

`ui/Theme.kt`: палитра строится библиотекой **material-kolor** из «зерна». Источник зерна — настройка: обои (Android 12+ — системные цвета;
на ПК — цвета Noctalia), обложка текущего трека,
свой цвет (хранится на сервере). Режимы: как в системе / светлая / тёмная / AMOLED.

## Известные ограничения

- Логотип исполнителя загружается пока через API (`docs/api.md`, «Медиа»), без кнопки в интерфейсе.
- Виджет на Android < 12 может выглядеть без цветов темы (атрибуты темы в RemoteViews — с Android 12).

## Приложение для ПК (Linux)

Третья сборка того же кода (`jvm("desktop")`, Compose Desktop), полная замена сайту. Общее с Android —
`src/jvmSharedMain` (спектр). Платформенное — `src/desktopMain`:

| Что | Как |
|---|---|
| Звук | GStreamer playbin (gst1-java-core, LGPL-3.0): бесшовный переход (about-to-finish), видео выключено |
| Кэш треков | `player/MediaCache.kt`: локальный HTTP на 127.0.0.1 качает трек в `~/.cache/libra-music/media` и сразу отдаёт; следующий качается заранее; целиком скачанный — файлом (точная перемотка Ogg/Opus) |
| Спектр | ответвление `tee → appsink` (sync=false), окно по меткам времени буферов; громкость не влияет (без soft-volume) |
| Медиаклавиши, панель Noctalia | MPRIS через помощника `resources/mpris_bridge.py` (GDBus, PyGObject); он же поднимает уже открытое окно (одно окно) |
| Цвета | шаблон Noctalia `~/.config/noctalia/libra-music.toml` → `~/.cache/libra-music/noctalia-colors`, режим — `settings.toml` (`shell_mode`), слежение inotify |
| Сеть | `nmcli monitor` (события NetworkManager) |
| HTTPS | общедоверенные CA JVM; GStreamer — системные CA (glib-networking) |
| Офлайн-«Любимое» | `~/.local/share/libra-music/offline`, по умолчанию выключено |

Для непосредственного запуска вне Flatpak нужны системные компоненты: `gstreamer`, `gst-plugins-base` (ogg, opus, vorbis), `-good`, `-bad`, `gst-libav`, `python-gobject`
(PyGObject), `zenity` (выбор файлов), `wl-clipboard` и системное хранилище сертификатов (`docs/deploy.md`).
На минимальной установке также нужен системный шрифт: например, пакет `ttf-dejavu` в Arch Linux.
Для медиаклавиш в Fedora нужен пакет `python3-gobject-base`.

```bash
cd client
export JAVA_HOME=~/.local/opt/jdk-21
./gradlew :composeApp:createDistributable   # ~4 мин: build/compose/binaries/main/app/libra-music
./install-desktop.sh                        # → ~/.local/opt/libra-music, ~/.local/bin/libra-music, ярлык в меню
```

Запуск — `libra-music` (ставит `_JAVA_AWT_WM_NONREPARENTING=1`: без неё в Umbriel окно рисуется не на весь размер).
Данные: настройки и кэш библиотеки — `~/.local/share/libra-music`, обложки и треки — `~/.cache/libra-music`.


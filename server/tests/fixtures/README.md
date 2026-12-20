`silence.mp3` — синтетическая тишина, созданная для теста чтения тегов командой:

```sh
ffmpeg -f lavfi -i anullsrc=r=44100:cl=mono -t 0.1 -metadata title='Test song' -metadata artist='Example' -metadata album='Record' -metadata track='2/9' -metadata date='2024' -c:a libmp3lame -b:a 32k silence.mp3
```

Файл не содержит чужой музыки и распространяется на условиях лицензии проекта MIT.

`clip.mp4` — синтетическое видео красного цвета, созданное для проверки загрузки:

```sh
ffmpeg -f lavfi -i color=c=red:s=64x64:r=5 -t 0.4 -c:v libx264 -pix_fmt yuv420p clip.mp4
```

Файл распространяется на условиях лицензии проекта MIT.

`stats-golden.json` — результат расчёта тестовых событий реализацией `libra_core.stats`
из Python-сервера Libra Music; применяется для сверки Rust-версии.
`stats-dst.json` содержит аналогичную сверку для перехода на летнее время в Сан-Паулу.

package ru.libra.music

import ru.libra.music.widget.StatsWidget

actual fun onEventsFlushed() = StatsWidget.refresh()

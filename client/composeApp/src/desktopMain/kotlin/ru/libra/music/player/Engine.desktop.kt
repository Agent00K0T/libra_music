package ru.libra.music.player

/** Движок ПК — libmpv (EngineMpv.desktop.kt): единый с возможностями движок ядра плеера на десктопе.
 *  Прежний GStreamer-движок удалён: его preroll с локальным источником досрочно завершал трек (пункт 1.5). */
actual fun createEngine(): AudioEngine = MpvEngine().also { Mpris.engine = it }

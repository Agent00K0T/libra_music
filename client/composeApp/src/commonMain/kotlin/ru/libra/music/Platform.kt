package ru.libra.music

import io.ktor.client.HttpClient

/** То, что у Android и веба делается по-разному. Реализации — в androidMain / wasmJsMain. */
expect object Platform {
    /** "android" | "web" | "desktop" */
    val name: String

    /** Имя устройства для статистики («Pixel 9», «Firefox на Linux»). */
    val deviceName: String

    /** HTTP-клиент с движком платформы (OkHttp / fetch). */
    fun httpClient(): HttpClient

    fun nowMs(): Long

    fun uuid(): String

    /** Открыть ссылку (скачать архив, открыть Apple Music). */
    fun openUrl(url: String)
}

/** Следить за сетью: [onChange] вызывается при подключении и потере, сразу же с текущим состоянием. Опроса нет: это события системы. */
expect fun watchNetwork(onChange: (Boolean) -> Unit)

/** Вкладка браузера скрыта или показана. Android: не вызывается, там приложение рисует и в фоне не живёт как вкладка. */
expect fun watchPageVisibility(onChange: (Boolean) -> Unit)

/** Постоянное хранилище настроек (SharedPreferences / localStorage). */
expect object Prefs {
    fun get(key: String): String?
    fun set(key: String, value: String?)
}

/** Сохранённый список треков на устройстве (файлы / Cache API): библиотека не скачивается заново при каждом запуске. */
expect object LibraryCache {
    suspend fun read(name: String): String?
    suspend fun write(name: String, text: String)
    suspend fun delete(name: String)
    suspend fun clear()
}

/**
 * Где хранить скачанные обложки. Android — постоянная папка приложения (не кэш, который система
 * чистит сама): адреса обложек по отпечатку не устаревают, хранить их можно сколько угодно.
 * Веб — null: картинки держит сам браузер (ответы помечены immutable).
 */
expect fun coverDiskCache(context: coil3.PlatformContext): coil3.disk.DiskCache?

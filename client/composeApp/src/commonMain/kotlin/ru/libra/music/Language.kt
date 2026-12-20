package ru.libra.music

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Читает встроенный языковой файл (`files/i18n/<code>.json`) синхронно, без мерцания на первом кадре. */
expect fun readBundledLocale(code: String): String?

/**
 * Языковые пакеты приложения.
 * Все строки интерфейса хранятся в отдельных JSON-файлах (по файлу на язык) в
 * `commonMain/composeResources/files/i18n/`. В будущем новые языки можно подключать
 * через [registerPack] (например, из плагина перевода).
 */
object Language {
    private val parser = Json { ignoreUnknownKeys = true }
    private val packs = mutableMapOf<String, Map<String, String>>()

    var onChanged: () -> Unit = {}

    var available by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set

    var current by mutableStateOf(Prefs.get("language") ?: "ru")
        private set

    init {
        loadBundled("ru")
        loadBundled("en")
        if (current !in packs) current = if ("ru" in packs) "ru" else packs.keys.firstOrNull() ?: "ru"
        rebuildAvailable()
    }

    private fun loadBundled(code: String) {
        val raw = runCatching { readBundledLocale(code) }.getOrNull() ?: return
        val map = runCatching {
            parser.parseToJsonElement(raw).jsonObject.mapValues { it.value.jsonPrimitive.content }
        }.getOrNull() ?: return
        packs[code] = map
    }

    private fun rebuildAvailable() {
        available = packs.entries.map { (code, map) -> code to (map["_name"] ?: code) }
    }

    /** Подключить дополнительный языковой пакет (например, загруженный из плагина). */
    fun registerPack(code: String, entries: Map<String, String>) {
        if (code.isBlank()) return
        packs[code] = entries
        rebuildAvailable()
    }

    fun select(value: String) {
        if (value !in packs) return
        current = value
        Prefs.set("language", value)
        onChanged()
    }

    internal fun lookup(key: String): String =
        packs[current]?.get(key) ?: packs["ru"]?.get(key) ?: packs["en"]?.get(key) ?: key
}

/** Возвращает перевод по ключу из языкового файла и подставляет аргументы `{0}`, `{1}`, ... */
fun t(key: String, vararg args: Any?): String {
    var s = Language.lookup(key)
    for (i in args.indices) {
        s = s.replace("{$i}", args[i].toString())
    }
    return s
}

/** Оставлено для обратной совместимости в редких вспомогательных местах. */
fun String.tr(english: String): String = if (Language.current == "en") english else this

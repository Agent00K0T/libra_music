package ru.libra.music.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

@Serializable
data class PluginSettingField(
    val key: String,
    val label: String = "",
    @SerialName("type") val type: String = "text",
    val default: JsonElement = JsonNull,
    val options: List<String> = emptyList(),
)

@Serializable
data class PluginLocale(
    val name: String? = null,
    val description: String? = null,
    val settings: Map<String, String> = emptyMap(),
)

/** Объявление пакета: само наличие записи не означает, что код приложения уже установлен. */
@Serializable
data class PluginInfo(
    val id: String,
    @SerialName("type") val type: String,
    val protocol: Int,
    val server: Boolean = false,
    val clients: List<String> = emptyList(),
    val name: String = "",
    val description: String = "",
    val version: String = "",
    @SerialName("has_icon") val hasIcon: Boolean = false,
    val permissions: List<String> = emptyList(),
    val settings: List<PluginSettingField> = emptyList(),
    val events: List<String> = emptyList(),
    val removable: Boolean = false,
    val i18n: Map<String, PluginLocale> = emptyMap(),
) {
    fun localizedName(lang: String): String =
        i18n[lang]?.name?.takeIf { it.isNotBlank() } ?: name.ifBlank { id }

    fun localizedDescription(lang: String): String =
        i18n[lang]?.description?.takeIf { it.isNotBlank() } ?: description

    fun localizedSettingLabel(field: PluginSettingField, lang: String): String =
        i18n[lang]?.settings?.get(field.key)?.takeIf { it.isNotBlank() } ?: field.label.ifBlank { field.key }

    fun supportsClient(platform: String): Boolean =
        type in setOf("common", "platform") && platform in clients
}

@Serializable
data class PluginCatalog(val plugins: List<PluginInfo> = emptyList()) {
    fun forClient(platform: String): List<PluginInfo> = plugins.filter { it.supportsClient(platform) }
}

internal fun validPluginId(id: String): Boolean =
    id.length in 1..64 && id.first() in 'a'..'z' &&
        id.all { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }

internal fun validPluginMethod(method: String): Boolean =
    method.length in 1..128 && method.all {
        it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._-"
    }

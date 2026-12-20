package ru.libra.music.data

/**
 * Способы подключения клиента к серверу Libra Music.
 * Настраивается прямо в коде (без лишних полей в экране настроек).
 */
sealed interface ServerConnection {
    /** Один прямой адрес HTTP/HTTPS (подходит для локальной сети, VPN или домена через прокси). */
    data class Direct(val url: String) : ServerConnection

    /** Несколько адресов одного сервера: клиент сам выбирает доступный при смене сети. */
    data class MultiAddress(val urls: List<String>) : ServerConnection

    /** Адрес и дополнительные HTTP-заголовки (например, Cloudflare Access или токен прокси). */
    data class CustomHeaders(val url: String, val headers: Map<String, String>) : ServerConnection

    /** Домашний HTTPS с самоподписанным сертификатом (включать только для своего сервера). */
    data class SelfSigned(val url: String) : ServerConnection
}

/**
 * Единая точка настройки подключения клиента к серверу.
 * По умолчанию используется адрес, введённый пользователем при входе.
 */
object ServerConnectionConfig {
    /**
     * Задайте нужный режим здесь, чтобы преднастроить клиент под свой сервер:
     * - `ServerConnection.Direct("https://music.example.com")`
     * - `ServerConnection.MultiAddress(listOf("http://192.168.1.10:8080", "https://music.example.com"))`
     * - `ServerConnection.CustomHeaders("https://music.example.com", mapOf("CF-Access-Client-Id" to "..."))`
     * - `ServerConnection.SelfSigned("https://192.168.1.10:8443")`
     */
    var active: ServerConnection? = null

    fun normalize(value: String): String {
        val address = value.trim().trimEnd('/')
        if (address.isEmpty()) return ""
        return if (address.startsWith("http://") || address.startsWith("https://")) address else "https://$address"
    }

    /** Упорядоченный список адресов для проверки доступности (без дубликатов). */
    fun candidateUrls(primary: String): List<String> {
        val base = normalize(primary)
        val configured = when (val c = active) {
            is ServerConnection.Direct -> listOf(c.url)
            is ServerConnection.MultiAddress -> c.urls
            is ServerConnection.CustomHeaders -> listOf(c.url)
            is ServerConnection.SelfSigned -> listOf(c.url)
            null -> emptyList()
        }.map(::normalize).filter { it.isNotEmpty() }
        if (configured.isEmpty()) return listOfNotNull(base.takeIf { it.isNotEmpty() })
        return (configured + listOfNotNull(base.takeIf { it.isNotEmpty() })).distinct()
    }

    /** Дополнительные HTTP-заголовки, которые клиент прикрепляет к каждому запросу. */
    fun extraHeaders(): Map<String, String> = when (val c = active) {
        is ServerConnection.CustomHeaders -> c.headers
        else -> emptyMap()
    }

    /** Разрешать ли самоподписанный TLS-сертификат для выбранного режима подключения. */
    fun allowSelfSigned(): Boolean = active is ServerConnection.SelfSigned
}

package ru.libra.music.data

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import ru.libra.music.Platform

/** Проверка и выбор доступного адреса сервера (настройка — в [ServerConnectionConfig]). */
object Servers {
    private const val PROBE_MS = 4_000L

    fun normalize(value: String): String = ServerConnectionConfig.normalize(value)

    suspend fun pick(current: String): String? = coroutineScope {
        val addresses = ServerConnectionConfig.candidateUrls(current)
        if (addresses.size < 2) return@coroutineScope null
        val http = Platform.httpClient()
        try {
            val extra = ServerConnectionConfig.extraHeaders()
            val alive = addresses.map { base ->
                async {
                    withTimeoutOrNull(PROBE_MS) {
                        runCatching {
                            http.get("$base/api/health") {
                                extra.forEach { (k, v) -> header(k, v) }
                            }.status.isSuccess()
                        }.getOrDefault(false)
                    } == true
                }
            }
            val i = alive.indexOfFirst { it.await() }
            alive.forEach { it.cancel() }
            addresses.getOrNull(i)
        } finally {
            http.close()
        }
    }
}

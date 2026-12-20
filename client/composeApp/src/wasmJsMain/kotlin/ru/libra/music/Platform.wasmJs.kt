package ru.libra.music

import kotlinx.coroutines.await
import kotlin.js.Promise
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import kotlinx.browser.localStorage
import kotlinx.browser.window

private fun jsUuid(): String = js("crypto.randomUUID()")
private fun jsNow(): Double = js("Date.now()")
private fun jsUserAgent(): String = js("navigator.userAgent")

actual object Platform {
    actual val name: String = "web"
    actual val deviceName: String by lazy {
        val ua = jsUserAgent()
        val browser = when {
            "Firefox" in ua -> "Firefox"
            "Edg/" in ua -> "Edge"
            "Chrome" in ua -> "Chrome"
            "Safari" in ua -> "Safari"
            else -> "Браузер"
        }
        val os = when {
            "Android" in ua -> "Android"
            "Linux" in ua -> "Linux"
            "Windows" in ua -> "Windows"
            "Mac" in ua -> "macOS"
            "iPhone" in ua || "iPad" in ua -> "iOS"
            else -> ""
        }
        if (os.isEmpty()) browser else "$browser на $os"
    }
    actual fun httpClient(): HttpClient = HttpClient(Js)
    actual fun nowMs(): Long = jsNow().toLong()
    actual fun uuid(): String = jsUuid()
    actual fun openUrl(url: String) { window.open(url, "_blank") }
}

actual object Prefs {
    actual fun get(key: String): String? = runCatching { localStorage.getItem("libra.$key") }.getOrNull()
    actual fun set(key: String, value: String?) {
        runCatching { if (value == null) localStorage.removeItem("libra.$key") else localStorage.setItem("libra.$key", value) }
    }
}

/** Адрес сайта: веб-версия обращается к своему же серверу (nginx отдаёт и страницу, и API). */
fun siteOrigin(): String = window.location.origin

private fun jsCacheRead(name: String): Promise<JsString?> =
    js("caches.open('libra-library').then(c => c.match('/library/' + name)).then(r => r ? r.text() : null)")

private fun jsCacheWrite(name: String, text: String): Promise<JsAny?> =
    js("caches.open('libra-library').then(c => c.put('/library/' + name, new Response(text))).then(() => null)")

private fun jsCacheDelete(name: String): Promise<JsAny?> =
    js("caches.open('libra-library').then(c => c.delete('/library/' + name)).then(() => null)")

private fun jsCacheClear(): Promise<JsAny?> = js("caches.delete('libra-library').then(() => null)")

/** Cache API: в localStorage 30 МБ не поместится. Без него (частный режим) список просто качается каждый раз. */
private fun jsOnline(): Boolean = js("navigator.onLine")
private fun jsWatchOnline(onChange: (Boolean) -> Unit): Unit = js("""{
    window.addEventListener('online', () => onChange(true));
    window.addEventListener('offline', () => onChange(false));
}""")

actual fun watchNetwork(onChange: (Boolean) -> Unit) {
    onChange(jsOnline())
    jsWatchOnline(onChange)
}

private fun jsWatchVisibility(onChange: (Boolean) -> Unit): Unit = js("""{
    document.addEventListener('visibilitychange', () => onChange(document.visibilityState === 'visible'));
}""")

actual fun watchPageVisibility(onChange: (Boolean) -> Unit) = jsWatchVisibility(onChange)

actual object LibraryCache {
    actual suspend fun read(name: String): String? = runCatching { jsCacheRead(name).await<JsString?>()?.toString() }.getOrNull()
    actual suspend fun write(name: String, text: String) { runCatching { jsCacheWrite(name, text).await<JsAny?>() } }
    actual suspend fun delete(name: String) { runCatching { jsCacheDelete(name).await<JsAny?>() } }
    actual suspend fun clear() { runCatching { jsCacheClear().await<JsAny?>() } }
}

actual fun coverDiskCache(context: coil3.PlatformContext): coil3.disk.DiskCache? = null

actual fun readBundledLocale(code: String): String? = null

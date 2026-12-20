package ru.libra.music

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.File
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Build
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.util.UUID

@SuppressLint("StaticFieldLeak")
object AppContext {
    lateinit var context: Context
}

actual object Platform {
    actual val name: String = "android"
    actual val deviceName: String = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
    // по умолчанию OkHttp обрывает ответ через 10 с: долгий запрос экрана скачивания столько и ждёт
    actual fun httpClient(): HttpClient = HttpClient(OkHttp) {
        engine { config { readTimeout(90, java.util.concurrent.TimeUnit.SECONDS) } }
    }
    actual fun nowMs(): Long = System.currentTimeMillis()
    actual fun uuid(): String = UUID.randomUUID().toString()
    actual fun openUrl(url: String) {
        AppContext.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

actual fun watchNetwork(onChange: (Boolean) -> Unit) {
    val cm = AppContext.context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val main = Handler(Looper.getMainLooper())
    onChange(cm.activeNetwork != null)
    cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { main.post { onChange(true) } }
        override fun onLost(network: Network) { main.post { onChange(false) } }
    })
}

/** Приложение на экране или свёрнуто: сообщает MainActivity (onStart/onStop). */
object AppVisibility {
    var onChange: ((Boolean) -> Unit)? = null
}

actual fun watchPageVisibility(onChange: (Boolean) -> Unit) { AppVisibility.onChange = onChange }

actual object Prefs {
    private val sp by lazy { AppContext.context.getSharedPreferences("libra", Context.MODE_PRIVATE) }
    actual fun get(key: String): String? = sp.getString(key, null)
    actual fun set(key: String, value: String?) {
        sp.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}

actual object LibraryCache {
    private val dir get() = File(AppContext.context.cacheDir, "library").apply { mkdirs() }

    actual suspend fun read(name: String): String? = withContext(Dispatchers.IO) {
        File(dir, name).takeIf { it.exists() }?.readText()
    }

    actual suspend fun write(name: String, text: String) = withContext(Dispatchers.IO) {
        File(dir, name).writeText(text)
    }

    actual suspend fun delete(name: String) = withContext(Dispatchers.IO) { File(dir, name).delete(); Unit }

    actual suspend fun clear() = withContext(Dispatchers.IO) { dir.deleteRecursively(); Unit }
}

/** Потолок на всякий случай: вся библиотека в нужных размерах — сотни мегабайт. */
private const val COVER_CACHE_BYTES = 4L shl 30

actual fun coverDiskCache(context: coil3.PlatformContext): coil3.disk.DiskCache? =
    coil3.disk.DiskCache.Builder()
        .directory(okio.Path.run { java.io.File(context.filesDir, "covers").toOkioPath() })
        .maxSizeBytes(COVER_CACHE_BYTES)
        .build()

actual fun readBundledLocale(code: String): String? {
    val assets = AppContext.context.assets
    val paths = listOf(
        "composeResources/libramusic.composeapp.generated.resources/files/i18n/$code.json",
        "files/i18n/$code.json",
    )
    for (p in paths) {
        val text = runCatching { assets.open(p).bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
        if (text != null) return text
    }
    return null
}

package ru.libra.music

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import kotlinx.browser.document
import kotlinx.browser.window
import ru.libra.music.ui.AppState

private fun jsPushState(): Unit = js("history.pushState({ libra: true }, '', location.href)")
private fun jsHistoryBack(): Unit = js("history.back()")

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    // ссылки внутрь приложения через #: https://libramusic…/#album/<id>, #stats, #play/<albumId>
    fun follow() { window.location.hash.removePrefix("#").takeIf { it.isNotEmpty() }?.let { AppState.openLink(it) } }
    window.addEventListener("hashchange", { follow() })
    follow()
    // «Назад» браузера / боковая кнопка мыши: каждый переход в приложении — запись в истории
    AppState.historyPush = { jsPushState() }
    AppState.historyBack = { jsHistoryBack() }
    window.addEventListener("popstate", { AppState.doBack() })
    ComposeViewport(document.getElementById("app")!!) { App(defaultServer = siteOrigin()) }
}

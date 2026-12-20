package ru.libra.music.ui

import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.supervisorScope

/** Ошибка одного запроса не прерывает другие разделы; результат общего обновления остаётся ошибкой. */
internal suspend fun loadHomeParts(
    favorites: suspend () -> Unit,
    library: suspend () -> Unit,
    lists: suspend () -> Unit,
) = supervisorScope {
    val jobs = listOf(async { favorites() }, async { library() }, async { lists() })
    jobs.joinAll()
    jobs.forEach { it.await() }
}

package ru.libra.music.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class HomeLoadingTest {
    @Test fun sectionsFinishIndependently(): Unit = runBlocking {
        val favoritesGate = CompletableDeferred<Unit>()
        val albumsGate = CompletableDeferred<Unit>()
        val favoritesDone = CompletableDeferred<Unit>()
        val albumsDone = CompletableDeferred<Unit>()
        val job = async {
            loadHomeParts(
                favorites = { favoritesGate.await(); favoritesDone.complete(Unit) },
                library = { albumsGate.await(); albumsDone.complete(Unit) },
                lists = {},
            )
        }
        albumsGate.complete(Unit)
        albumsDone.await()
        assertFalse(favoritesDone.isCompleted)
        assertFalse(job.isCompleted)
        favoritesGate.complete(Unit)
        job.await()
        assertEquals(Unit, favoritesDone.await())
    }

    @Test fun failedSectionDoesNotCancelOtherSections(): Unit = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val completed = CompletableDeferred<Unit>()
        val job = async {
            runCatching {
                loadHomeParts(
                    favorites = { error("unavailable") },
                    library = { gate.await(); completed.complete(Unit) },
                    lists = {},
                )
            }
        }
        gate.complete(Unit)
        completed.await()
        assertFailsWith<IllegalStateException> { job.await().getOrThrow() }
    }
}

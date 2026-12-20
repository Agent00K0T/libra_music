package ru.libra.music.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import ru.libra.music.data.Album
import ru.libra.music.data.Api
import ru.libra.music.data.Artist
import ru.libra.music.data.Session
import ru.libra.music.data.Song
import ru.libra.music.data.SubsonicCreds
import kotlin.math.abs
import kotlin.test.assertTrue

class ArtistScreenTest {
    @get:Rule val ui = createComposeRule()

    @Test fun tracksFollowPageAndExpandWithoutJumping() {
        val id = "test-artist"
        val albums = (1..20).map { Album("album-$it", "Album $it", "Artist", id) }
        val songs = (1..60).map { Song("song-$it", "Song $it", artist = "Artist", artistId = id) }
        ui.runOnIdle {
            AppState.api = Api(Session("http://127.0.0.1:1", "", "", SubsonicCreds("", "", "")))
            AppState.artistPages[id] = Artist(id, "Artist", album = albums) to songs
        }
        ui.setContent { MaterialTheme { Box(Modifier.size(1000.dp, 700.dp)) { ArtistScreen(id) } } }
        ui.waitUntil(10000) { ui.onAllNodes(androidx.compose.ui.test.hasTestTag("artist-tracks")).fetchSemanticsNodes().isNotEmpty() }
        fun tracks() = ui.onNodeWithTag("artist-tracks").fetchSemanticsNode().boundsInRoot
        fun photoY() = ui.onNodeWithTag("artist-photo").fetchSemanticsNode().layoutInfo.coordinates!!.positionInRoot().y
        fun tracksY() = ui.onNodeWithTag("artist-tracks").fetchSemanticsNode().layoutInfo.coordinates!!.positionInRoot().y
        val startPhoto = photoY()
        val startTracks = tracks()
        val relative = tracksY() - startPhoto
        val range = ui.onNodeWithTag("artist-page").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(range.maxValue() > 1f, "Прокрутка недоступна: max=${range.maxValue()}, photo=$startPhoto, tracks=$startTracks")
        ui.mainClock.autoAdvance = false
        ui.onNodeWithTag("artist-page").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100f) }
        repeat(24) {
            ui.mainClock.advanceTimeBy(16)
            assertTrue(abs((tracksY() - photoY()) - relative) <= 1f, "Список не должен отставать при прокрутке")
        }
        ui.mainClock.autoAdvance = true
        ui.waitForIdle()
        val movedPhoto = photoY()
        val movedTracks = tracks()
        assertTrue(movedPhoto < startPhoto, "Страница должна прокрутиться: $startPhoto → $movedPhoto")
        assertTrue(abs((tracksY() - movedPhoto) - relative) <= 1f, "Список должен двигаться вместе с фото")
        ui.mainClock.autoAdvance = false
        ui.onNodeWithTag("artist-tracks").performMouseInput { enter(center); scroll(1f) }
        var previous = movedTracks.height
        repeat(22) {
            ui.mainClock.advanceTimeBy(16)
            val current = tracks().height
            assertTrue(current + 1f >= previous, "Раскрытие не должно идти назад: $previous → $current")
            assertTrue(abs((tracksY() - photoY()) - relative) <= 1f, "Список не должен отставать во время раскрытия")
            previous = current
        }
        assertTrue(previous > movedTracks.height + 20f, "Список должен раскрыться")
        ui.onNodeWithTag("artist-tracks").performMouseInput { exit() }
        repeat(22) {
            ui.mainClock.advanceTimeBy(16)
            val current = tracks().height
            assertTrue(current <= previous + 1f, "Сворачивание не должно идти назад: $previous → $current")
            assertTrue(abs((tracksY() - photoY()) - relative) <= 1f, "Список не должен отставать во время сворачивания")
            previous = current
        }
        assertTrue(abs(previous - movedTracks.height) <= 2f, "Список должен свернуться")
        ui.mainClock.autoAdvance = true
        ui.onNodeWithTag("artist-tracks").performTouchInput { swipeUp() }
        ui.waitForIdle()
        assertTrue(tracks().height > movedTracks.height + 20f, "Жест по списку должен его раскрыть")
        ui.onNodeWithTag("artist-photo").performTouchInput { swipeUp() }
        ui.waitForIdle()
        assertTrue(tracks().height <= movedTracks.height + 2f, "Жест вне списка должен его свернуть")
    }

    @Test fun trackMenuOpensAtPointer() {
        var played = false
        ui.setContent {
            MaterialTheme {
                Box(Modifier.width(600.dp).testTag("song-area")) {
                    SongRow(Song("context-test", "Test song"), onClick = { played = true })
                }
            }
        }
        val area = ui.onNodeWithTag("song-area").fetchSemanticsNode().boundsInWindow
        ui.onNodeWithTag("song-area").performMouseInput { click(Offset(100f, 30f), button = MouseButton.Secondary) }
        ui.onNodeWithText("Играть следующим").assertIsDisplayed()
        val menu = ui.onNodeWithText("Играть следующим").fetchSemanticsNode().boundsInWindow
        assertTrue(abs(menu.left - (area.left + 100f)) < 70f, "Меню должно открываться рядом с указателем")
        assertTrue(!played, "Правая кнопка не должна запускать воспроизведение")
    }


    @Test fun albumCardHidesMenuButtonOnDesktop() {
        ui.setContent {
            MaterialTheme {
                AlbumCard(Album("album-context", "Album", "Artist"), Modifier.width(200.dp).testTag("album-card")) {}
            }
        }
        ui.onNodeWithContentDescription("Действия с альбомом").assertDoesNotExist()
    }

    @Test fun albumCardOpensMenuOnRightClick() {
        var opened = false
        ui.setContent {
            MaterialTheme {
                AlbumCard(Album("album-context", "Album", "Artist"), Modifier.width(200.dp).testTag("album-card")) { opened = true }
            }
        }
        ui.onNodeWithTag("album-card").performMouseInput { click(Offset(100f, 100f), button = MouseButton.Secondary) }
        assertTrue(!opened, "Правая кнопка не должна открывать карточку")
        ui.onNodeWithText("Перемешать").assertIsDisplayed()
    }

}

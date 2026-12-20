package ru.libra.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import ru.libra.music.ui.tracksCount
import ru.libra.music.data.translatedServerError
import ru.libra.music.ui.SettingsScreen
import ru.libra.music.ui.localizedHeatmapSlot
import ru.libra.music.ui.Heatmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule

class LanguageTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun selectionChangesTextAndIsStoredOnDevice() {
        Language.select("en")
        assertEquals("Settings", "Настройки".tr("Settings"))
        assertEquals("en", Prefs.get("language"))
        assertEquals("1 track", tracksCount(1))
        assertEquals("21 tracks", tracksCount(21))
        assertEquals("Your session expired. Please sign in again", translatedServerError("сессия истекла, войдите снова"))
        assertEquals("unknown details", translatedServerError("unknown details"))
        assertEquals(listOf("Night", "Dawn", "Morning", "Day", "Evening", "Late"),
            listOf("Ночь", "Рассвет", "Утро", "День", "Вечер", "Поздно").map(::localizedHeatmapSlot))
        assertEquals("Other", localizedHeatmapSlot("Other"))
        Language.select("ru")
        assertEquals("Настройки", "Настройки".tr("Settings"))
        assertEquals("ru", Prefs.get("language"))
        assertEquals("21 трек", tracksCount(21))
        assertEquals("Ночь", localizedHeatmapSlot("Ночь"))
        assertFailsWith<IllegalArgumentException> { Language.select("unsupported") }
        assertEquals("ru", Prefs.get("language"))
    }

    @Test
    fun settingsSwitchUpdatesVisibleLanguage() {
        Language.select("ru")
        ui.setContent { MaterialTheme { SettingsScreen() } }
        ui.onNodeWithText("Язык").assertIsDisplayed()
        ui.onNodeWithText("English").performClick()
        ui.onNodeWithText("Language").assertIsDisplayed()
        ui.onNodeWithText("Русский").performClick()
        ui.onNodeWithText("Язык").assertIsDisplayed()
    }

    @Test
    fun heatmapUsesSelectedLanguageForServerLabels() {
        Language.select("en")
        ui.setContent { MaterialTheme { Heatmap(listOf(List(6) { 1.0 }), listOf("Ночь", "Рассвет", "Утро", "День", "Вечер", "Поздно")) } }
        ui.onNodeWithText("Morning").assertIsDisplayed()
        ui.runOnIdle { Language.select("ru") }
        ui.onNodeWithText("Утро").assertIsDisplayed()
    }
}

package ru.libra.music.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.sun.net.httpserver.HttpServer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import ru.libra.music.data.Api
import ru.libra.music.data.MediaCrop
import ru.libra.music.data.Session
import ru.libra.music.data.SubsonicCreds
import ru.libra.music.tr

class PhotoCropDependencyTest {
    @get:Rule val ui = createComposeRule()

    @Test fun pngCropWorksWithoutFileMetadataLibraries() = checkCrop("png")

    @Test fun jpegCropWorksWithoutFileMetadataLibraries() = checkCrop("jpeg")

    private fun checkCrop(format: String) {
        assertFailsWith<ClassNotFoundException> { Class.forName("com.drew.imaging.ImageMetadataReader") }
        assertFailsWith<ClassNotFoundException> { Class.forName("com.adobe.internal.xmp.XMPMeta") }
        val image = BufferedImage(600, 300, BufferedImage.TYPE_INT_RGB)
        val bytes = ByteArrayOutputStream().also { check(ImageIO.write(image, format, it)) }.toByteArray()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/photo") { response ->
            response.responseHeaders.add("Content-Type", "image/$format")
            response.sendResponseHeaders(200, bytes.size.toLong())
            response.responseBody.use { it.write(bytes) }
        }
        server.start()
        val oldApi = AppState.api
        var saved: MediaCrop? = null
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            ui.runOnIdle { AppState.api = Api(Session(base, "", "", SubsonicCreds("", "", ""))) }
            ui.setContent { MaterialTheme { PhotoCropDialog("$base/photo", onFailed = { error("Изображение не открылось") }, onSave = { saved = it }) } }
            val save = "Сохранить".tr("Save")
            ui.waitUntil(15000) { ui.onAllNodes(androidx.compose.ui.test.hasText(save)).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Сбросить".tr("Reset")).assertIsDisplayed().performClick()
            ui.onNodeWithText(save).performClick()
            ui.runOnIdle {
                val crop = assertNotNull(saved)
                assertTrue(crop.x in 0f..1f && crop.y in 0f..1f)
                assertTrue(crop.w in 0f..1f && crop.h in 0f..1f)
                // Для не-квадратного фото 600×300 рамка по умолчанию — квадрат 1:1 по центру
                assertEquals(0.5f, crop.w, 0.02f)
                assertEquals(1f, crop.h, 0.02f)
            }
        } finally {
            ui.runOnIdle { AppState.api = oldApi }
            server.stop(0)
        }
    }
}

package ru.libra.music.ui

import androidx.compose.ui.graphics.toComposeImageBitmap
import com.materialkolor.ktx.themeColor
import org.jetbrains.skia.Image
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.assertTrue

class CoverColorTest {
    private fun bitmap(image: BufferedImage): androidx.compose.ui.graphics.ImageBitmap {
        val bytes = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        return Image.makeFromEncoded(bytes).toComposeImageBitmap()
    }

    private fun bands(vararg colors: Pair<Int, Int>): BufferedImage {
        val image = BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        var y = 0
        colors.forEach { (rgb, height) ->
            graphics.color = java.awt.Color(rgb)
            graphics.fillRect(0, y, 100, height)
            y += height
        }
        graphics.dispose()
        return image
    }

    @Test fun vividGreenTakesPrecedenceOverMutedBackground() {
        val image = bands(0x020605 to 50, 0x315e58 to 30, 0x03fa49 to 20)
        val color = seedFromImage(bitmap(image))
        assertTrue(color.green > color.blue * 1.5f, "Ожидается зелёный, получен $color")
    }

    @Test fun predominantlyBlueCoverStaysBlue() {
        val color = seedFromImage(bitmap(bands(0x152643 to 70, 0x246bf7 to 30)))
        assertTrue(color.blue > color.red * 1.5f, "Ожидается синий, получен $color")
    }

    @Test fun predominantlyRedCoverStaysRed() {
        val color = seedFromImage(bitmap(bands(0x401820 to 70, 0xed293c to 30)))
        assertTrue(color.red > color.blue * 1.5f, "Ожидается красный, получен $color")
    }

    @Test fun neutralCoverStaysNeutral() {
        val color = seedFromImage(bitmap(bands(0x101010 to 50, 0xc0c0c0 to 50)))
        assertTrue(color.isNeutral(), "Ожидается нейтральный цвет, получен $color")
    }

    @Test fun tinyVividDetailDoesNotReplaceBackground() {
        val image = bitmap(bands(0x244d56 to 98, 0x03fa49 to 2))
        val fallback = androidx.compose.ui.graphics.Color.Gray
        assertTrue(seedFromImage(image) == image.themeColor(fallback), "Небольшая деталь не должна менять основной цвет")
    }
}

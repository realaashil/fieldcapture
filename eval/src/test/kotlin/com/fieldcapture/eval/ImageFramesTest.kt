package com.fieldcapture.eval

import java.awt.Color
import java.awt.image.BufferedImage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ImageFramesTest {

    @Test
    fun `converts RGB to luma`() {
        val img = BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, Color.WHITE.rgb)
        img.setRGB(1, 0, Color.BLACK.rgb)

        val gray = ImageFrames.toGray(img)

        assertEquals(2, gray.width)
        assertEquals(1, gray.height)
        assertEquals(255, gray.at(0, 0))
        assertEquals(0, gray.at(1, 0))
    }

    @Test
    fun `pure red maps to Rec601 luma`() {
        val img = BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, Color.RED.rgb)
        // 0.299 * 255 = 76.2 -> 76
        assertEquals(76, ImageFrames.toGray(img).at(0, 0))
    }
}

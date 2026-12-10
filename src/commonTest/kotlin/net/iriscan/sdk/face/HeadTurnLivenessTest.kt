package net.iriscan.sdk.face

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.ImageColorType
import net.iriscan.sdk.core.image.createColor
import net.iriscan.sdk.face.impl.greyOf
import net.iriscan.sdk.face.impl.headTurnChallenge
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HeadTurnLivenessTest {

    @Test
    fun greyLevelsAreOpenCvs() {
        // cv2.cvtColor(..., COLOR_BGR2GRAY) of the same pixels, OpenCV 4.11
        val rgb = listOf(
            intArrayOf(255, 0, 0) to 76, intArrayOf(0, 255, 0) to 150, intArrayOf(0, 0, 255) to 29,
            intArrayOf(12, 200, 99) to 132, intArrayOf(128, 128, 128) to 128, intArrayOf(1, 2, 3) to 2,
            intArrayOf(250, 17, 140) to 101,
        )
        val image = Image(rgb.size, 1, ImageColorType.RGB, IntArray(rgb.size) { createColor(rgb[it].first[0], rgb[it].first[1], rgb[it].first[2]) })
        val grey = greyOf(image)
        for ((i, p) in rgb.withIndex()) assertEquals(p.second.toFloat(), grey.pixels[i], "pixel ${p.first.toList()}")
        // Android bitmaps carry alpha in the top byte; it must not change the grey level
        val withAlpha = Image(1, 1, ImageColorType.RGB, intArrayOf(0xFF000000.toInt() or createColor(12, 200, 99)))
        assertEquals(132f, greyOf(withAlpha).pixels[0])
    }

    @Test
    fun everyChallengeHasALeftOrRightTurn() {
        val r = Random(7)
        repeat(2000) {
            val c = headTurnChallenge(steps = 2, stepTimeoutMillis = 3000, random = r)
            assertTrue(c.steps.any { it == 1 || it == 2 }, "${c.steps}")
            assertEquals(3000, c.stepTimeoutMillis)
        }
        assertTrue(headTurnChallenge(1, 4000, r).steps.single() in 1..2)
    }

    @Test
    fun propertiesAreChecked() {
        assertFailsWith<IllegalArgumentException> { HeadTurnLivenessProperties(null, Double.NaN) }
        assertFailsWith<IllegalArgumentException> { HeadTurnLivenessProperties(null, -8.0, turnDegrees = 60.0) }
        assertFailsWith<IllegalArgumentException> { HeadTurnLivenessProperties(null, -8.0, steps = 0) }
        HeadTurnLivenessProperties(null, -8.0)
        assertFailsWith<IllegalArgumentException> { HeadTurnLightProperties(HeadTurnLightSource.TORCH, 1.5) }
        assertFailsWith<IllegalArgumentException> {
            HeadTurnLightProperties(HeadTurnLightSource.SCREEN_COLOUR, Double.NaN)
        }
        HeadTurnLivenessProperties(null, -8.0, light = HeadTurnLightProperties(HeadTurnLightSource.SCREEN_COLOUR, 0.5))
    }
}

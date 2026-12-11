package net.iriscan.sdk.face

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.ImageColorType
import net.iriscan.sdk.face.impl.HeadTurnSummary
import kotlin.test.Test
import kotlin.test.assertEquals

class HeadTurnSummaryTest {

    @Test
    fun numbersAreWrittenTheSameOnEveryPlatform() {
        // what a server's parser reads: no exponent, at most six decimals, no trailing zeros
        assertEquals("-6.8251", HeadTurnSummary.number(-6.8251))
        assertEquals("-8.096912", HeadTurnSummary.number(-8.0969123456))
        assertEquals("0.41", HeadTurnSummary.number(0.41))
        assertEquals("0.0001", HeadTurnSummary.number(1.0E-4))
        assertEquals("12", HeadTurnSummary.number(12.0))
        assertEquals("0", HeadTurnSummary.number(-0.0))
        assertEquals("0", HeadTurnSummary.number(-4.0E-7))
        assertEquals("-0.000001", HeadTurnSummary.number(-6.0E-7))
        assertEquals("123456.5", HeadTurnSummary.number(123456.5))
        assertEquals("NaN", HeadTurnSummary.number(Double.NaN))
        assertEquals("NaN", HeadTurnSummary.number(Double.NEGATIVE_INFINITY))
        assertEquals("NaN", HeadTurnSummary.number(2.0E12))
    }

    @Test
    fun theFaceCropIsASquareAroundThePointsWithinTheImage() {
        val image = Image(100, 80, ImageColorType.RGB, IntArray(100 * 80) { it })
        // points spanning x 40..60, y 30..50: a 32-pixel square (1.6 x 20) centred on (50, 40)
        val x = doubleArrayOf(40.0, 60.0, 50.0)
        val y = doubleArrayOf(30.0, 50.0, 40.0)
        val crop = HeadTurnSummary.faceCrop(image, x, y)
        assertEquals(32, crop.width)
        assertEquals(32, crop.height)
        assertEquals(image[34, 24], crop[0, 0])
        assertEquals(image[65, 55], crop[31, 31])
        // near the edge the square is cut to the image
        val edge = HeadTurnSummary.faceCrop(image, doubleArrayOf(0.0, 20.0), doubleArrayOf(60.0, 80.0))
        assertEquals(image[0, 54], edge[0, 0])
        assertEquals(26, edge.height)
        assertEquals(26, edge.width)
    }
}

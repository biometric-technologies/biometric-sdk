package net.iriscan.sdk.face

import net.iriscan.sdk.face.impl.anotherFaceInFrame
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A second face of comparable size stops the head-turn check; a small face far behind the person does not. */
class OtherFaceTest {

    private fun other(vararg widths: Double) = anotherFaceInFrame(widths)

    @Test
    fun noFaceOrOneFaceIsNotAnotherFace() {
        assertFalse(other())
        assertFalse(other(180.0))
    }

    @Test
    fun aSecondFaceAtLeastHalfAsWideIsAnotherFace() {
        assertTrue(other(180.0, 180.0))
        assertTrue(other(180.0, 90.0))
        assertTrue(other(90.0, 180.0))
    }

    @Test
    fun smallFacesInTheBackgroundAreNot() {
        assertFalse(other(180.0, 89.9))
        assertFalse(other(40.0, 200.0, 60.0, 30.0))
        assertTrue(other(40.0, 200.0, 120.0))
    }
}

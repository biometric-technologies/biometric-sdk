package net.iriscan.sdk.face

import net.iriscan.sdk.FaceConfig
import net.iriscan.sdk.face.impl.FaceOperationsImpl
import org.bytedeco.javacpp.Loader
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeadTurnLivenessJvmTest {

    @Test
    fun theCheckIsOffUnlessConfigured() {
        val face = FaceOperationsImpl(FaceConfig(null, null, null, FaceLivenessDetectionProperties(null, null)))
        assertFailsWith<IllegalStateException> { face.livenessHeadTurn() }
    }

    @Test
    fun aCheckStartsAndTakesFrames() {
        if (Loader.getPlatform() !in setOf("linux-x86_64", "linux-arm64", "macosx-x86_64", "macosx-arm64", "windows-x86_64")) return
        val props = FaceLivenessDetectionProperties(null, null, headTurn = HeadTurnLivenessProperties(null, parallaxThreshold = -7.9))
        val check = FaceOperationsImpl(FaceConfig(null, null, null, props)).livenessHeadTurn().start()
        assertEquals(3, check.steps.size)
        assertNotNull(check.currentDirection)
        // the JVM has no head-position detection (it always says straight), so a check here never completes
        val frame = BufferedImage(320, 240, BufferedImage.TYPE_INT_RGB)
        assertEquals(HeadTurnLivenessState.IN_PROGRESS, check.onFrame(frame, 0))
        assertEquals(HeadTurnLivenessState.IN_PROGRESS, check.onFrame(frame, 33))
        assertFalse(check.inLightPhase)
    }

    @Test
    fun aCheckWithLightStartsWithIt() {
        if (Loader.getPlatform() !in setOf("linux-x86_64", "linux-arm64", "macosx-x86_64", "macosx-arm64", "windows-x86_64")) return
        val light = HeadTurnLightProperties(HeadTurnLightSource.SCREEN_COLOUR, threshold = 0.5)
        val props = FaceLivenessDetectionProperties(
            null, null, headTurn = HeadTurnLivenessProperties(null, parallaxThreshold = -7.9, light = light),
        )
        val check = FaceOperationsImpl(FaceConfig(null, null, null, props)).livenessHeadTurn().start()
        assertTrue(check.inLightPhase)
        // no face on a black frame: the sequence waits, shows nothing, and gives up after the step timeout
        val frame = BufferedImage(320, 240, BufferedImage.TYPE_INT_RGB)
        assertEquals(HeadTurnLivenessState.IN_PROGRESS, check.onFrame(frame, 0))
        assertNull(check.screenColour)
        assertFalse(check.torchOn)
        assertEquals(HeadTurnLivenessState.NO_FACE, check.onFrame(frame, 4001))
        assertFalse(check.inLightPhase)
        assertNull(check.lightScore)
        assertEquals(emptyList(), check.parallaxScores)
    }
}

package net.iriscan.sdk.face

import net.iriscan.sdk.FaceConfig
import net.iriscan.sdk.face.impl.FaceOperationsImpl
import org.bytedeco.javacpp.Loader
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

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
    }
}

package net.iriscan.sdk.face

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.ImageColorType
import net.iriscan.sdk.face.impl.FaceMeshInternal
import net.iriscan.sdk.face.impl.FaceMeshRoi
import org.bytedeco.javacpp.Loader
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The bundled face landmark model loads from the jar and runs in TensorFlow Lite. Its crop and output are
 * tested in FaceMeshTensorsTest; real faces are not stored in this repository.
 */
class BundledFaceMeshTest {

    @Test
    fun modelIsTheMediaPipeFile() {
        val model = assertNotNull(javaClass.getResourceAsStream("/models/face_landmark.tflite")).use { it.readBytes() }
        val sha = MessageDigest.getInstance("SHA-256").digest(model).joinToString("") { "%02x".format(it) }
        // the file of the MediaPipe 0.10.18 Python package, see models/NOTICE.md
        assertEquals("1055cb9d4a9ca8b8c688902a3a5194311138ba256bcc94e336d8373a5f30c814", sha)
    }

    @Test
    fun blankImagesGiveNoMesh() {
        // build.gradle.kts adds TensorFlow Lite natives for these platforms only (as in BundledFaceDetectorTest)
        if (Loader.getPlatform() !in PLATFORMS_WITH_NATIVES) {
            println("BundledFaceMeshTest skipped: no TensorFlow Lite natives for ${Loader.getPlatform()}")
            return
        }
        val mesh = FaceMeshInternal(null)
        val flat = Image(640, 480, ImageColorType.RGB, IntArray(640 * 480) { 0x808080 })
        // no face is detected
        assertNull(mesh.landmarks(flat))
        // the model itself runs on a crop of it: both outputs are read (InterpreterImpl checks their sizes, so
        // swapped outputs would throw), and its face flag says there is no face (logit about -12)
        assertNull(mesh.landmarks(flat, FaceMeshRoi(320.0, 240.0, 200.0, 0.0)))
    }

    private companion object {
        val PLATFORMS_WITH_NATIVES = setOf("linux-x86_64", "linux-arm64", "macosx-x86_64", "macosx-arm64", "windows-x86_64")
    }
}

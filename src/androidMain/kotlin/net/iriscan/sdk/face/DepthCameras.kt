package net.iriscan.sdk.face

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.Image
import java.nio.ByteOrder

/**
 * Depth cameras that a phone exposes to apps through Camera2 ([CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES]
 * with DEPTH_OUTPUT, frames in [ImageFormat.DEPTH16]). Android does not require phones to expose them, and most do
 * not, also those with a 3D face unlock; CameraX has no depth output. A camera listed here can be opened with Camera2
 * and read with an ImageReader in DEPTH16.
 */
object DepthCameras {
    class Info(
        val cameraId: String,
        /** [CameraCharacteristics.LENS_FACING]: front, back or external. */
        val facing: Int?,
        /** DEPTH16 sizes the camera offers, as width x height. */
        val sizes: List<Pair<Int, Int>>,
    )

    /** Every camera with depth output, physical cameras of logical ones included. */
    fun list(context: Context): List<Info> {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val ids = LinkedHashSet<String>()
        for (id in manager.cameraIdList) {
            ids += id
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                ids += manager.getCameraCharacteristics(id).physicalCameraIds
            }
        }
        return ids.mapNotNull { id ->
            val c = try {
                manager.getCameraCharacteristics(id)
            } catch (_: Exception) {
                return@mapNotNull null
            }
            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: return@mapNotNull null
            if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT !in caps) return@mapNotNull null
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(ImageFormat.DEPTH16)?.map { it.width to it.height }.orEmpty()
            Info(id, c.get(CameraCharacteristics.LENS_FACING), sizes)
        }
    }

    /** The depth cameras facing the user. */
    fun front(context: Context): List<Info> = list(context).filter { it.facing == CameraCharacteristics.LENS_FACING_FRONT }
}

/**
 * A [DepthFrame] from a Camera2 image in [ImageFormat.DEPTH16]: the low 13 bits of each sample are the range in
 * millimetres, the top 3 bits its confidence (0: full, 1: none, k: (k - 1) / 7). Samples with a confidence below
 * [minConfidence] get no depth. Null for another format. The map is in the depth camera's own view: register it to
 * the colour frames (same field of view and aspect) before [DepthFrame] is used with them.
 */
fun depthFrameOf(image: Image, timestampMillis: Long, minConfidence: Double = 0.5): DepthFrame? {
    if (image.format != ImageFormat.DEPTH16) return null
    val plane = image.planes[0]
    val buffer = plane.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    val w = image.width
    val h = image.height
    val out = FloatArray(w * h)
    for (y in 0 until h) {
        for (x in 0 until w) {
            val s = buffer.getShort(y * plane.rowStride + x * plane.pixelStride).toInt() and 0xFFFF
            val range = s and 0x1FFF
            val c = (s shr 13) and 0x7
            val confidence = if (c == 0) 1.0 else (c - 1) / 7.0
            out[y * w + x] = if (range == 0 || confidence < minConfidence) 0f else range / 1000f
        }
    }
    return DepthFrame(w, h, out, timestampMillis)
}

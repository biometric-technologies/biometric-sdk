package net.iriscan.sdk.face

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.get
import kotlinx.cinterop.plus
import kotlinx.cinterop.reinterpret
import platform.AVFoundation.AVDepthData
import platform.CoreVideo.CVPixelBufferGetBaseAddress
import platform.CoreVideo.CVPixelBufferGetBytesPerRow
import platform.CoreVideo.CVPixelBufferGetHeight
import platform.CoreVideo.CVPixelBufferGetWidth
import platform.CoreVideo.CVPixelBufferLockBaseAddress
import platform.CoreVideo.CVPixelBufferUnlockBaseAddress
import platform.CoreVideo.kCVPixelBufferLock_ReadOnly
import platform.CoreVideo.kCVPixelFormatType_DepthFloat32

/**
 * A [DepthFrame] from the TrueDepth camera (iPhones with Face ID): an [AVDepthData] from an
 * `AVCaptureDepthDataOutput` on the front `builtInTrueDepthCamera`, or ARKit's `ARFrame.capturedDepthData` in face
 * tracking. Disparity is converted to depth in metres. Synchronise it with the video frames
 * (`AVCaptureDataOutputSynchronizer`): the depth stream runs at its own, lower rate, and on some devices it stops or
 * comes back empty while video goes on, which then simply gives no depth measurement. Null if the map cannot be read.
 */
@OptIn(ExperimentalForeignApi::class)
fun depthFrameOf(depthData: AVDepthData, timestampMillis: Long): DepthFrame? {
    val depth = if (depthData.depthDataType == kCVPixelFormatType_DepthFloat32) depthData
    else depthData.depthDataByConvertingToDepthDataType(kCVPixelFormatType_DepthFloat32)
    val buffer = depth.depthDataMap ?: return null
    CVPixelBufferLockBaseAddress(buffer, kCVPixelBufferLock_ReadOnly)
    try {
        val w = CVPixelBufferGetWidth(buffer).toInt()
        val h = CVPixelBufferGetHeight(buffer).toInt()
        val rowBytes = CVPixelBufferGetBytesPerRow(buffer).toLong()
        val base = CVPixelBufferGetBaseAddress(buffer)?.reinterpret<ByteVar>() ?: return null
        if (w <= 0 || h <= 0) return null
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            val row = (base + y * rowBytes)!!.reinterpret<FloatVar>()
            for (x in 0 until w) out[y * w + x] = row[x]
        }
        return DepthFrame(w, h, out, timestampMillis)
    } finally {
        CVPixelBufferUnlockBaseAddress(buffer, kCVPixelBufferLock_ReadOnly)
    }
}

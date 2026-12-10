package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.face.FaceMeshModelConfiguration

/**
 * MediaPipe's face mesh: the platform's face detector finds the largest face, and the face landmark model gives
 * its 468 points in image pixels (crop and decoding in [FaceMeshTensors], the same on every platform).
 *
 * [config] says where the model comes from. On the JVM it may be null: the model is bundled in the jar. On
 * Android and iOS it is required.
 */
internal expect class FaceMeshInternal(config: FaceMeshModelConfiguration?) {

    /** The mesh of the largest face, or null when there is no face or the model does not see one in the crop. */
    fun landmarks(image: Image): FaceMeshPoints?

    /** The mesh in a given crop; in a video the crop can follow the previous frame's mesh instead of a detection. */
    fun landmarks(image: Image, roi: FaceMeshRoi): FaceMeshPoints?
}

/** MediaPipe's face mesh graph drops a face below this probability (min_tracking_confidence 0.5). */
internal const val MIN_FACE_MESH_PROBABILITY = 0.5

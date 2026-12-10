package net.iriscan.sdk.face.impl

import net.iriscan.sdk.face.GreyImage
import net.iriscan.sdk.face.Planarity
import net.iriscan.sdk.face.PointTracker
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The head-turn liveness measurement for one turn: is what turned in front of the camera a head, or a flat
 * surface (a photo, a print, a screen)?
 *
 * Input: the frames from the straight face to the turned face, and the face mesh of the first and the last
 * frame. Two measures of how far the motion is from that of a surface, both on the [RIGID_POINTS] of the mesh
 * (above the base of the nose, without eyelids and brows, so that speech and blinks do not count):
 *
 *  - the mesh measure: [Planarity.bentResidual] between the two meshes. The mesh model fits a 3D face to
 *    whatever it sees, so it is easy to fool with a bent print; the bend is removed first.
 *  - the pixel measure: the same points followed through the frames by their pixels ([follow]), and
 *    [Planarity.residual] of where they went. A photo on a screen fools pixels less than the mesh.
 *
 * The score is [Planarity.combinedScore] of the two; higher is more like a head. This is the score `combo_mq`
 * of the semi-synthetic evaluation in biometric-lab (liveness/eval/semisynthetic.py), where it was chosen on
 * a development set and then checked once on held-out videos. The operating threshold depends on the point
 * follower, so it is a parameter until it is measured with the follower the SDK ships.
 */
internal class HeadTurnParallax(
    /** Scores at or above this pass. */
    val threshold: Double,
    /** Follows points through the frames by their pixels; by default [PointTracker] sized to the face. */
    val follow: (frames: List<GreyImage>, x: DoubleArray, y: DoubleArray, eyeDistance: Double) -> PointTracker.Result =
        ::trackSizedToFace,
    /** Fewer followed points than this give no score. */
    val minPoints: Int = 40,
) {
    class Measurement(
        /** [Planarity.combinedScore]; NaN when a measure is missing. */
        val score: Double,
        val meshResidual: Double?,
        val flowResidual: Double?,
        /** How many of the [RIGID_POINTS] the pixel follower kept to the last frame. */
        val followedPoints: Int,
        /** score >= threshold; false when there is no score. */
        val live: Boolean,
    )

    fun measure(frames: List<GreyImage>, start: FaceMeshPoints, end: FaceMeshPoints): Measurement {
        require(frames.size >= 2) { "A turn needs at least two frames" }
        require(start.x.size >= MESH_POINTS && end.x.size >= MESH_POINTS) { "The mesh needs $MESH_POINTS points" }
        val e = eyeDistance(start)
        val ax = DoubleArray(RIGID_POINTS.size) { start.x[RIGID_POINTS[it]] }
        val ay = DoubleArray(RIGID_POINTS.size) { start.y[RIGID_POINTS[it]] }
        val bx = DoubleArray(RIGID_POINTS.size) { end.x[RIGID_POINTS[it]] }
        val by = DoubleArray(RIGID_POINTS.size) { end.y[RIGID_POINTS[it]] }
        val mesh = Planarity.bentResidual(ax, ay, bx, by, e)

        val followed = follow(frames, ax, ay, e)
        val kept = followed.alive.indices.filter { followed.alive[it] }
        val flow = if (kept.size < minPoints) null else Planarity.residual(
            DoubleArray(kept.size) { ax[kept[it]] }, DoubleArray(kept.size) { ay[kept[it]] },
            DoubleArray(kept.size) { followed.x[kept[it]] }, DoubleArray(kept.size) { followed.y[kept[it]] }, e,
        )
        val score = if (mesh == null || flow == null) Double.NaN else Planarity.combinedScore(mesh, flow)
        return Measurement(score, mesh, flow, kept.size, !score.isNaN() && score >= threshold)
    }

    companion object {
        const val MESH_POINTS = 468

        /** Corners of the eyes the evaluation measures the face size by (the person's right outer, left outer). */
        private const val RIGHT_EYE_OUTER = 33
        private const val LEFT_EYE_OUTER = 263

        fun eyeDistance(mesh: FaceMeshPoints): Double = hypot(
            mesh.x[LEFT_EYE_OUTER] - mesh.x[RIGHT_EYE_OUTER], mesh.y[LEFT_EYE_OUTER] - mesh.y[RIGHT_EYE_OUTER],
        )

        /**
         * The evaluation's pyramidal LK: window a quarter of the eye distance (11..31 pixels, odd), points that do
         * not come back within 2 % of the eye distance (at least half a pixel) are dropped.
         */
        fun trackSizedToFace(frames: List<GreyImage>, x: DoubleArray, y: DoubleArray, eyeDistance: Double) =
            PointTracker(
                windowSize = min(31.0, max(11.0, eyeDistance / 4)).toInt() or 1,
                maxForwardBackwardError = max(0.5, 0.02 * eyeDistance),
            ).track(frames, x, y)

        /**
         * Mesh points that do not move with speech or expression: canonical height above the base of the nose
         * (point 2) minus 0.2, and not on the eyes or brows (MediaPipe's FACEMESH_LEFT_EYE, RIGHT_EYE,
         * LEFT_EYEBROW, RIGHT_EYEBROW). The same 252 points as `rigid_points` in the evaluation.
         */
        val RIGID_POINTS = intArrayOf(
            1, 2, 3, 4, 5, 6, 8, 9, 10, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 34, 35, 36, 44, 45, 47,
            48, 49, 50, 51, 54, 56, 59, 60, 64, 67, 68, 69, 71, 75, 79, 93, 94, 97, 98, 99, 100, 101, 102, 103, 104,
            108, 109, 110, 111, 112, 113, 114, 115, 116, 117, 118, 119, 120, 121, 122, 123, 124, 125, 126, 127, 128,
            129, 130, 131, 134, 137, 139, 141, 142, 143, 147, 151, 156, 162, 166, 168, 174, 187, 188, 189, 190, 193,
            195, 196, 197, 198, 203, 205, 206, 209, 217, 218, 219, 220, 221, 222, 223, 224, 225, 226, 227, 228, 229,
            230, 231, 232, 233, 234, 235, 236, 237, 238, 239, 240, 241, 242, 243, 244, 245, 247, 248, 250, 251, 252,
            253, 254, 255, 256, 257, 258, 259, 260, 261, 264, 265, 266, 274, 275, 277, 278, 279, 280, 281, 284, 286,
            289, 290, 294, 297, 298, 299, 301, 305, 309, 323, 326, 327, 328, 329, 330, 331, 332, 333, 337, 338, 339,
            340, 341, 342, 343, 344, 345, 346, 347, 348, 349, 350, 351, 352, 353, 354, 355, 356, 357, 358, 359, 360,
            363, 366, 368, 370, 371, 372, 376, 383, 389, 392, 399, 411, 412, 413, 414, 417, 419, 420, 423, 425, 426,
            429, 437, 438, 439, 440, 441, 442, 443, 444, 445, 446, 447, 448, 449, 450, 451, 452, 453, 454, 455, 456,
            457, 458, 459, 460, 461, 462, 463, 464, 465, 467,
        )
    }
}

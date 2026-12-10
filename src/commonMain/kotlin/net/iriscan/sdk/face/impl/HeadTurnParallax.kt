package net.iriscan.sdk.face.impl

import net.iriscan.sdk.face.DenseFlow
import net.iriscan.sdk.face.GreyImage
import net.iriscan.sdk.face.Planarity
import net.iriscan.sdk.face.PointTracker
import kotlin.math.hypot

/**
 * The head-turn liveness measurement for one turn: is what turned in front of the camera a head, or a flat
 * surface (a photo, a print, a screen)?
 *
 * Input: the frames from the straight face to the turned face, and the face mesh of the first and the last
 * frame. A camera session feeds them one by one ([start], [Turn.add], [Turn.finish]), so only the last frame is
 * kept in memory. Two measures of how far the motion is from that of a surface, both on the [RIGID_POINTS] of the mesh
 * (above the base of the nose, without eyelids and brows, so that speech and blinks do not count):
 *
 *  - the mesh measure: [Planarity.bentResidual] between the two meshes. The mesh model fits a 3D face to
 *    whatever it sees, so it is easy to fool with a bent print; the bend is removed first.
 *  - the pixel measure: the same points followed through the frames by their pixels ([follower], by default
 *    [DenseFlow]), and [Planarity.residual] of where they went. A photo on a screen fools pixels less than the
 *    mesh.
 *
 * The score is [Planarity.combinedScore] of the two; higher is more like a head. This is the score `mq_dis_skip2`
 * of the semi-synthetic evaluation in biometric-lab (liveness/eval/semisynthetic.py), chosen on a development set
 * with OpenCV's DIS flow on every second frame; [DenseFlow] gives the same flow. Point by point tracking
 * ([PointTracker]) does clearly worse there: it sees the bend of a bent print. The threshold stays a parameter
 * until it is fixed from several draws of the evaluation.
 */
internal class HeadTurnParallax(
    /** Scores at or above this pass. */
    val threshold: Double,
    /**
     * Makes a follower for each turn; by default [DenseFlow] with OpenCV's medium preset on every second frame,
     * which the evaluation chose (`mq_dis_skip2`: better on the development set than every frame, at half the cost).
     */
    val follower: () -> Follower = { DenseFlowFollower(every = 2) },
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

    /** Follows points frame by frame by their pixels. */
    interface Follower {
        /** Starts at [first] with the points (x[i], y[i]); [eyeDistance] is the face size in pixels. */
        fun begin(first: GreyImage, x: DoubleArray, y: DoubleArray, eyeDistance: Double)

        fun next(frame: GreyImage)

        /** Where the points are in the last frame, and which ones are still followed. */
        fun result(): PointTracker.Result
    }

    /** Starts a turn at the straight frame [first] with its face mesh. */
    fun start(first: GreyImage, mesh: FaceMeshPoints): Turn = Turn(first, mesh)

    /** One turn, fed frame by frame. */
    inner class Turn internal constructor(first: GreyImage, start: FaceMeshPoints) {
        private val e: Double
        private val ax: DoubleArray
        private val ay: DoubleArray
        private val f = follower()

        /** Frames seen so far, the first one included. */
        var frames = 1
            private set

        init {
            require(start.x.size >= MESH_POINTS) { "The mesh needs $MESH_POINTS points" }
            e = eyeDistance(start)
            ax = DoubleArray(RIGID_POINTS.size) { start.x[RIGID_POINTS[it]] }
            ay = DoubleArray(RIGID_POINTS.size) { start.y[RIGID_POINTS[it]] }
            f.begin(first, ax, ay, e)
        }

        fun add(frame: GreyImage) {
            f.next(frame)
            frames++
        }

        /** The measurement from the first frame to the last one added, whose face mesh is [end] (null: no face). */
        fun finish(end: FaceMeshPoints?): Measurement {
            check(frames >= 2) { "A turn needs at least two frames" }
            require(end == null || end.x.size >= MESH_POINTS) { "The mesh needs $MESH_POINTS points" }
            val mesh = end?.let { m ->
                Planarity.bentResidual(
                    ax, ay, DoubleArray(RIGID_POINTS.size) { m.x[RIGID_POINTS[it]] },
                    DoubleArray(RIGID_POINTS.size) { m.y[RIGID_POINTS[it]] }, e,
                )
            }
            val followed = f.result()
            val kept = followed.alive.indices.filter { followed.alive[it] }
            val flow = if (kept.size < minPoints) null else Planarity.residual(
                DoubleArray(kept.size) { ax[kept[it]] }, DoubleArray(kept.size) { ay[kept[it]] },
                DoubleArray(kept.size) { followed.x[kept[it]] }, DoubleArray(kept.size) { followed.y[kept[it]] }, e,
            )
            val score = if (mesh == null || flow == null) Double.NaN else Planarity.combinedScore(mesh, flow)
            return Measurement(score, mesh, flow, kept.size, !score.isNaN() && score >= threshold)
        }
    }

    /** All frames of a turn at once. */
    fun measure(frames: List<GreyImage>, start: FaceMeshPoints, end: FaceMeshPoints): Measurement {
        require(frames.size >= 2) { "A turn needs at least two frames" }
        val turn = start(frames[0], start)
        for (k in 1 until frames.size) turn.add(frames[k])
        return turn.finish(end)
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

/**
 * [DenseFlow] from frame to frame, the way the evaluation follows the points: with [every] = 2 on every second
 * frame (frames 0, 2, 4, ...) and, when the last frame is not one of them, one more step to the last frame.
 */
internal class DenseFlowFollower(
    private val flow: DenseFlow = DenseFlow(),
    private val every: Int = 1,
) : HeadTurnParallax.Follower {
    init {
        require(every >= 1) { "every must be at least 1, was $every" }
    }

    private var prev: GreyImage? = null
    private var pending: GreyImage? = null
    private var count = 0
    private var px = DoubleArray(0)
    private var py = DoubleArray(0)

    override fun begin(first: GreyImage, x: DoubleArray, y: DoubleArray, eyeDistance: Double) {
        prev = first
        pending = null
        count = 0
        px = x.copyOf()
        py = y.copyOf()
    }

    override fun next(frame: GreyImage) {
        count++
        if (count % every == 0) step(frame) else pending = frame
    }

    override fun result(): PointTracker.Result {
        pending?.let { step(it) }
        return PointTracker.Result(px.copyOf(), py.copyOf(), BooleanArray(px.size) { true })
    }

    private fun step(frame: GreyImage) {
        val f = flow.calc(checkNotNull(prev) { "begin first" }, frame)
        for (i in px.indices) {
            val d = f.at(px[i], py[i])
            px[i] += d[0]
            py[i] += d[1]
        }
        prev = frame
        pending = null
    }
}

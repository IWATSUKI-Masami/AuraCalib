package jp.smdlab.auracalib

import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A rigid transform: x' = [rotation] (3 x 3, row by row) x + [translation], in metres.
 * "AToB" maps points in A's axes to B's.
 */
class Rigid(val rotation: DoubleArray, val translation: DoubleArray) {
    init {
        require(rotation.size == 9 && translation.size == 3)
    }

    fun apply(p: DoubleArray): DoubleArray = DoubleArray(3) { i ->
        rotation[i * 3] * p[0] + rotation[i * 3 + 1] * p[1] + rotation[i * 3 + 2] * p[2] + translation[i]
    }

    /** This after [first]: maps [first]'s source to this one's target. */
    operator fun times(first: Rigid): Rigid {
        val r = DoubleArray(9) { k ->
            val i = k / 3
            val j = k % 3
            rotation[i * 3] * first.rotation[j] + rotation[i * 3 + 1] * first.rotation[3 + j] + rotation[i * 3 + 2] * first.rotation[6 + j]
        }
        return Rigid(r, apply(first.translation))
    }

    fun inverse(): Rigid {
        val rt = DoubleArray(9) { k -> rotation[(k % 3) * 3 + k / 3] }
        val t = DoubleArray(3) { i -> -(rt[i * 3] * translation[0] + rt[i * 3 + 1] * translation[1] + rt[i * 3 + 2] * translation[2]) }
        return Rigid(rt, t)
    }

    /** The angle of the rotation that takes this one's to [other]'s, in degrees. */
    fun angleToDeg(other: Rigid): Double {
        // trace(R1^T R2) = 1 + 2 cos(angle)
        var trace = 0.0
        for (i in 0 until 3) for (k in 0 until 3) trace += rotation[k * 3 + i] * other.rotation[k * 3 + i]
        return Math.toDegrees(acos(((trace - 1) / 2).coerceIn(-1.0, 1.0)))
    }

    fun distanceTo(other: Rigid): Double {
        val dx = translation[0] - other.translation[0]
        val dy = translation[1] - other.translation[1]
        val dz = translation[2] - other.translation[2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** The rotation as one turn about an axis: the axis times the angle, in degrees. */
    fun rotationVectorDeg(): DoubleArray {
        val r = rotation
        val angle = acos(((r[0] + r[4] + r[8] - 1) / 2).coerceIn(-1.0, 1.0))
        val s = sin(angle)
        if (s < 1e-9) return DoubleArray(3)
        val k = Math.toDegrees(angle) / (2 * s)
        return doubleArrayOf((r[7] - r[5]) * k, (r[2] - r[6]) * k, (r[3] - r[1]) * k)
    }

    /** Row by row, 4 x 4 with the last row 0 0 0 1. */
    fun matrix4(): List<Double> = (0 until 3).flatMap { i -> listOf(rotation[i * 3], rotation[i * 3 + 1], rotation[i * 3 + 2], translation[i]) } +
        listOf(0.0, 0.0, 0.0, 1.0)

    companion object {
        val IDENTITY = Rigid(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), DoubleArray(3))

        /** From a unit quaternion (x, y, z, w), as Jetpack XR's Pose gives it. */
        fun fromQuaternion(x: Double, y: Double, z: Double, w: Double, translation: DoubleArray): Rigid {
            val n = sqrt(x * x + y * y + z * z + w * w)
            require(n > 0) { "zero quaternion" }
            val (a, b, c, d) = listOf(x / n, y / n, z / n, w / n)
            return Rigid(doubleArrayOf(
                1 - 2 * (b * b + c * c), 2 * (a * b - c * d), 2 * (a * c + b * d),
                2 * (a * b + c * d), 1 - 2 * (a * a + c * c), 2 * (b * c - a * d),
                2 * (a * c - b * d), 2 * (b * c + a * d), 1 - 2 * (a * a + b * b),
            ), translation.copyOf())
        }
    }
}

/**
 * One view for the camera-to-head calibration, taken while the head and the board stood still:
 * where the head was ([headToWorld], from the glasses' tracking) and where the camera saw the board
 * ([boardToCamera], from the image and the lens).
 */
class EyeSample(val headToWorld: Rigid, val boardToCamera: Rigid)

/**
 * Collects the views for the camera-to-head calibration (pure, on the camera thread): a view is taken
 * when the head and the board have held still for [HOLD_NANOS] and the head looks from a new enough
 * way. The board stays put (on a wall or a desk) and the head moves.
 */
class EyeSampler(val wanted: Int = WANTED) {
    sealed interface Step {
        data object NoBoard : Step
        data object NoHead : Step
        data object Moving : Step
        /** The head looks from about where it looked for an earlier view: turn or move it more. */
        data object SameAsBefore : Step
        data class Holding(val progress: Double) : Step
        data class Taken(val count: Int) : Step
        data object Done : Step
    }

    private val taken = ArrayList<EyeSample>()
    private var still: EyeSample? = null
    private var stillSince = 0L

    val samples: List<EyeSample> get() = taken.toList()
    val isDone: Boolean get() = taken.size >= wanted

    fun update(head: Rigid?, board: Rigid?, nanos: Long): Step {
        if (isDone) return Step.Done
        if (head == null) return reset(Step.NoHead)
        if (board == null) return reset(Step.NoBoard)
        val now = EyeSample(head, board)
        val before = still
        if (before == null || moved(before, now)) {
            still = now
            stillSince = nanos
            return Step.Moving
        }
        if (taken.any { !farEnough(it.headToWorld, head) }) return Step.SameAsBefore
        val held = nanos - stillSince
        if (held < HOLD_NANOS) return Step.Holding(held.toDouble() / HOLD_NANOS)
        taken += now
        still = null
        return Step.Taken(taken.size)
    }

    private fun reset(step: Step): Step {
        still = null
        return step
    }

    private fun moved(a: EyeSample, b: EyeSample) =
        a.headToWorld.distanceTo(b.headToWorld) > STILL_M || a.headToWorld.angleToDeg(b.headToWorld) > STILL_DEG ||
            a.boardToCamera.distanceTo(b.boardToCamera) > BOARD_STILL_M || a.boardToCamera.angleToDeg(b.boardToCamera) > BOARD_STILL_DEG

    private fun farEnough(a: Rigid, b: Rigid) = a.angleToDeg(b) >= NEW_VIEW_DEG || a.distanceTo(b) >= NEW_VIEW_M

    companion object {
        /** About 5 mm and 0.4 degrees off at this many views, in a simulation with the noise expected (20: 4 mm, 0.3 degrees). */
        const val WANTED = 16
        /** Fewer than this many views are not solved. */
        const val MIN_VIEWS = 8
        const val HOLD_NANOS = 700_000_000L
        /** While held still, the head moves less than this (a breathing head moves a millimetre or two). */
        const val STILL_M = 0.004
        const val STILL_DEG = 0.6
        /** ... and the board, as the camera sees it, less than this (its pose is noisier than the head's). */
        const val BOARD_STILL_M = 0.006
        const val BOARD_STILL_DEG = 1.0
        /** A new view's head is turned this much from every view before, or moved this far. */
        const val NEW_VIEW_DEG = 6.0
        const val NEW_VIEW_M = 0.08
    }
}

/** How well a camera-to-head transform explains the views: the board, which stood still, should land on one place in the world. */
class EyeFit(
    val cameraToHead: Rigid,
    val spreadMm: Double,
    val spreadDeg: Double,
    val views: Int,
    /** How much the head turned about its second most turned axis, see [secondTurnDeg]. */
    val secondTurnDeg: Double,
) {
    companion object {
        fun of(cameraToHead: Rigid, samples: List<EyeSample>): EyeFit {
            require(samples.isNotEmpty())
            val boards = samples.map { it.headToWorld * cameraToHead * it.boardToCamera }
            val mean = Rigid(Rigid.IDENTITY.rotation, DoubleArray(3) { i -> boards.sumOf { it.translation[i] } / boards.size })
            val spreadM = sqrt(boards.sumOf { b -> b.distanceTo(mean).let { it * it } } / boards.size)
            // Angles from the first board: small, so their root mean square is near enough the spread
            val angles = boards.map { it.angleToDeg(boards.first()) }
            val spreadDeg = sqrt(angles.sumOf { it * it } / boards.size)
            return EyeFit(cameraToHead, spreadM * 1000, spreadDeg, samples.size, secondTurnDeg(samples))
        }

        /**
         * The root mean square turn of the head, from the first view, about the axis it turned second
         * most about. The calibration needs turns about at least two axes: turned about one axis only
         * (shaking the head, say), the board can still land on one place while the camera's offset is
         * left undecided.
         */
        fun secondTurnDeg(samples: List<EyeSample>): Double {
            if (samples.size < 2) return 0.0
            val first = samples.first().headToWorld.inverse()
            val turns = samples.map { (first * it.headToWorld).rotationVectorDeg() }
            val m = DoubleArray(9) { k -> turns.sumOf { it[k / 3] * it[k % 3] } / turns.size }
            return sqrt(symmetricEigenvalues(m)[1].coerceAtLeast(0.0))
        }

        /** The eigenvalues of a symmetric 3 x 3 matrix (row by row), largest first. */
        fun symmetricEigenvalues(m: DoubleArray): DoubleArray {
            val p1 = m[1] * m[1] + m[2] * m[2] + m[5] * m[5]
            if (p1 < 1e-18) return doubleArrayOf(m[0], m[4], m[8]).sortedDescending().toDoubleArray()
            val q = (m[0] + m[4] + m[8]) / 3
            val p2 = (m[0] - q).let { it * it } + (m[4] - q).let { it * it } + (m[8] - q).let { it * it } + 2 * p1
            val p = sqrt(p2 / 6)
            val b = DoubleArray(9) { k -> (m[k] - if (k % 4 == 0) q else 0.0) / p }
            val det = b[0] * (b[4] * b[8] - b[5] * b[7]) - b[1] * (b[3] * b[8] - b[5] * b[6]) + b[2] * (b[3] * b[7] - b[4] * b[6])
            val phi = acos((det / 2).coerceIn(-1.0, 1.0)) / 3
            val largest = q + 2 * p * cos(phi)
            val smallest = q + 2 * p * cos(phi + 2 * Math.PI / 3)
            return doubleArrayOf(largest, 3 * q - largest - smallest, smallest)
        }

        /** Why a fit looks wrong, or null. The camera is a few centimetres from the head's centre, not tens. */
        fun problem(fit: EyeFit): String? = when {
            fit.cameraToHead.translation.any { !it.isFinite() } || fit.cameraToHead.rotation.any { !it.isFinite() } -> "値が数でない"
            fit.cameraToHead.distanceTo(Rigid.IDENTITY) > MAX_OFFSET_M -> "カメラが頭の中心から %.0f cm も離れている".format(fit.cameraToHead.distanceTo(Rigid.IDENTITY) * 100)
            fit.spreadMm > MAX_SPREAD_MM -> "ボードの位置のばらつき %.0f mm が大きすぎる".format(fit.spreadMm)
            fit.secondTurnDeg < MIN_SECOND_TURN_DEG ->
                "頭の回し方が 1 方向に偏っている（2 番目の向きの回転 %.1f°）。左右だけでなく、上下や首のかしげも入れる".format(fit.secondTurnDeg)
            else -> null
        }

        const val MAX_OFFSET_M = 0.15
        const val MAX_SPREAD_MM = 15.0
        const val GOOD_SPREAD_MM = 5.0
        const val MIN_SECOND_TURN_DEG = 5.0
    }
}

/** The hint for each view: turn and move the head in many ways, the board always in sight. */
object EyeHints {
    val ALL = listOf(
        "正面から", "少し左を向く", "少し右を向く", "少し上を向く", "少し下を向く",
        "首を右にかしげる", "首を左にかしげる", "半歩左へ動いてボードを見る", "半歩右へ動いてボードを見る",
        "少し近づく", "少し離れる", "左上から見下ろす", "右下から見上げる", "首を右にかしげて左を向く",
        "首を左にかしげて右を向く", "好きな向きで",
    )

    fun forView(index: Int) = ALL[index % ALL.size]
}

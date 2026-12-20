package jp.smdlab.auracalib

import jp.smdlab.auracalib.CalibrationTargets.BOARD_COLUMNS
import jp.smdlab.auracalib.CalibrationTargets.BOARD_ROWS
import jp.smdlab.auracalib.CalibrationTargets.SQUARE_MM
import kotlin.math.sqrt

/**
 * Where the board the camera sees is in the world, by the calibrations: the lens gives the board in the
 * camera, the eye calibration the camera on the head, the glasses' tracking the head in the world.
 * A panel drawn there lies on the real board when all three are right.
 */
object BoardInWorld {

    const val MM_PER_M = 1000.0
    val BOARD_WIDTH_M = BOARD_COLUMNS * SQUARE_MM / MM_PER_M
    val BOARD_HEIGHT_M = BOARD_ROWS * SQUARE_MM / MM_PER_M

    /**
     * A panel's axes (x right, y up, z toward the viewer, from its centre) on the board's (x along the
     * columns, y down the rows, z into the board, from its first corner): the panel faces out of the board.
     */
    private val PANEL_TO_BOARD = Rigid(
        doubleArrayOf(1.0, 0.0, 0.0, 0.0, -1.0, 0.0, 0.0, 0.0, -1.0),
        doubleArrayOf(BOARD_WIDTH_M / 2, BOARD_HEIGHT_M / 2, 0.0),
    )

    /** The board in the camera (mm, as the lens fit gives it) as a transform in metres. */
    fun boardToCamera(pose: BoardPose): Rigid = Rigid(pose.rotation.copyOf(), DoubleArray(3) { pose.translation[it] / MM_PER_M })

    /** The panel centred on the board and facing out of it, in the world. */
    fun panelToWorld(board: BoardPose, cameraToHead: Rigid, headToWorld: Rigid): Rigid =
        headToWorld * cameraToHead * boardToCamera(board) * PANEL_TO_BOARD

    /** A 4 x 4 row by row (as camera_to_head.json keeps it) as a transform; null when it is not one. */
    fun rigidOf(matrix: List<Double>): Rigid? {
        if (matrix.size != MATRIX_SIZE || matrix.any { !it.isFinite() }) return null
        val r = DoubleArray(9) { matrix[(it / 3) * 4 + it % 3] }
        val t = DoubleArray(3) { matrix[it * 4 + 3] }
        return Rigid(r, t).takeIf { isRotation(r) }
    }

    /** The rotation as a unit quaternion (x, y, z, w), as Jetpack XR's Pose takes it. */
    fun quaternion(r: DoubleArray): DoubleArray {
        val trace = r[0] + r[4] + r[8]
        val q = when {
            trace > 0 -> {
                val s = sqrt(trace + 1) * 2
                doubleArrayOf((r[7] - r[5]) / s, (r[2] - r[6]) / s, (r[3] - r[1]) / s, s / 4)
            }
            r[0] > r[4] && r[0] > r[8] -> {
                val s = sqrt(1 + r[0] - r[4] - r[8]) * 2
                doubleArrayOf(s / 4, (r[1] + r[3]) / s, (r[2] + r[6]) / s, (r[7] - r[5]) / s)
            }
            r[4] > r[8] -> {
                val s = sqrt(1 + r[4] - r[0] - r[8]) * 2
                doubleArrayOf((r[1] + r[3]) / s, s / 4, (r[5] + r[7]) / s, (r[2] - r[6]) / s)
            }
            else -> {
                val s = sqrt(1 + r[8] - r[0] - r[4]) * 2
                doubleArrayOf((r[2] + r[6]) / s, (r[5] + r[7]) / s, s / 4, (r[3] - r[1]) / s)
            }
        }
        val n = sqrt(q.sumOf { it * it })
        return DoubleArray(4) { q[it] / n }
    }

    /** Orthonormal (RᵀR = I) and turning, not mirroring (det = 1). */
    private fun isRotation(r: DoubleArray): Boolean {
        val det = r[0] * (r[4] * r[8] - r[5] * r[7]) - r[1] * (r[3] * r[8] - r[5] * r[6]) + r[2] * (r[3] * r[7] - r[4] * r[6])
        val orthonormal = (0 until 3).all { i ->
            (0 until 3).all { j ->
                val dot = (0 until 3).sumOf { k -> r[k * 3 + i] * r[k * 3 + j] }
                kotlin.math.abs(dot - if (i == j) 1.0 else 0.0) < ROTATION_TOLERANCE
            }
        }
        return orthonormal && kotlin.math.abs(det - 1) < ROTATION_TOLERANCE
    }

    private const val MATRIX_SIZE = 16
    private const val ROTATION_TOLERANCE = 0.01
}

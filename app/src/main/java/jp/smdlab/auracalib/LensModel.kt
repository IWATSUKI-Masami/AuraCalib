package jp.smdlab.auracalib

import jp.smdlab.auracalib.CalibrationTargets.BOARD_COLUMNS
import jp.smdlab.auracalib.CalibrationTargets.BOARD_ROWS
import jp.smdlab.auracalib.CalibrationTargets.Point
import jp.smdlab.auracalib.CalibrationTargets.SQUARE_MM
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * A camera lens as calibrated: pinhole [fx], [fy], [cx], [cy] in pixels of [width] x [height] frames,
 * and OpenCV's distortion k1, k2, p1, p2, k3 (the same model as cv2.projectPoints).
 */
class CameraLens(
    val width: Int,
    val height: Int,
    val fx: Double,
    val fy: Double,
    val cx: Double,
    val cy: Double,
    distortion: DoubleArray,
) {
    val distortion: DoubleArray = distortion.copyOf(DISTORTION_TERMS)

    /** The same lens with no distortion: what an image corrected with this lens follows. */
    fun withoutDistortion() = CameraLens(width, height, fx, fy, cx, cy, DoubleArray(DISTORTION_TERMS))

    /** Where a point in front of the camera (mm, camera axes: x right, y down, z ahead) lands in the image. */
    fun project(x: Double, y: Double, z: Double): Point? {
        if (z <= 0) return null
        val k1 = distortion[0]
        val k2 = distortion[1]
        val p1 = distortion[2]
        val p2 = distortion[3]
        val k3 = distortion[4]
        val a = x / z
        val b = y / z
        val r2 = a * a + b * b
        val radial = 1 + r2 * (k1 + r2 * (k2 + r2 * k3))
        val xd = a * radial + 2 * p1 * a * b + p2 * (r2 + 2 * a * a)
        val yd = b * radial + p1 * (r2 + 2 * b * b) + 2 * p2 * a * b
        return Point(fx * xd + cx, fy * yd + cy)
    }

    companion object {
        const val DISTORTION_TERMS = 5
    }
}

/** Where the board is: board mm (z = 0 on the board) to camera mm is [rotation] (3 x 3, row by row) then + [translation]. */
class BoardPose(val rotation: DoubleArray, val translation: DoubleArray) {
    init {
        require(rotation.size == 9 && translation.size == 3)
    }

    fun toCamera(p: Point): DoubleArray = DoubleArray(3) { i ->
        rotation[i * 3] * p.x + rotation[i * 3 + 1] * p.y + translation[i]
    }

    /** From the camera to the middle of the board. */
    val distanceMm: Double
        get() = toCamera(BOARD_CENTRE).let { (x, y, z) -> sqrt(x * x + y * y + z * z) }

    /** Between the board's face and a board facing the camera straight on. */
    val tiltDeg: Double
        get() = Math.toDegrees(acos(abs(rotation[8]).coerceAtMost(1.0)))

    private companion object {
        val BOARD_CENTRE = Point(BOARD_COLUMNS * SQUARE_MM / 2, BOARD_ROWS * SQUARE_MM / 2)
    }
}

/** The pure part of the check that a calibration fits what the camera sees. */
object BoardCheck {
    /** Pieces each of the board's lines is drawn in, so that the lens's distortion bends them as it does in the image. */
    const val SAMPLES = 12

    /** The board's lines in the image: its four sides (drawn thicker) and the lines between its squares. */
    class Grid(val outline: List<Pair<Point, Point>>, val inner: List<Pair<Point, Point>>)

    /**
     * The board's squares as seen through [lens] at [pose]. A piece that falls behind the camera or
     * far off the frame is left out.
     */
    fun gridLines(lens: CameraLens, pose: BoardPose): Grid {
        val w = BOARD_COLUMNS * SQUARE_MM
        val h = BOARD_ROWS * SQUARE_MM
        val outline = listOf(
            Point(0.0, 0.0) to Point(w, 0.0), Point(w, 0.0) to Point(w, h),
            Point(w, h) to Point(0.0, h), Point(0.0, h) to Point(0.0, 0.0),
        )
        val inner = (1 until BOARD_COLUMNS).map { c -> Point(c * SQUARE_MM, 0.0) to Point(c * SQUARE_MM, h) } +
            (1 until BOARD_ROWS).map { r -> Point(0.0, r * SQUARE_MM) to Point(w, r * SQUARE_MM) }
        return Grid(lens.pieces(pose, outline), lens.pieces(pose, inner))
    }

    private fun CameraLens.pieces(pose: BoardPose, lines: List<Pair<Point, Point>>): List<Pair<Point, Point>> {
        val segments = ArrayList<Pair<Point, Point>>()
        for ((a, b) in lines) {
            val points = (0..SAMPLES).map { i ->
                val t = i.toDouble() / SAMPLES
                projectBoard(pose, Point(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
            }
            for (i in 0 until SAMPLES) {
                val p = points[i] ?: continue
                val q = points[i + 1] ?: continue
                if (isNear(p) && isNear(q)) segments += p to q
            }
        }
        return segments
    }

    /** Root mean square, in pixels, of how far the corners seen lie from where [lens] at [pose] puts them. */
    fun rmsPx(lens: CameraLens, pose: BoardPose, boardMm: List<Point>, imagePx: List<Point>): Double {
        require(boardMm.size == imagePx.size && boardMm.isNotEmpty())
        var sum = 0.0
        for (i in boardMm.indices) {
            val p = lens.projectBoard(pose, boardMm[i]) ?: return Double.POSITIVE_INFINITY
            val dx = p.x - imagePx[i].x
            val dy = p.y - imagePx[i].y
            sum += dx * dx + dy * dy
        }
        return sqrt(sum / boardMm.size)
    }

    /** Straight lines across the frame at a quarter, half and three quarters, to hold edges in the image against. */
    fun straightGuides(width: Int, height: Int): List<Pair<Point, Point>> {
        val w = width.toDouble()
        val h = height.toDouble()
        return listOf(0.25, 0.5, 0.75).flatMap { f ->
            listOf(Point(0.0, h * f) to Point(w, h * f), Point(w * f, 0.0) to Point(w * f, h))
        }
    }

    private fun CameraLens.projectBoard(pose: BoardPose, p: Point): Point? =
        pose.toCamera(p).let { (x, y, z) -> project(x, y, z) }

    /** Within the frame or a frame's size around it (the distortion polynomial runs wild further out). */
    private fun CameraLens.isNear(p: Point) =
        p.x in -width.toDouble()..2.0 * width && p.y in -height.toDouble()..2.0 * height
}

package jp.smdlab.auracalib

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Where to hold the lens board, one place after another, so the views cover the whole frame
 * and many tilts (what calibration needs; the edges of the frame matter most, as the lens bends
 * them). Each target is drawn as a wireframe of the board over the camera image.
 */
object CalibrationTargets {

    /** TekkyuAR's ChArUco board: 7 x 5 squares of 33 mm. */
    const val BOARD_COLUMNS = 7
    const val BOARD_ROWS = 5
    const val SQUARE_MM = 33.0

    /**
     * One place for the board: its centre at ([x], [y]) of the frame (0..1), turned [turnDeg]
     * about the vertical (positive: its right edge away) and [tipDeg] about the horizontal
     * (positive: its top edge away), [distanceMm] from the camera.
     */
    data class Target(
        val label: String,
        val x: Double,
        val y: Double,
        val turnDeg: Double,
        val tipDeg: Double,
        val distanceMm: Double,
    )

    data class Lens(val fx: Double, val fy: Double, val cx: Double, val cy: Double) {
        companion object {
            /** A guess until the camera tells or the board is measured: about 76 degrees across. */
            fun guess(width: Int, height: Int): Lens {
                val f = width / 2.0 / tan(Math.toRadians(GUESS_FOV_DEG / 2))
                return Lens(f, f, width / 2.0, height / 2.0)
            }

            private const val GUESS_FOV_DEG = 76.0
        }
    }

    data class Point(val x: Double, val y: Double)

    val ALL: List<Target> = listOf(
        Target("中央・正面", 0.5, 0.5, 0.0, 0.0, 520.0),
        Target("中央・右端を奥へ", 0.5, 0.5, 35.0, 0.0, 520.0),
        Target("中央・左端を奥へ", 0.5, 0.5, -35.0, 0.0, 520.0),
        Target("中央・上端を奥へ", 0.5, 0.5, 0.0, 35.0, 520.0),
        Target("中央・下端を奥へ", 0.5, 0.5, 0.0, -35.0, 520.0),
        Target("左上", 0.25, 0.27, -20.0, 20.0, 620.0),
        Target("右上", 0.75, 0.27, 20.0, 20.0, 620.0),
        Target("右下", 0.75, 0.73, 20.0, -20.0, 620.0),
        Target("左下", 0.25, 0.73, -20.0, -20.0, 620.0),
        Target("上の縁", 0.5, 0.24, 0.0, 15.0, 650.0),
        Target("右の縁", 0.8, 0.5, 15.0, 0.0, 600.0),
        Target("下の縁", 0.5, 0.76, 0.0, -15.0, 650.0),
        Target("左の縁", 0.2, 0.5, -15.0, 0.0, 600.0),
        Target("中央・遠く", 0.5, 0.5, 10.0, 10.0, 850.0),
        Target("中央・近く", 0.5, 0.5, -10.0, 10.0, 400.0),
    )

    /** The board's grid lines (the outline first) as segments in pixels of a [width] x [height] frame. */
    fun wireframe(target: Target, lens: Lens, width: Int, height: Int): List<Pair<Point, Point>> {
        val project = projector(target, lens, width, height)
        val w = BOARD_COLUMNS * SQUARE_MM
        val h = BOARD_ROWS * SQUARE_MM
        val outline = listOf(0.0 to 0.0, w to 0.0, w to h, 0.0 to h).map { project(it.first, it.second) }
        val segments = outline.indices.map { outline[it] to outline[(it + 1) % 4] }.toMutableList()
        for (c in 1 until BOARD_COLUMNS) segments += project(c * SQUARE_MM, 0.0) to project(c * SQUARE_MM, h)
        for (r in 1 until BOARD_ROWS) segments += project(0.0, r * SQUARE_MM) to project(w, r * SQUARE_MM)
        return segments
    }

    /** Board millimetres (x right, y down from its top-left) to frame pixels. */
    private fun projector(target: Target, lens: Lens, width: Int, height: Int): (Double, Double) -> Point {
        val scale = width / (2 * lens.cx) // the lens may be for another size of the same frame
        val fx = lens.fx * scale
        val fy = lens.fy * scale
        val cx = lens.cx * scale
        val cy = lens.cy * scale
        val z0 = target.distanceMm
        val x0 = (target.x * width - cx) / fx * z0
        val y0 = (target.y * height - cy) / fy * z0
        val turn = Math.toRadians(target.turnDeg)
        val tip = Math.toRadians(target.tipDeg)
        val halfW = BOARD_COLUMNS * SQUARE_MM / 2
        val halfH = BOARD_ROWS * SQUARE_MM / 2
        return { bx, by ->
            // camera: x right, y down, z ahead. Turn about y, then tip about x.
            val px = bx - halfW
            val py = by - halfH
            val x1 = px * cos(turn)
            val z1 = px * sin(turn)
            val y = y0 + py * cos(tip) + z1 * sin(tip)
            val z = z0 - py * sin(tip) + z1 * cos(tip)
            val x = x0 + x1
            Point(fx * x / z + cx, fy * y / z + cy)
        }
    }
}

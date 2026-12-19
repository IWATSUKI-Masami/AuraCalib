package jp.smdlab.auracalib

import jp.smdlab.auracalib.CalibrationTargets.BOARD_COLUMNS
import jp.smdlab.auracalib.CalibrationTargets.BOARD_ROWS
import jp.smdlab.auracalib.CalibrationTargets.Point
import jp.smdlab.auracalib.CalibrationTargets.SQUARE_MM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class LensModelTest {
    private val lens = CameraLens(1280, 720, 820.0, 818.0, 642.0, 355.0, doubleArrayOf(0.12, -0.31, 0.002, -0.0015, 0.18))
    private val boardMiddle = Point(BOARD_COLUMNS * SQUARE_MM / 2, BOARD_ROWS * SQUARE_MM / 2)

    /** The board facing the camera, its middle [distance] mm ahead, turned [turnDeg] about its vertical line. */
    private fun facing(distance: Double, turnDeg: Double = 0.0): BoardPose {
        val a = Math.toRadians(turnDeg)
        val r = doubleArrayOf(cos(a), 0.0, sin(a), 0.0, 1.0, 0.0, -sin(a), 0.0, cos(a))
        // Middle of the board at (0, 0, distance)
        val t = doubleArrayOf(
            -(r[0] * boardMiddle.x + r[1] * boardMiddle.y),
            -(r[3] * boardMiddle.x + r[4] * boardMiddle.y),
            distance - (r[6] * boardMiddle.x + r[7] * boardMiddle.y),
        )
        return BoardPose(r, t)
    }

    @Test
    fun `projects as OpenCV's projectPoints does`() {
        // cv2.projectPoints with the same lens (PC, OpenCV 4)
        val a = lens.project(150.0, -90.0, 600.0)!!
        val b = lens.project(-260.0, 140.0, 520.0)!!
        assertEquals(848.27321246, a.x, 1e-6)
        assertEquals(231.61441876, a.y, 1e-6)
        assertEquals(225.4234541, b.x, 1e-6)
        assertEquals(579.07787144, b.y, 1e-6)
    }

    @Test
    fun `without distortion it is a pinhole and nothing behind the camera shows`() {
        val p = lens.withoutDistortion().project(100.0, 50.0, 500.0)!!
        assertEquals(642.0 + 820.0 * 0.2, p.x, 1e-9)
        assertEquals(355.0 + 818.0 * 0.1, p.y, 1e-9)
        assertNull(lens.project(0.0, 0.0, -1.0))
    }

    @Test
    fun `distance and tilt of the board`() {
        assertEquals(500.0, facing(500.0).distanceMm, 1e-9)
        assertEquals(0.0, facing(500.0).tiltDeg, 1e-9)
        assertEquals(30.0, facing(600.0, 30.0).tiltDeg, 1e-9)
        assertEquals(600.0, facing(600.0, 30.0).distanceMm, 1e-9)
    }

    @Test
    fun `corners where the lens puts them are off by nothing, and by the shift when shifted`() {
        val pose = facing(550.0, 20.0)
        val board = (0 until 24).map { Point((it % 6 + 1) * SQUARE_MM, (it / 6 + 1) * SQUARE_MM) }
        val seen = board.map { p -> pose.toCamera(p).let { (x, y, z) -> lens.project(x, y, z)!! } }
        assertEquals(0.0, BoardCheck.rmsPx(lens, pose, board, seen), 1e-9)
        val shifted = seen.map { Point(it.x + 1.5, it.y) }
        assertEquals(1.5, BoardCheck.rmsPx(lens, pose, board, shifted), 1e-9)
    }

    @Test
    fun `grid has the outline first and every line in pieces`() {
        val pose = facing(500.0)
        val grid = BoardCheck.gridLines(lens, pose)
        // 4 sides; 6 inner columns and 4 inner rows; each in SAMPLES pieces
        assertEquals(4 * BoardCheck.SAMPLES, grid.outline.size)
        assertEquals(((BOARD_COLUMNS - 1) + (BOARD_ROWS - 1)) * BoardCheck.SAMPLES, grid.inner.size)
        val topLeft = pose.toCamera(Point(0.0, 0.0)).let { (x, y, z) -> lens.project(x, y, z)!! }
        assertEquals(topLeft.x, grid.outline.first().first.x, 1e-9)
        assertEquals(topLeft.y, grid.outline.first().first.y, 1e-9)
    }

    @Test
    fun `a board behind the camera draws nothing`() {
        val grid = BoardCheck.gridLines(lens, facing(-500.0))
        assertTrue(grid.outline.isEmpty() && grid.inner.isEmpty())
    }

    @Test
    fun `straight guides cross the frame`() {
        val guides = BoardCheck.straightGuides(1280, 720)
        assertEquals(6, guides.size)
        assertTrue(guides.all { (a, b) -> (a.x == 0.0 && b.x == 1280.0) || (a.y == 0.0 && b.y == 720.0) })
    }
}

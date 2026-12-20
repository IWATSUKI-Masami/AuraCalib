package jp.smdlab.auracalib

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class BoardInWorldTest {

    private val eps = 1e-9

    @Test
    fun `a board straight ahead puts the panel on its centre, facing the camera`() {
        val board = BoardPose(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), doubleArrayOf(0.0, 0.0, 500.0))
        val panel = BoardInWorld.panelToWorld(board, Rigid.IDENTITY, Rigid.IDENTITY)
        assertArrayEquals(doubleArrayOf(BoardInWorld.BOARD_WIDTH_M / 2, BoardInWorld.BOARD_HEIGHT_M / 2, 0.5), panel.translation, eps)
        // The panel's z (toward its viewer) points back at the camera, its y up the board (against the rows)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, -1.0), panel.apply(doubleArrayOf(0.0, 0.0, 1.0)).minus(panel.translation), eps)
        assertArrayEquals(doubleArrayOf(0.0, -1.0, 0.0), panel.apply(doubleArrayOf(0.0, 1.0, 0.0)).minus(panel.translation), eps)
    }

    @Test
    fun `the head and the camera on it carry the panel along`() {
        val board = BoardPose(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), doubleArrayOf(0.0, 0.0, 500.0))
        val cameraToHead = Rigid(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), doubleArrayOf(0.01, 0.02, 0.03))
        val headToWorld = Rigid(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), doubleArrayOf(1.0, 2.0, 3.0))
        val panel = BoardInWorld.panelToWorld(board, cameraToHead, headToWorld)
        assertArrayEquals(doubleArrayOf(1.01 + BoardInWorld.BOARD_WIDTH_M / 2, 2.02 + BoardInWorld.BOARD_HEIGHT_M / 2, 3.53), panel.translation, eps)
    }

    @Test
    fun `the quaternion gives back the rotation`() {
        val angles = listOf(0.0, 0.3, 1.5, 2.9, 3.14)
        for (a in angles) for (axis in listOf(doubleArrayOf(0.0, 0.0, 1.0), doubleArrayOf(0.6, 0.0, 0.8), doubleArrayOf(1.0, 0.0, 0.0))) {
            val q = doubleArrayOf(axis[0] * sin(a / 2), axis[1] * sin(a / 2), axis[2] * sin(a / 2), cos(a / 2))
            val r = Rigid.fromQuaternion(q[0], q[1], q[2], q[3], DoubleArray(3))
            val back = BoardInWorld.quaternion(r.rotation)
            val again = Rigid.fromQuaternion(back[0], back[1], back[2], back[3], DoubleArray(3))
            assertArrayEquals(r.rotation, again.rotation, 1e-9)
            assertEquals(1.0, back.sumOf { it * it }, 1e-12)
        }
    }

    @Test
    fun `a saved 4 x 4 reads as a transform, and a broken one does not`() {
        val m = listOf(0.0, -1.0, 0.0, 0.1, 1.0, 0.0, 0.0, 0.2, 0.0, 0.0, 1.0, 0.3, 0.0, 0.0, 0.0, 1.0)
        val rigid = BoardInWorld.rigidOf(m)
        assertArrayEquals(doubleArrayOf(0.1, 0.2, 0.3), rigid?.translation, eps)
        assertArrayEquals(doubleArrayOf(0.0, -1.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0), rigid?.rotation, eps)
        assertNull(BoardInWorld.rigidOf(m.take(12)))
        assertNull(BoardInWorld.rigidOf(m.map { it * 2 }))
        assertNull(BoardInWorld.rigidOf(m.map { Double.NaN }))
        // A shear with det 1 is not a rotation
        assertNull(BoardInWorld.rigidOf(listOf(1.0, 0.5, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)))
    }

    private fun DoubleArray.minus(o: DoubleArray) = DoubleArray(size) { this[it] - o[it] }
}

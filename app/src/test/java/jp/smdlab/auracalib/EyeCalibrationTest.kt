package jp.smdlab.auracalib

import jp.smdlab.auracalib.EyeSampler.Step
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class EyeCalibrationTest {
    /** A rotation of [deg] about [axis], then a move by [t]. */
    private fun rigid(axis: DoubleArray, deg: Double, t: DoubleArray): Rigid {
        val n = sqrt(axis.sumOf { it * it })
        val h = Math.toRadians(deg) / 2
        return Rigid.fromQuaternion(axis[0] / n * sin(h), axis[1] / n * sin(h), axis[2] / n * sin(h), cos(h), t)
    }

    private val cameraToHead = rigid(doubleArrayOf(1.0, 0.2, 0.0), 172.0, doubleArrayOf(0.03, 0.01, -0.02))
    private val boardToWorld = rigid(doubleArrayOf(0.0, 1.0, 0.0), 180.0, doubleArrayOf(0.0, 1.4, -0.6))

    /** A view from [head], of the board that stands at [boardToWorld], through [cameraToHead]. */
    private fun view(head: Rigid) = EyeSample(head, cameraToHead.inverse() * head.inverse() * boardToWorld)

    private fun heads(n: Int) = (0 until n).map { i ->
        rigid(doubleArrayOf(sin(i * 1.3), cos(i * 0.7), 0.4 * sin(i * 2.1)), 4.0 + 3.0 * i, doubleArrayOf(0.02 * i, 1.4 + 0.01 * i, 0.03 * sin(i.toDouble())))
    }

    @Test
    fun `quaternion turns as Jetpack XR's Pose does`() {
        // A quarter turn about z takes x to y
        val q = rigid(doubleArrayOf(0.0, 0.0, 1.0), 90.0, DoubleArray(3))
        val p = q.apply(doubleArrayOf(1.0, 0.0, 0.0))
        assertArrayEquals(doubleArrayOf(0.0, 1.0, 0.0), p, 1e-12)
    }

    @Test
    fun `inverse undoes and composition chains`() {
        val a = rigid(doubleArrayOf(1.0, 2.0, 3.0), 40.0, doubleArrayOf(0.1, -0.2, 0.3))
        val b = rigid(doubleArrayOf(-1.0, 0.5, 0.0), 75.0, doubleArrayOf(-0.4, 0.0, 0.2))
        val p = doubleArrayOf(0.3, 0.7, -0.5)
        assertArrayEquals(p, a.inverse().apply(a.apply(p)), 1e-12)
        assertArrayEquals(a.apply(b.apply(p)), (a * b).apply(p), 1e-12)
        assertEquals(40.0, Rigid.IDENTITY.angleToDeg(a), 1e-9)
    }

    @Test
    fun `the right transform puts the board on one place, a wrong one spreads it`() {
        val samples = heads(10).map(::view)
        val right = EyeFit.of(cameraToHead, samples)
        assertEquals(0.0, right.spreadMm, 1e-6)
        assertEquals(0.0, right.spreadDeg, 1e-4)
        assertNull(EyeFit.problem(right))
        val wrong = EyeFit.of(rigid(doubleArrayOf(1.0, 0.2, 0.0), 168.0, doubleArrayOf(0.03, 0.01, -0.02)), samples)
        assertTrue(wrong.spreadMm > 5 && wrong.spreadDeg > 1)
    }

    @Test
    fun `a camera far from the head is not used`() {
        val far = rigid(doubleArrayOf(1.0, 0.0, 0.0), 180.0, doubleArrayOf(0.3, 0.0, 0.0))
        assertNotNull(EyeFit.problem(EyeFit(far, 1.0, 0.1, 16, 10.0)))
    }

    @Test
    fun `a view is taken after holding still, then the same view is refused`() {
        val sampler = EyeSampler(wanted = 3)
        val head = heads(1).first()
        val board = view(head).boardToCamera
        assertEquals(Step.NoHead, sampler.update(null, board, 0))
        assertEquals(Step.NoBoard, sampler.update(head, null, 0))
        assertEquals(Step.Moving, sampler.update(head, board, 0))
        assertTrue(sampler.update(head, board, 300_000_000) is Step.Holding)
        assertEquals(Step.Taken(1), sampler.update(head, board, 800_000_000))
        assertEquals(Step.Moving, sampler.update(head, board, 900_000_000))
        assertEquals(Step.SameAsBefore, sampler.update(head, board, 950_000_000))
    }

    @Test
    fun `moving the head restarts the hold, and a turned head gives a new view`() {
        val sampler = EyeSampler(wanted = 2)
        val a = rigid(doubleArrayOf(0.0, 1.0, 0.0), 0.0, doubleArrayOf(0.0, 1.4, 0.0))
        val b = rigid(doubleArrayOf(0.0, 1.0, 0.0), 10.0, doubleArrayOf(0.0, 1.4, 0.0))
        sampler.update(a, view(a).boardToCamera, 0)
        assertEquals(Step.Taken(1), sampler.update(a, view(a).boardToCamera, 800_000_000))
        // b is turned 10 degrees from a
        assertEquals(Step.Moving, sampler.update(b, view(b).boardToCamera, 900_000_000))
        assertTrue(sampler.update(b, view(b).boardToCamera, 1_000_000_000) is Step.Holding)
        assertEquals(Step.Taken(2), sampler.update(b, view(b).boardToCamera, 1_700_000_000))
        assertEquals(Step.Done, sampler.update(b, view(b).boardToCamera, 1_800_000_000))
        assertEquals(2, sampler.samples.size)
    }

    @Test
    fun `turning about one axis only is refused, about two is accepted`() {
        val shaking = (0 until 10).map { i -> view(rigid(doubleArrayOf(0.0, 1.0, 0.0), -20.0 + 4.0 * i, doubleArrayOf(0.0, 1.4, 0.0))) }
        val one = EyeFit.of(cameraToHead, shaking)
        assertEquals(0.0, one.secondTurnDeg, 1e-6)
        assertNotNull(EyeFit.problem(one))
        val two = EyeFit.of(cameraToHead, heads(10).map(::view))
        assertTrue(two.secondTurnDeg > EyeFit.MIN_SECOND_TURN_DEG)
        assertNull(EyeFit.problem(two))
    }

    @Test
    fun `eigenvalues of a symmetric matrix, largest first`() {
        // diag(4, 1, 9) turned about z by 30 degrees keeps its eigenvalues
        val c = cos(Math.toRadians(30.0))
        val s = sin(Math.toRadians(30.0))
        val m = doubleArrayOf(4 * c * c + s * s, (4 - 1) * c * s, 0.0, (4 - 1) * c * s, 4 * s * s + c * c, 0.0, 0.0, 0.0, 9.0)
        assertArrayEquals(doubleArrayOf(9.0, 4.0, 1.0), EyeFit.symmetricEigenvalues(m), 1e-9)
        assertArrayEquals(doubleArrayOf(3.0, 2.0, 1.0), EyeFit.symmetricEigenvalues(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 3.0, 0.0, 0.0, 0.0, 2.0)), 1e-12)
    }

    @Test
    fun `rotation vector gives the axis times the angle`() {
        val v = rigid(doubleArrayOf(0.0, 0.0, 2.0), 30.0, DoubleArray(3)).rotationVectorDeg()
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 30.0), v, 1e-9)
    }

    @Test
    fun `transform as 4 x 4 rows`() {
        val m = rigid(doubleArrayOf(0.0, 0.0, 1.0), 90.0, doubleArrayOf(1.0, 2.0, 3.0)).matrix4()
        assertEquals(16, m.size)
        assertEquals(listOf(1.0, 2.0, 3.0), listOf(m[3], m[7], m[11]))
        assertEquals(listOf(0.0, 0.0, 0.0, 1.0), m.subList(12, 16))
    }
}

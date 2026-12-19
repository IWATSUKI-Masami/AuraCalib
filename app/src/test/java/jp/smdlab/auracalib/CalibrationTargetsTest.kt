package jp.smdlab.auracalib

import jp.smdlab.auracalib.CalibrationTargets.Lens
import jp.smdlab.auracalib.CalibrationTargets.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class CalibrationTargetsTest {

    private val width = 1280
    private val height = 720
    private val lens = Lens.guess(width, height)

    private fun outline(t: Target) = CalibrationTargets.wireframe(t, lens, width, height).take(4).map { it.first }

    @Test
    fun `every target fits in the frame with a margin`() {
        for (t in CalibrationTargets.ALL) {
            for (p in outline(t)) {
                assertTrue("${t.label}: $p", p.x in MARGIN..(width - MARGIN) && p.y in MARGIN..(height - MARGIN))
            }
        }
    }

    @Test
    fun `the board's centre lands where the target says`() {
        for (t in CalibrationTargets.ALL) {
            val c = outline(t)
            // the diagonals of a projected rectangle cross at the projected centre
            val centre = crossing(c[0], c[2], c[1], c[3])
            assertEquals(t.label, t.x * width, centre.x, 0.5)
            assertEquals(t.label, t.y * height, centre.y, 0.5)
        }
    }

    @Test
    fun `turning the right edge away makes it shorter, tipping the top away makes it narrower`() {
        val turned = outline(Target("t", 0.5, 0.5, 35.0, 0.0, 520.0))
        assertTrue(length(turned[1], turned[2]) < length(turned[3], turned[0]))
        val tipped = outline(Target("t", 0.5, 0.5, 0.0, 35.0, 520.0))
        assertTrue(length(tipped[0], tipped[1]) < length(tipped[2], tipped[3]))
    }

    @Test
    fun `the targets cover all nine parts of the frame`() {
        val parts = CalibrationTargets.ALL.flatMap { t -> outline(t).map { (3 * it.x / width).toInt() to (3 * it.y / height).toInt() } }.toSet()
        assertEquals(9, parts.size)
    }

    @Test
    fun `a lens for a bigger frame of the same shape draws the same`() {
        val big = Lens(lens.fx * 1.5, lens.fy * 1.5, lens.cx * 1.5, lens.cy * 1.5)
        val t = CalibrationTargets.ALL[5]
        val a = CalibrationTargets.wireframe(t, lens, width, height)
        val b = CalibrationTargets.wireframe(t, big, width, height)
        for (i in a.indices) assertEquals(0.0, length(a[i].first, b[i].first), 1e-6)
    }

    private fun length(a: CalibrationTargets.Point, b: CalibrationTargets.Point) = hypot(a.x - b.x, a.y - b.y)

    private fun crossing(
        a: CalibrationTargets.Point, b: CalibrationTargets.Point,
        c: CalibrationTargets.Point, d: CalibrationTargets.Point,
    ): CalibrationTargets.Point {
        val den = (a.x - b.x) * (c.y - d.y) - (a.y - b.y) * (c.x - d.x)
        val s = a.x * b.y - a.y * b.x
        val u = c.x * d.y - c.y * d.x
        return CalibrationTargets.Point((s * (c.x - d.x) - (a.x - b.x) * u) / den, (s * (c.y - d.y) - (a.y - b.y) * u) / den)
    }

    private companion object {
        const val MARGIN = 6.0
    }
}

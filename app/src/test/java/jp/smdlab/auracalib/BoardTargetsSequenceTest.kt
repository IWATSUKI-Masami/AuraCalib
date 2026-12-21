package jp.smdlab.auracalib

import jp.smdlab.auracalib.CalibrationTargets.Lens
import jp.smdlab.auracalib.CalibrationTargets.Point
import jp.smdlab.auracalib.CalibrationTargets.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.hypot

class BoardTargetsSequenceTest {
    private val lens = Lens.guess(1280, 720)
    private val diagonal = hypot(1280.0, 720.0)

    private fun outline(t: Target) = CalibrationTargets.wireframe(t, lens, 1280, 720).take(4).map { it.first }

    @Test
    fun `each board target can be taken after the one before it`() {
        val targets = CalibrationTargets.BOARD.targets
        for (i in 1 until targets.size) {
            val goal = outline(targets[i])
            assertNull(targets[i].label, GuideSession.miss(goal, goal, diagonal, outline(targets[i - 1])))
        }
    }

    @Test
    fun `a board view hardly moved from the last one taken is still not taken again`() {
        val goal = outline(CalibrationTargets.BOARD.targets[0])
        val nudged = goal.map { Point(it.x + 20.0, it.y) }
        assertEquals(GuideSession.Miss.SAME_AS_LAST, GuideSession.miss(goal, goal, diagonal, nudged))
    }
}

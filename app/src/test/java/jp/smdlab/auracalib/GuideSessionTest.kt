package jp.smdlab.auracalib

import jp.smdlab.auracalib.CalibrationTargets.Point
import jp.smdlab.auracalib.GuideSession.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideSessionTest {

    private val goal = listOf(Point(100.0, 100.0), Point(500.0, 100.0), Point(500.0, 400.0), Point(100.0, 400.0))
    private val diagonal = 1469.0
    private val frame = 33_000_000L

    private fun moved(dx: Double) = goal.map { Point(it.x + dx, it.y) }

    @Test
    fun `a board held still on the target is taken after the hold`() {
        val s = GuideSession(2)
        var t = 0L
        var step: Step = s.update(goal, goal, diagonal, t)
        while (step !is Step.Taken) {
            t += frame
            step = s.update(goal, goal, diagonal, t)
            assertTrue(t < 2_000_000_000L)
        }
        assertEquals(0, step.index)
        assertEquals(1, s.index)
        assertTrue(t >= GuideSession.HOLD_NANOS)
    }

    @Test
    fun `a board off the target is not taken`() {
        val s = GuideSession(1)
        repeat(100) { s.update(moved(300.0), goal, diagonal, it * frame) }
        assertEquals(0, s.index)
        assertEquals(Step.Off(GuideSession.Miss.PLACE), s.update(moved(300.0), goal, diagonal, 101 * frame))
    }

    @Test
    fun `a board facing the camera does not pass for the tilted targets in the same place`() {
        // the real wireframes of the first targets, drawn with the guessed lens
        val lens = CalibrationTargets.Lens.guess(1280, 720)
        fun outline(i: Int) = CalibrationTargets.wireframe(CalibrationTargets.ALL[i], lens, 1280, 720).take(4).map { it.first }
        val facing = outline(0)
        for (i in 1..4) assertEquals(CalibrationTargets.ALL[i].label, GuideSession.Miss.TILT, GuideSession.miss(facing, outline(i), diagonal, null))
        assertEquals(GuideSession.Miss.TOO_NEAR, GuideSession.miss(facing, outline(13), diagonal, null))
        assertEquals(GuideSession.Miss.TOO_FAR, GuideSession.miss(facing, outline(14), diagonal, null))
        assertEquals(null, GuideSession.miss(facing, facing, diagonal, null))
    }

    @Test
    fun `the same view as the last one taken is not taken again`() {
        assertEquals(GuideSession.Miss.SAME_AS_LAST, GuideSession.miss(goal, goal, diagonal, moved(20.0)))
        assertEquals(null, GuideSession.miss(goal, goal, diagonal, moved(200.0)))
    }

    @Test
    fun `moving restarts the hold`() {
        val s = GuideSession(1)
        var t = 0L
        repeat(15) { s.update(goal, goal, diagonal, t); t += frame }
        assertTrue(s.update(moved(30.0), goal, diagonal, t) is Step.Holding)
        t += frame
        val step = s.update(moved(30.0), goal, diagonal, t) as Step.Holding
        assertEquals(0.0, step.progress, 1e-9)
    }

    @Test
    fun `losing the board restarts the hold`() {
        val s = GuideSession(1)
        var t = 0L
        repeat(15) { s.update(goal, goal, diagonal, t); t += frame }
        assertTrue(s.update(null, goal, diagonal, t) is Step.NoBoard)
        assertTrue(s.update(goal, goal, diagonal, t + frame) is Step.Holding)
        assertEquals(0, s.index)
    }

    @Test
    fun `an upside-down board still matches`() {
        val upsideDown = listOf(goal[2], goal[3], goal[0], goal[1])
        assertEquals(0.0, GuideSession.offBy(upsideDown, goal), 1e-9)
    }

    @Test
    fun `skipping moves on, and the end is done`() {
        val s = GuideSession(2)
        s.skip()
        s.skip()
        assertTrue(s.isDone)
        assertTrue(s.update(goal, goal, diagonal, 0) is Step.Done)
    }
}

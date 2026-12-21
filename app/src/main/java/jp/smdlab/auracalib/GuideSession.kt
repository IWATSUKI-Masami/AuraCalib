package jp.smdlab.auracalib

import jp.smdlab.auracalib.CalibrationTargets.Point
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln

/**
 * Walks through the targets: a view is taken when the board seen lies on the target's wireframe
 * (place, tilt and size) and stays still for [HOLD_NANOS]. Pure logic, tested without a camera.
 *
 * Place alone is not enough: the first five targets share the middle of the frame and differ only
 * in tilt, and a calibration from boards all facing the camera cannot find the focal length.
 */
class GuideSession(private val count: Int) {

    enum class Miss { PLACE, TILT, TOO_NEAR, TOO_FAR, SAME_AS_LAST }

    sealed interface Step {
        /** No board seen. */
        data object NoBoard : Step
        /** A board seen, but not as the target wants it. */
        data class Off(val miss: Miss) : Step
        /** On the target; [progress] 0..1 of the hold. */
        data class Holding(val progress: Double) : Step
        /** This view was taken for target [index]; the guide moved on. */
        data class Taken(val index: Int) : Step
        data object Done : Step
    }

    var index = 0
        private set
    private var holdSince: Long? = null
    private var last: List<Point>? = null
    private var lastTaken: List<Point>? = null

    val isDone: Boolean get() = index >= count

    /** [seen] and [goal] are the board's four corners (top-left first, clockwise) in pixels. */
    fun update(seen: List<Point>?, goal: List<Point>, diagonal: Double, nanos: Long): Step {
        if (isDone) return Step.Done
        val previous = last
        last = seen
        if (seen == null) {
            holdSince = null
            return Step.NoBoard
        }
        val miss = miss(seen, goal, diagonal, lastTaken)
        if (miss != null) {
            holdSince = null
            return Step.Off(miss)
        }
        val still = previous != null && maxMove(previous, seen) < STILL * diagonal
        if (!still) {
            holdSince = null
            return Step.Holding(0.0)
        }
        val since = holdSince ?: nanos.also { holdSince = it }
        val progress = (nanos - since).toDouble() / HOLD_NANOS
        if (progress < 1.0) return Step.Holding(progress)
        val taken = index
        lastTaken = seen
        next()
        return Step.Taken(taken)
    }

    fun skip() = next()

    private fun next() {
        index++
        holdSince = null
        last = null
    }

    companion object {
        /** How far the corners may be from the wireframe: generous, as the wireframe is drawn with a guessed lens. */
        const val MATCH = 0.07
        /** How much the left/right and top/bottom edge ratios (the tilt) may differ, in log. */
        const val TILT = 0.10
        /** How much the board's size may differ, in log. */
        const val SIZE = 0.15
        /**
         * A new view must have moved this far from the last view taken: this share of the frame's diagonal, or of the
         * sheet's own diagonal in the image when that is less. Tilting a sheet in place moves its corners less than
         * the frame's share (a small film, or the board turned 35 degrees in the middle), and is a new view all the same.
         */
        const val NEW_VIEW = 0.08
        const val NEW_VIEW_OF_SHEET = 0.08
        /** How far a corner may move between frames and still count as held still. */
        const val STILL = 0.006
        const val HOLD_NANOS = 700_000_000L

        /** What keeps [seen] from matching [goal], or null when it matches. */
        fun miss(seen: List<Point>, goal: List<Point>, diagonal: Double, lastTaken: List<Point>?): Miss? {
            val turned = aligned(seen, goal)
            if (offBy(turned, goal) > MATCH * diagonal) return Miss.PLACE
            val size = ln(perimeter(turned) / perimeter(goal))
            if (size > SIZE) return Miss.TOO_NEAR
            if (size < -SIZE) return Miss.TOO_FAR
            if (abs(ln(ratio(turned, 3, 1)) - ln(ratio(goal, 3, 1))) > TILT) return Miss.TILT
            if (abs(ln(ratio(turned, 0, 2)) - ln(ratio(goal, 0, 2))) > TILT) return Miss.TILT
            // The sheet's size from the goal, which the view matches by now (and is steadier than the view itself)
            val newView = minOf(NEW_VIEW * diagonal, NEW_VIEW_OF_SHEET * maxOf(distance(goal[0], goal[2]), distance(goal[1], goal[3])))
            if (lastTaken != null && offBy(aligned(lastTaken, seen), seen) < newView) return Miss.SAME_AS_LAST
            return null
        }

        /** The worst corner's distance, trying the four ways round (the board may be held upside down). */
        fun offBy(seen: List<Point>, goal: List<Point>): Double = offByAsIs(aligned(seen, goal), goal)

        /** [seen]'s corners turned to match [goal]'s order best. */
        private fun aligned(seen: List<Point>, goal: List<Point>): List<Point> =
            (0 until 4).map { shift -> List(4) { seen[(it + shift) % 4] } }.minBy { offByAsIs(it, goal) }

        private fun offByAsIs(seen: List<Point>, goal: List<Point>) = goal.indices.maxOf { distance(seen[it], goal[it]) }

        /** Edge [a] (from corner a to the next) over edge [b]: 3 is left, 1 right, 0 top, 2 bottom. */
        private fun ratio(c: List<Point>, a: Int, b: Int) = edge(c, a) / edge(c, b)

        private fun edge(c: List<Point>, i: Int) = distance(c[i], c[(i + 1) % 4])

        private fun perimeter(c: List<Point>) = (0 until 4).sumOf { edge(c, it) }

        private fun maxMove(a: List<Point>, b: List<Point>) = a.indices.maxOf { distance(a[it], b[it]) }

        private fun distance(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)
    }
}

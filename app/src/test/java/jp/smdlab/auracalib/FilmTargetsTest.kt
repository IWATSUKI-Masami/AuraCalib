package jp.smdlab.auracalib

import jp.smdlab.auracalib.CalibrationTargets.FILM
import jp.smdlab.auracalib.CalibrationTargets.Lens
import jp.smdlab.auracalib.CalibrationTargets.Point
import jp.smdlab.auracalib.CalibrationTargets.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class FilmTargetsTest {

    private val width = 1280
    private val height = 720
    private val lens = Lens.guess(width, height)
    private val diagonal = hypot(width.toDouble(), height.toDouble())

    private fun outline(t: Target) = CalibrationTargets.wireframe(t, lens, width, height, FILM).take(4).map { it.first }

    @Test
    fun `the film held sideways is 120 x 50 mm`() {
        assertEquals(120.0, FilmLayout.WIDTH_MM, 1e-9)
        assertEquals(50.0, FilmLayout.HEIGHT_MM, 1e-9)
        assertEquals(21, FilmLayout.IDS.count())
    }

    @Test
    fun `every marker's corners lie on the film and make a 15 mm square`() {
        for (id in FilmLayout.IDS) {
            val c = requireNotNull(FilmLayout.corners(id))
            for (p in c) assertTrue("$id: $p", p.x in 0.0..FilmLayout.WIDTH_MM && p.y in 0.0..FilmLayout.HEIGHT_MM)
            for (k in 0 until 4) assertEquals("$id", FilmLayout.MARKER_MM, distance(c[k], c[(k + 1) % 4]), 1e-9)
        }
        assertNull(FilmLayout.corners(49))
        assertNull(FilmLayout.corners(71))
    }

    @Test
    fun `turning the film a quarter keeps it a turn, not a mirror`() {
        // As printed, the corners go clockwise on the page (y down); a turn keeps them clockwise
        for (id in FilmLayout.IDS) {
            val c = requireNotNull(FilmLayout.corners(id))
            val cross = (c[1].x - c[0].x) * (c[2].y - c[1].y) - (c[1].y - c[0].y) * (c[2].x - c[1].x)
            assertTrue("$id", cross > 0)
        }
    }

    @Test
    fun `the first marker printed at the top-left is at the left as held, its top toward the left edge`() {
        val c = requireNotNull(FilmLayout.corners(FilmLayout.FIRST_ID))
        assertEquals(Point(0.0, FilmLayout.HEIGHT_MM), c[0])
        assertEquals(Point(0.0, FilmLayout.HEIGHT_MM - FilmLayout.MARKER_MM), c[1])
        val last = requireNotNull(FilmLayout.corners(FilmLayout.IDS.last))
        assertEquals(Point(FilmLayout.WIDTH_MM, 0.0), last[2])
    }

    @Test
    fun `every film target fits in the frame with a margin`() {
        for (t in FILM.targets) for (p in outline(t)) {
            assertTrue("${t.label}: $p", p.x in MARGIN..(width - MARGIN) && p.y in MARGIN..(height - MARGIN))
        }
    }

    @Test
    fun `the film targets reach every part of the frame, corners included`() {
        val parts = FILM.targets.flatMap { t -> outline(t).map { (3 * it.x / width).toInt() to (3 * it.y / height).toInt() } }.toSet()
        assertEquals(9, parts.size)
        val reach = FILM.targets.flatMap(::outline)
        assertTrue(reach.minOf { it.x } < 0.08 * width && reach.maxOf { it.x } > 0.92 * width)
        assertTrue(reach.minOf { it.y } < 0.08 * height && reach.maxOf { it.y } > 0.92 * height)
    }

    @Test
    fun `each film target can be taken after the one before it`() {
        val targets = FILM.targets
        for (i in 1 until targets.size) {
            val goal = outline(targets[i])
            assertNull("${targets[i].label}", GuideSession.miss(goal, goal, diagonal, outline(targets[i - 1])))
        }
    }

    @Test
    fun `the film facing the camera does not pass for the tilted targets in the middle`() {
        val facing = outline(FILM.targets[0])
        for (i in 1..4) assertNotNull(FILM.targets[i].label, GuideSession.miss(facing, outline(FILM.targets[i]), diagonal, null))
    }

    @Test
    fun `the film's wireframe has its outline and the lines between its markers`() {
        val wire = CalibrationTargets.wireframe(FILM.targets[0], lens, width, height, FILM)
        assertEquals(4 + (FilmLayout.COLUMNS - 1) + (FilmLayout.ROWS - 1), wire.size)
    }

    private fun distance(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)

    private companion object {
        const val MARGIN = 6.0
    }

    @Test
    fun `a view hardly moved from the last one taken is still not taken again`() {
        val goal = outline(FILM.targets[0])
        val nudged = goal.map { Point(it.x + 10.0, it.y) }
        assertEquals(GuideSession.Miss.SAME_AS_LAST, GuideSession.miss(goal, goal, diagonal, nudged))
    }

    @Test
    fun `each marker's cell is where it is printed`() {
        assertEquals(0 to 0, FilmLayout.cell(50))
        assertEquals(2 to 0, FilmLayout.cell(52))
        assertEquals(2 to 6, FilmLayout.cell(70))
    }
}

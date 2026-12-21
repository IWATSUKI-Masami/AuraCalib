package jp.smdlab.auracalib

import jp.smdlab.auracalib.CalibrationTargets.Point

/**
 * The small film of ArUco markers (4x4_100): a 3 x 7 grid of 15 mm places, 2.5 mm (one module) apart, ids 50 to 70
 * row by row as printed (50 mm across and 120 mm down, marker 50's place at the top left).
 * docs/LensFilm_3x7_15mm.pdf prints 16 of them: the places of 50, 52, 60, 68 and 70 are crosses to touch.
 *
 * It is calibrated with held sideways, so its corners are given turned a quarter (its top, with marker 50, to the left):
 * x right along its length (0..[WIDTH_MM]), y down across it (0..[HEIGHT_MM]). A turn in its own plane changes
 * nothing for the lens.
 */
object FilmLayout {
    const val MARKER_MM = 15.0
    const val GAP_MM = 2.5
    const val PITCH_MM = MARKER_MM + GAP_MM
    const val FIRST_ID = 50
    /** As printed: across and down. */
    private const val PRINTED_COLUMNS = 3
    private const val PRINTED_ROWS = 7
    /** As held, sideways. */
    const val COLUMNS = PRINTED_ROWS
    const val ROWS = PRINTED_COLUMNS
    const val WIDTH_MM = COLUMNS * MARKER_MM + (COLUMNS - 1) * GAP_MM
    const val HEIGHT_MM = ROWS * MARKER_MM + (ROWS - 1) * GAP_MM
    val IDS = FIRST_ID until FIRST_ID + PRINTED_COLUMNS * PRINTED_ROWS

    /** Marker [id]'s column and row as printed (3 across, 7 down); for an id on the film only. */
    fun cell(id: Int): Pair<Int, Int> = (id - FIRST_ID).let { it % PRINTED_COLUMNS to it / PRINTED_COLUMNS }

    /** Marker [id]'s corners in ArUco's order (its top-left, top-right, bottom-right, bottom-left as printed), as held; null if not on the film. */
    fun corners(id: Int): List<Point>? {
        if (id !in IDS) return null
        val index = id - FIRST_ID
        val left = (index % PRINTED_COLUMNS) * PITCH_MM
        val top = (index / PRINTED_COLUMNS) * PITCH_MM
        val printed = listOf(left to top, left + MARKER_MM to top, left + MARKER_MM to top + MARKER_MM, left to top + MARKER_MM)
        // Turned a quarter: down the print is right as held, right on the print is up
        return printed.map { (x, y) -> Point(y, HEIGHT_MM - x) }
    }
}

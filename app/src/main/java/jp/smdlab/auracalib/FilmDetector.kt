package jp.smdlab.auracalib

import jp.smdlab.auracalib.CalibrationTargets.Point
import org.opencv.core.Mat
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Objdetect

/**
 * Finds the small film of ArUco markers ([FilmLayout]): each marker found gives its four corners, refined to
 * a fraction of a pixel (the board's chessboard corners are sharper; the film makes up with more views).
 */
class FilmDetector : SheetFinder {
    private val detector = ArucoDetector(
        Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_100),
        DetectorParameters().apply { set_cornerRefinementMethod(Objdetect.CORNER_REFINE_SUBPIX) },
    )
    private val image = Mat()
    private val ids = Mat()

    override fun find(frame: GreyFrame): BoardView? {
        putFrame(frame, image)
        return find(image)
    }

    /** The film in a grey image (8 bit, one channel), or null when fewer than [MIN_MARKERS] of its markers show. */
    fun find(image: Mat): BoardView? {
        val corners = ArrayList<Mat>()
        ids.release()
        try {
            detector.detectMarkers(image, corners, ids)
            val found = (0 until ids.rows()).map { ids.get(it, 0)[0].toInt() }
            val filmMm = ArrayList<Point>()
            val imagePx = ArrayList<Point>()
            val cells = HashSet<Pair<Int, Int>>()
            for ((i, id) in found.withIndex()) {
                // An id seen twice is a false detection (a reflection, say): neither place can be trusted
                if (found.count { it == id } > 1) continue
                val onFilm = FilmLayout.corners(id) ?: continue
                cells += FilmLayout.cell(id)
                val c = corners[i]
                for (k in 0 until 4) {
                    val xy = c.get(0, k)
                    filmMm += onFilm[k]
                    imagePx += Point(xy[0], xy[1])
                }
            }
            // Markers all in one row or column of the film leave its tilt along them unknown
            val spans = cells.map { it.first }.toSet().size > 1 && cells.map { it.second }.toSet().size > 1
            if (filmMm.size < MIN_MARKERS * 4 || !spans) return null
            return outlined(filmMm, imagePx, FilmLayout.WIDTH_MM, FilmLayout.HEIGHT_MM, MIN_MARKERS * 4)
        } finally {
            corners.forEach { it.release() }
        }
    }

    private companion object {
        /** Of the 16 the printed film has (21 places, 5 of them crosses): enough to fit a view that spans the film. */
        const val MIN_MARKERS = 6
    }
}

package jp.smdlab.auracalib

import jp.smdlab.auracalib.CalibrationTargets.BOARD_COLUMNS
import jp.smdlab.auracalib.CalibrationTargets.BOARD_ROWS
import jp.smdlab.auracalib.CalibrationTargets.Point
import jp.smdlab.auracalib.CalibrationTargets.SQUARE_MM
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Size
import org.opencv.objdetect.CharucoBoard
import org.opencv.objdetect.CharucoDetector
import org.opencv.objdetect.Objdetect
import kotlin.math.atan

/** The sheet's points found in one frame: where they are on the sheet (mm) and in the image (px), and its outline there. */
class BoardView(val boardMm: List<Point>, val imagePx: List<Point>, val outline: List<Point>)

/** Finds a calibration sheet (the board, or the film) in a grey frame. */
interface SheetFinder {
    /** The sheet, or null when too little of it shows to fit a view. */
    fun find(frame: GreyFrame): BoardView?
}

/** Copies [frame] into [image] (8 bit, one channel), sizing it first if needed. */
internal fun putFrame(frame: GreyFrame, image: Mat) {
    if (image.rows() != frame.height || image.cols() != frame.width) image.create(frame.height, frame.width, CvType.CV_8UC1)
    image.put(0, 0, frame.pixels)
}

/**
 * The view with the sheet's four outer corners ([widthMm] x [heightMm]) in the image, through the plane's homography
 * (RANSAC, so a point found in the wrong place is dropped, from the outline and from the fit); null when fewer than
 * [minPoints] are left.
 */
internal fun outlined(boardMm: List<Point>, imagePx: List<Point>, widthMm: Double, heightMm: Double, minPoints: Int): BoardView? {
    val src = boardMm.toMat()
    val dst = imagePx.toMat()
    val mask = Mat()
    val h = Calib3d.findHomography(src, dst, Calib3d.RANSAC, RANSAC_PX, mask)
    val corners = listOf(Point(0.0, 0.0), Point(widthMm, 0.0), Point(widthMm, heightMm), Point(0.0, heightMm)).toMat()
    val out = MatOfPoint2f()
    try {
        if (h.empty()) return null
        val keep = boardMm.indices.filter { mask.get(it, 0)?.get(0)?.let { v -> v != 0.0 } ?: false }
        if (keep.size < minPoints) return null
        org.opencv.core.Core.perspectiveTransform(corners, out, h)
        return BoardView(keep.map { boardMm[it] }, keep.map { imagePx[it] }, out.toArray().map { Point(it.x, it.y) })
    } finally {
        listOf(src, dst, mask, h, corners, out).forEach { it.release() }
    }
}

private const val RANSAC_PX = 3.0

/**
 * Finds TekkyuAR's ChArUco lens board (7 x 5 squares of 33 mm, markers 7/9 of a square, 5x5_100)
 * with OpenCV, and fits the lens to the views taken (calibrateCamera).
 */
class BoardDetector : SheetFinder {
    private val board = CharucoBoard(
        Size(BOARD_COLUMNS.toDouble(), BOARD_ROWS.toDouble()),
        SQUARE_MM.toFloat(),
        (SQUARE_MM * MARKER_MODULES / SQUARE_MODULES).toFloat(),
        Objdetect.getPredefinedDictionary(Objdetect.DICT_5X5_100),
    )
    private val detector = CharucoDetector(board)
    private val image = Mat()
    private val corners = Mat()
    private val ids = Mat()

    /** The board in a grey frame, or null when too little of it shows to fit a view. */
    override fun find(frame: GreyFrame): BoardView? {
        putFrame(frame, image)
        return find(image)
    }

    /** The board in a grey image (8 bit, one channel), or null when too little of it shows. */
    fun find(image: Mat): BoardView? {
        corners.release()
        ids.release()
        detector.detectBoard(image, corners, ids)
        val n = ids.rows()
        if (n < MIN_CORNERS) return null
        val boardMm = ArrayList<Point>(n)
        val imagePx = ArrayList<Point>(n)
        for (i in 0 until n) {
            val id = ids.get(i, 0)[0].toInt()
            val xy = corners.get(i, 0)
            // Inner corners are numbered row by row from the top-left one
            boardMm += Point((id % (BOARD_COLUMNS - 1) + 1) * SQUARE_MM, (id / (BOARD_COLUMNS - 1) + 1) * SQUARE_MM)
            imagePx += Point(xy[0], xy[1])
        }
        return outlined(boardMm, imagePx, BOARD_COLUMNS * SQUARE_MM, BOARD_ROWS * SQUARE_MM, MIN_CORNERS)
    }

    private companion object {
        const val SQUARE_MODULES = 9
        const val MARKER_MODULES = 7
        /** Of the 24 inner corners. */
        const val MIN_CORNERS = 10
    }
}

/** The lens fitted to the views. */
class LensFit(
    val width: Int,
    val height: Int,
    val fx: Double, val fy: Double, val cx: Double, val cy: Double,
    /** k1, k2, p1, p2, k3 (OpenCV's order) */
    val distortion: DoubleArray,
    val rmsPx: Double,
    val views: Int,
    /** Corners seen in each of 3 x 3 parts of the frame, row by row. */
    val coverage: IntArray,
) {
    val fovDeg: Pair<Double, Double>
        get() = Math.toDegrees(2 * atan(width / 2 / fx)) to Math.toDegrees(2 * atan(height / 2 / fy))
}

object LensFitter {
    fun fit(views: List<BoardView>, width: Int, height: Int): LensFit {
        require(views.size >= MIN_VIEWS) { "views: ${views.size} < $MIN_VIEWS" }
        val objects = views.map { v ->
            Mat(v.boardMm.size, 1, CvType.CV_32FC3).apply {
                v.boardMm.forEachIndexed { i, p -> put(i, 0, floatArrayOf(p.x.toFloat(), p.y.toFloat(), 0f)) }
            }
        }
        val images = views.map { v ->
            Mat(v.imagePx.size, 1, CvType.CV_32FC2).apply {
                v.imagePx.forEachIndexed { i, p -> put(i, 0, floatArrayOf(p.x.toFloat(), p.y.toFloat())) }
            }
        }
        val k = Mat()
        val dist = Mat()
        val rvecs = ArrayList<Mat>()
        val tvecs = ArrayList<Mat>()
        try {
            return fit(objects, images, k, dist, rvecs, tvecs, views, width, height)
        } finally {
            (objects + images + rvecs + tvecs + listOf(k, dist)).forEach { it.release() }
        }
    }

    private fun fit(
        objects: List<Mat>, images: List<Mat>, k: Mat, dist: Mat, rvecs: MutableList<Mat>, tvecs: MutableList<Mat>,
        views: List<BoardView>, width: Int, height: Int,
    ): LensFit {
        val rms = Calib3d.calibrateCamera(objects, images, Size(width.toDouble(), height.toDouble()), k, dist, rvecs, tvecs)
        // 1 x 5 (or 5 x 1) of k1, k2, p1, p2, k3
        val d = DoubleArray(5) { i ->
            when {
                dist.cols() > i -> dist.get(0, i)[0]
                dist.rows() > i -> dist.get(i, 0)[0]
                else -> 0.0
            }
        }
        val coverage = IntArray(9)
        for (v in views) for (p in v.imagePx) {
            val col = (3 * p.x / width).toInt().coerceIn(0, 2)
            val row = (3 * p.y / height).toInt().coerceIn(0, 2)
            coverage[row * 3 + col]++
        }
        return LensFit(width, height, k.get(0, 0)[0], k.get(1, 1)[0], k.get(0, 2)[0], k.get(1, 2)[0], d, rms, views.size, coverage)
    }

    const val MIN_VIEWS = 6
}

private fun List<Point>.toMat() = MatOfPoint2f(*map { org.opencv.core.Point(it.x, it.y) }.toTypedArray())

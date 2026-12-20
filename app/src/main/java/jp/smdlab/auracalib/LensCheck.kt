package jp.smdlab.auracalib

import android.graphics.Bitmap
import jp.smdlab.auracalib.CalibrationTargets.Point
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint2f
import org.opencv.core.MatOfPoint3f
import org.opencv.core.Point3
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * Checks a calibration against what the camera sees, on the camera thread.
 *
 * The image is shown as a line drawing (its edges), corrected with the lens when [corrected], with
 * straight lines across it: in a corrected image a door frame or a desk's edge lies straight along
 * them out to the frame's edges. When the board is in view, it is fitted with the lens (solvePnP) and
 * its squares are drawn where the lens puts them; the hint gives how far the corners seen are from
 * there (px), how far the board is and how it is tilted. A tape measure checks the distance, which
 * a wrong focal length makes wrong in proportion.
 */
class LensCheck(
    private val lens: CameraLens,
    private val detector: BoardDetector,
    private val log: (String) -> Unit,
) {
    /** Shows the image with the lens's distortion taken out (true) or as the camera gives it. */
    var corrected = true

    /** The board in the camera by the last frame (null when none was fitted), with the check's numbers. */
    var lastBoard: Pair<BoardPose, String>? = null
        private set

    private val grey = Mat()
    private val straight = Mat()
    private val small = Mat()
    private val edges = Mat()
    private val mapX = Mat()
    private val mapY = Mat()
    /** No rotation between the camera and the corrected image (an empty matrix means none). */
    private val noRotation = Mat()
    private val cameraMatrix = Mat(3, 3, CvType.CV_64F).apply {
        put(0, 0, lens.fx, 0.0, lens.cx, 0.0, lens.fy, lens.cy, 0.0, 0.0, 1.0)
    }
    private val withDistortion = MatOfDouble(*lens.distortion)
    private val noDistortion = MatOfDouble(*DoubleArray(CameraLens.DISTORTION_TERMS))
    private val guides = BoardCheck.straightGuides(lens.width, lens.height)
    private var lastLogMs = 0L

    /** The overlay for [frame]; null when the frame is not of the lens's size. */
    fun onFrame(frame: GreyFrame): Overlay? {
        lastBoard = null // until this frame's board is fitted: an old pose never pairs with a new head
        if (frame.width != lens.width || frame.height != lens.height) return null
        if (grey.rows() != frame.height || grey.cols() != frame.width) grey.create(frame.height, frame.width, CvType.CV_8UC1)
        grey.put(0, 0, frame.pixels)
        val image = if (corrected) undistort() else grey
        // The board is fitted in the image shown: a corrected image follows the lens with no distortion
        val shownLens = if (corrected) lens.withoutDistortion() else lens
        val board = detector.find(image)?.let { seen -> fit(seen, shownLens) }
        lastBoard = board?.let { it.pose to hint(it) }
        return Overlay(
            lineDrawing(image), frame.width, frame.height,
            board?.let { it.grid.outline + it.grid.inner } ?: emptyList(), null, board != null && board.rmsPx < GOOD_PX, 0.0,
            if (corrected) "確認：歪み補正あり（直線が直線に見えるか）" else "確認：補正なし（カメラのまま）",
            board?.let { hint(it) } ?: "ボードを見せると、校正値で計算した位置に橙の枠が出ます",
            guides, board?.grid?.outline?.size ?: 0,
        )
    }

    fun close() {
        listOf(grey, straight, small, edges, mapX, mapY, noRotation, cameraMatrix, withDistortion, noDistortion).forEach { it.release() }
    }

    private class Fitted(val pose: BoardPose, val rmsPx: Double, val rmsNoDistortionPx: Double?, val corners: Int, val grid: BoardCheck.Grid)

    private fun undistort(): Mat {
        if (mapX.empty()) {
            // The corrected image keeps the same focal length and centre, so the lens without distortion describes it
            Calib3d.initUndistortRectifyMap(cameraMatrix, withDistortion, noRotation, cameraMatrix,
                Size(lens.width.toDouble(), lens.height.toDouble()), CvType.CV_16SC2, mapX, mapY)
        }
        Imgproc.remap(grey, straight, mapX, mapY, Imgproc.INTER_LINEAR)
        return straight
    }

    /** The board's pose by [shownLens], with how well the lens explains the corners seen. */
    private fun fit(seen: BoardView, shownLens: CameraLens): Fitted? {
        val pose = solve(seen, if (corrected) noDistortion else withDistortion) ?: return null
        val rms = BoardCheck.rmsPx(shownLens, pose, seen.boardMm, seen.imagePx)
        // On the camera's own image, how much worse a lens with no distortion would do
        val plain = if (corrected) null else solve(seen, noDistortion)?.let {
            BoardCheck.rmsPx(lens.withoutDistortion(), it, seen.boardMm, seen.imagePx)
        }
        val fitted = Fitted(pose, rms, plain, seen.imagePx.size, BoardCheck.gridLines(shownLens, pose))
        logNowAndThen(fitted)
        return fitted
    }

    private fun solve(seen: BoardView, distortion: MatOfDouble): BoardPose? {
        val objects = MatOfPoint3f(*seen.boardMm.map { Point3(it.x, it.y, 0.0) }.toTypedArray())
        val images = MatOfPoint2f(*seen.imagePx.map { org.opencv.core.Point(it.x, it.y) }.toTypedArray())
        val rvec = Mat()
        val tvec = Mat()
        val rotation = Mat()
        try {
            if (!Calib3d.solvePnP(objects, images, cameraMatrix, distortion, rvec, tvec, false, Calib3d.SOLVEPNP_IPPE)) return null
            Calib3d.Rodrigues(rvec, rotation)
            val r = DoubleArray(9) { rotation.get(it / 3, it % 3)[0] }
            val t = DoubleArray(3) { tvec.get(it, 0)[0] }
            if ((r + t).any { !it.isFinite() } || t[2] <= 0) return null
            return BoardPose(r, t)
        } finally {
            listOf(objects, images, rvec, tvec, rotation).forEach { it.release() }
        }
    }

    private fun hint(b: Fitted): String {
        val verdict = when {
            b.rmsPx < GOOD_PX -> "良い"
            b.rmsPx < FAIR_PX -> "やや大きい"
            else -> "合っていない"
        }
        val plain = b.rmsNoDistortionPx?.let { "（歪みを無視すると %.2f px）".format(it) } ?: ""
        return "ずれ %.2f px：%s%s　距離 %.0f mm　傾き %.0f°　%d 角".format(
            b.rmsPx, verdict, plain, b.pose.distanceMm, b.pose.tiltDeg, b.corners)
    }

    private fun logNowAndThen(b: Fitted) {
        val now = System.currentTimeMillis()
        if (now - lastLogMs < LOG_EVERY_MS) return
        lastLogMs = now
        log((if (corrected) "確認（補正あり）：" else "確認（補正なし）：") + hint(b))
    }

    /** The image's edges, bright cyan over the image darkened, at half size. */
    private fun lineDrawing(image: Mat): Bitmap {
        Imgproc.pyrDown(image, small)
        Imgproc.Canny(small, edges, CANNY_LOW, CANNY_HIGH)
        val w = small.cols()
        val h = small.rows()
        val dim = ByteArray(w * h)
        val edge = ByteArray(w * h)
        small.get(0, 0, dim)
        edges.get(0, 0, edge)
        val argb = IntArray(w * h) { i ->
            if (edge[i].toInt() != 0) EDGE else OPAQUE or ((dim[i].toInt() and 0xff) / DIM * GREY)
        }
        return Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)
    }

    private companion object {
        const val GOOD_PX = 1.0
        const val FAIR_PX = 2.0
        const val LOG_EVERY_MS = 3000L
        const val CANNY_LOW = 50.0
        const val CANNY_HIGH = 150.0
        /** The image under the edges, at a third of its brightness. */
        const val DIM = 3
        const val OPAQUE = 0xff shl 24
        const val GREY = 0x010101
        const val EDGE = 0xff40e0ff.toInt()
    }
}

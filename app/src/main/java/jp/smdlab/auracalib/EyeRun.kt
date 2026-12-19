package jp.smdlab.auracalib

import android.graphics.Bitmap
import jp.smdlab.auracalib.EyeSampler.Step
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint2f
import org.opencv.core.MatOfPoint3f
import org.opencv.core.Point3
import java.util.concurrent.ExecutorService

/**
 * The camera-to-head calibration, on the camera thread: with the board fixed (on a wall), the head
 * looks at it from many ways and holds still; each time, the board's pose seen by the camera and the
 * head's pose from the glasses' tracking are kept. The transform from the camera to the head that
 * puts the board on one place in the world for every view is then solved (OpenCV's hand-eye
 * calibration, Park and Martin) and saved for every app.
 *
 * The display draws each eye's view from the head's pose, so with this transform a thing the camera
 * tracks can be drawn where it really is.
 */
class EyeRun(
    private val lens: CameraLens,
    private val detector: BoardDetector,
    private val head: HeadTracker,
    private val store: LensStore,
    private val solver: ExecutorService,
    private val log: (String) -> Unit,
    private val onTaken: () -> Unit,
) {
    private val sampler = EyeSampler()
    private val grey = Mat()
    private val cameraMatrix = Mat(3, 3, CvType.CV_64F).apply {
        put(0, 0, lens.fx, 0.0, lens.cx, 0.0, lens.fy, lens.cy, 0.0, 0.0, 1.0)
    }
    private val distortion = MatOfDouble(*lens.distortion)
    @Volatile private var solving = false
    private var solved = false

    /**
     * Takes a view when the head has held still; returns the overlay for [frame] when [preview] is
     * given (not on every frame: building the image is slow).
     */
    fun onFrame(frame: GreyFrame, preview: (() -> Bitmap)?): Overlay? {
        if (frame.width != lens.width || frame.height != lens.height) return null
        if (grey.rows() != frame.height || grey.cols() != frame.width) grey.create(frame.height, frame.width, CvType.CV_8UC1)
        grey.put(0, 0, frame.pixels)
        val seen = detector.find(grey)
        val board = seen?.let { solve(it) }
        // Once solved (or ended early), no more views are taken
        val step = if (solved) Step.Done else sampler.update(head.headToWorld(), board?.second, frame.nanos)
        if (step is Step.Taken) {
            onTaken()
            log("目とカメラ ${step.count}/${sampler.wanted}：採用（${EyeHints.forView(step.count - 1)}）")
            if (sampler.isDone) solve()
        }
        if (preview == null && step !is Step.Taken) return null
        val count = sampler.samples.size
        val title = if (solved) "目とカメラ：$count 回で計算"
        else "目とカメラ ${count + 1}/${sampler.wanted}：${EyeHints.forView(count)}"
        val hint = when (step) {
            Step.NoHead -> "頭の位置が取れていない（頭の追跡を待つ）"
            Step.NoBoard -> "ボードを見る（壁などに固定して動かさない）"
            Step.Moving -> "頭を止める"
            Step.SameAsBefore -> "前と同じ向き。頭をもっと回すか動かす"
            is Step.Holding -> "そのまま止める"
            is Step.Taken -> "採用。次の向きへ"
            Step.Done -> if (solving) "計算中…" else "終わり"
        }
        val grid = board?.let { BoardCheck.gridLines(lens, it.first) }
        return Overlay(
            (preview ?: { CalibrationRun.preview(frame) })(), frame.width, frame.height,
            grid?.let { it.outline + it.inner } ?: emptyList(), null,
            step is Step.Holding || step is Step.Taken, (step as? Step.Holding)?.progress ?: 0.0,
            title, hint, emptyList(), grid?.outline?.size ?: 0,
        )
    }

    /** Ends the collection now and solves with the views so far. */
    fun finishNow() {
        if (!sampler.isDone) solve()
    }

    fun close() {
        listOf(grey, cameraMatrix, distortion).forEach { it.release() }
    }

    /**
     * The board's pose in the camera: in mm for drawing, and in metres as a transform. Null when it is
     * not clear: a flat board seen nearly face on fits two poses (IPPE's two solutions) about as well,
     * and one wrong view spoils the calibration, so such a frame is not used.
     */
    private fun solve(seen: BoardView): Pair<BoardPose, Rigid>? {
        val objects = MatOfPoint3f(*seen.boardMm.map { Point3(it.x, it.y, 0.0) }.toTypedArray())
        val images = MatOfPoint2f(*seen.imagePx.map { org.opencv.core.Point(it.x, it.y) }.toTypedArray())
        val rvecs = ArrayList<Mat>()
        val tvecs = ArrayList<Mat>()
        val errors = Mat()
        val noGuess = Mat()
        val rotation = Mat()
        try {
            val found = Calib3d.solvePnPGeneric(objects, images, cameraMatrix, distortion, rvecs, tvecs, false,
                Calib3d.SOLVEPNP_IPPE, noGuess, noGuess, errors)
            if (found < 1) return null
            if (found >= 2) {
                val best = errors.get(0, 0)[0]
                val other = errors.get(1, 0)[0]
                if (other < best * AMBIGUOUS_RATIO) return null
            }
            val rvec = rvecs[0]
            val tvec = tvecs[0]
            Calib3d.solvePnPRefineLM(objects, images, cameraMatrix, distortion, rvec, tvec)
            Calib3d.Rodrigues(rvec, rotation)
            val r = DoubleArray(9) { rotation.get(it / 3, it % 3)[0] }
            val tMm = DoubleArray(3) { tvec.get(it, 0)[0] }
            if ((r + tMm).any { !it.isFinite() } || tMm[2] <= 0) return null
            return BoardPose(r, tMm) to Rigid(r, DoubleArray(3) { tMm[it] / MM_PER_M })
        } finally {
            (rvecs + tvecs + listOf(objects, images, errors, noGuess, rotation)).forEach { it.release() }
        }
    }

    /** On the camera thread: solves on [solver] once. */
    private fun solve() {
        if (solved || solving || solver.isShutdown) return
        val samples = sampler.samples
        if (samples.size < EyeSampler.MIN_VIEWS) {
            log("目とカメラ：${samples.size} 回では足りない（${EyeSampler.MIN_VIEWS} 回以上）")
            return
        }
        solved = true
        solving = true
        val eyes = head.eyes()
        solver.execute {
            try {
                val fit = EyeFit.of(handEye(samples), samples)
                val rejected = store.saveHead(fit, eyes)
                val t = fit.cameraToHead.translation
                log("目とカメラ：カメラは頭の中心から 右 %+.1f cm、上 %+.1f cm、後ろ %+.1f cm（%d 回）".format(t[0] * 100, t[1] * 100, t[2] * 100, fit.views))
                log("ボードの位置のばらつき %.1f mm、%.2f°（%s）".format(fit.spreadMm, fit.spreadDeg,
                    if (fit.spreadMm < EyeFit.GOOD_SPREAD_MM) "良好" else "やり直しを勧める"))
                if (rejected != null) log("この結果は使わない（$rejected）。history にだけ残した")
                else log("保存：${store.headFile.absolutePath}（content://${LensProvider.AUTHORITY}/head）")
            } catch (e: Exception) {
                log("目とカメラの計算に失敗: $e")
            } finally {
                solving = false
            }
        }
    }

    private companion object {
        const val MM_PER_M = 1000.0
        /** The second pose's error is less than this many times the best one's: the board's pose is unclear. */
        const val AMBIGUOUS_RATIO = 1.5

        /** OpenCV's hand-eye calibration: the head is the "gripper", the world the "base", the board the "target". */
        fun handEye(samples: List<EyeSample>): Rigid {
            fun Rigid.r() = Mat(3, 3, CvType.CV_64F).apply { put(0, 0, *rotation) }
            fun Rigid.t() = Mat(3, 1, CvType.CV_64F).apply { put(0, 0, *translation) }
            val headR = samples.map { it.headToWorld.r() }
            val headT = samples.map { it.headToWorld.t() }
            val boardR = samples.map { it.boardToCamera.r() }
            val boardT = samples.map { it.boardToCamera.t() }
            val r = Mat()
            val t = Mat()
            try {
                Calib3d.calibrateHandEye(headR, headT, boardR, boardT, r, t, Calib3d.CALIB_HAND_EYE_PARK)
                return Rigid(DoubleArray(9) { r.get(it / 3, it % 3)[0] }, DoubleArray(3) { t.get(it, 0)[0] })
            } finally {
                (headR + headT + boardR + boardT + listOf(r, t)).forEach { it.release() }
            }
        }
    }
}

package jp.smdlab.auracalib

import android.graphics.Bitmap
import jp.smdlab.auracalib.GuideSession.Step
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.hypot

/**
 * The guide and the calibration, frame by frame on the camera thread: finds the board, checks it
 * against the current target, keeps the view when it is held there, and when the targets are done
 * fits the lens (on another thread) and saves it for every app.
 */
class CalibrationRun(
    private val store: LensStore,
    private val feed: () -> CameraFeed,
    private val show: (Overlay) -> Unit,
    private val log: (String) -> Unit,
    /** A view was taken: the shutter sound and flash, as an ID-card camera does. */
    private val onTaken: () -> Unit,
) {
    private val detector by lazy { BoardDetector() }
    private val fitter = Executors.newSingleThreadExecutor()
    private val targets = CalibrationTargets.ALL

    private var session: GuideSession? = null
    private val views = ArrayList<BoardView>()
    private var viewsFolder: File? = null
    private var size = 0 to 0
    /** The lens the wireframes are drawn with, chosen once per guide (reading lens.json every frame is slow). */
    private var drawLens: CalibrationTargets.Lens? = null
    private var frames = 0
    private var fitted = false
    @Volatile private var fitting = false
    /** The check of the saved calibration, while it is on (camera thread only). */
    private var check: LensCheck? = null

    /** On the camera thread. */
    fun onFrame(frame: GreyFrame) {
        size = frame.width to frame.height
        frames++
        check?.let { c ->
            if (frames % PREVIEW_EVERY != 0) return
            val overlay = runCatching { c.onFrame(frame) }.getOrElse {
                log("確認に失敗: $it")
                stopCheck()
                null
            }
            overlay?.let(show)
            return
        }
        val seen = runCatching { detector.find(frame) }.getOrElse {
            log("検出に失敗: $it")
            null
        }
        val s = session
        if (s == null || s.isDone) {
            if (frames % PREVIEW_EVERY != 0) return
            show(Overlay(preview(frame), frame.width, frame.height, emptyList(), seen?.outline, false, 0.0,
                if (fitting) "計算中…" else "「始める」でガイドを開始",
                if (seen != null) "ボードが見えています（${seen.imagePx.size} 角）" else "ボードを見せると青い枠が出ます"))
            return
        }
        val target = targets[s.index]
        val lens = lensFor(frame.width, frame.height)
        val wire = CalibrationTargets.wireframe(target, lens, frame.width, frame.height)
        val goal = wire.take(4).map { it.first }
        val step = s.update(seen?.outline, goal, hypot(frame.width.toDouble(), frame.height.toDouble()), frame.nanos)
        if (step is Step.Taken && seen != null) {
            views += seen
            onTaken()
            saveView(frame, step.index)
            log("${step.index + 1}/${targets.size} ${target.label}：採用（${seen.imagePx.size} 角）")
            if (s.isDone) fit()
        }
        if (step !is Step.Taken && frames % PREVIEW_EVERY != 0) return
        val hint = when (step) {
            Step.NoBoard -> "ボードをカメラに見せる"
            is Step.Off -> when (step.miss) {
                GuideSession.Miss.PLACE -> "ボードを橙の枠に重ねる"
                GuideSession.Miss.TILT -> "位置は合っている。傾きを橙の枠に合わせる"
                GuideSession.Miss.TOO_NEAR -> "近すぎる。少し離す"
                GuideSession.Miss.TOO_FAR -> "遠すぎる。少し近づける"
                GuideSession.Miss.SAME_AS_LAST -> "前の位置と同じ。次の枠へ動かす"
            }
            is Step.Holding -> "そのまま止める"
            is Step.Taken -> "採用。次の位置へ"
            Step.Done -> "計算中…"
        }
        val shown = if (s.isDone) emptyList() else CalibrationTargets.wireframe(targets[s.index], lens, frame.width, frame.height)
        val title = if (s.isDone) "全 ${targets.size} か所 完了" else "${s.index + 1}/${targets.size}  ${targets[s.index].label}"
        show(Overlay(preview(frame), frame.width, frame.height, shown, seen?.outline,
            step is Step.Holding || step is Step.Taken, (step as? Step.Holding)?.progress ?: 0.0, title, hint))
    }

    private fun lensFor(width: Int, height: Int): CalibrationTargets.Lens =
        drawLens ?: (store.lens(width, height) ?: feed().ownLens ?: CalibrationTargets.Lens.guess(width, height)).also { drawLens = it }

    /** Steps the check: corrected image, the camera's own image, off. */
    fun toggleCheck() = feed().handler.post {
        val c = check
        when {
            c == null -> startCheck()
            c.corrected -> {
                c.corrected = false
                log("確認：補正なしの画像（ずれは歪みを含めた校正値で計算）")
            }
            else -> {
                stopCheck()
                log("確認を終えた")
            }
        }
    }

    private fun startCheck() {
        val (w, h) = size
        if (w == 0) {
            log("カメラがまだ動いていない")
            return
        }
        val lens = store.camera(w, h)
        if (lens == null) {
            log("使える校正値がない（まだ校正していないか、画像の大きさが違う）")
            return
        }
        session = null
        check = LensCheck(lens, detector, log)
        log("確認：歪み補正ありの線画。直線が白い補助線に沿うか、ボードに橙の枠が重なるかを見る")
    }

    private fun stopCheck() {
        check?.close()
        check = null
    }

    fun start() = feed().handler.post {
        stopCheck()
        session = GuideSession(targets.size)
        views.clear()
        drawLens = null
        fitted = false
        viewsFolder = File(feed().root.parentFile, "calibrations/" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()))
        log("ガイド開始：橙の枠にボードを重ねて止めると、自動で次へ進みます")
    }

    fun skip() = feed().handler.post {
        val s = session ?: return@post
        if (s.isDone) return@post
        log("${s.index + 1}/${targets.size} ${targets[s.index].label}：飛ばした")
        s.skip()
        if (s.isDone) fit()
    }

    /** Fits the lens to the views so far and ends the guide. */
    fun finishNow() = feed().handler.post {
        val s = session ?: return@post
        while (!s.isDone) s.skip()
        fit()
    }

    /** On the camera thread: hands a copy of the views to the fitter, once per guide. */
    private fun fit() {
        if (fitted || fitting || fitter.isShutdown) return
        val taken = views.toList()
        val (w, h) = size
        val cameraId = feed().cameraId
        if (taken.size < LensFitter.MIN_VIEWS) {
            log("採用 ${taken.size} 枚では足りない（${LensFitter.MIN_VIEWS} 枚以上）。「始める」でやり直す")
            return
        }
        fitting = true
        fitted = true
        fitter.execute {
            try {
                val fit = LensFitter.fit(taken, w, h)
                val rejected = store.save(fit, cameraId)
                val (fovW, fovH) = fit.fovDeg
                log("校正：誤差 %.2f px（%s）、fx %.1f fy %.1f cx %.1f cy %.1f、画角 %.1f°×%.1f°、%d 枚".format(
                    fit.rmsPx, if (fit.rmsPx < GOOD_RMS) "良好" else "やり直しを勧める", fit.fx, fit.fy, fit.cx, fit.cy, fovW, fovH, fit.views))
                log("歪み k1 k2 p1 p2 k3 = " + fit.distortion.joinToString(" ") { "%+.4f".format(it) })
                log("視野 3×3 の角の数 = " + fit.coverage.toList().chunked(3).joinToString(" / ") { it.joinToString(",") })
                if (rejected != null) log("この結果は使わない（$rejected）。history にだけ残した。「始める」でやり直す")
                else log("保存：${store.file.absolutePath}（ほかのアプリは content://${LensProvider.AUTHORITY}/camera で読める）")
            } catch (e: Exception) {
                log("校正に失敗: $e")
            } finally {
                fitting = false
            }
        }
    }

    /** The frame of a view taken, so a PC can redo the calibration (tools/calibrate_lens.py reads frame_*.jpg). */
    private fun saveView(frame: GreyFrame, index: Int) {
        val dir = viewsFolder ?: return
        runCatching {
            dir.mkdirs()
            val bitmap = greyBitmap(frame, 1)
            FileOutputStream(File(dir, "frame_%05d.jpg".format(index))).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            bitmap.recycle()
        }.onFailure { log("画像の保存に失敗: $it") }
    }

    fun close() {
        fitter.shutdown()
        feed().handler.post { stopCheck() }
    }

    private companion object {
        const val GOOD_RMS = 0.6
        const val PREVIEW_STEP = 2
        /** Detection runs on every frame; the image is shown on every other one. */
        const val PREVIEW_EVERY = 2

        const val OPAQUE = 0xff shl 24
        const val GREY = 0x010101

        fun preview(frame: GreyFrame) = greyBitmap(frame, PREVIEW_STEP)

        /** The grey frame as a bitmap, every [step]-th pixel. */
        fun greyBitmap(frame: GreyFrame, step: Int): Bitmap {
            val w = frame.width / step
            val h = frame.height / step
            val argb = IntArray(w * h)
            for (y in 0 until h) {
                val row = y * step * frame.width
                for (x in 0 until w) {
                    val g = frame.pixels[row + x * step].toInt() and 0xff
                    argb[y * w + x] = OPAQUE or (g * GREY)
                }
            }
            return Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)
        }
    }
}

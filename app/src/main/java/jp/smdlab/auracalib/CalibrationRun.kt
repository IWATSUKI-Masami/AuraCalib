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
    private val head: HeadTracker,
    private val feed: () -> CameraFeed,
    private val show: (Overlay) -> Unit,
    private val log: (String) -> Unit,
    /** A view was taken: the shutter sound and flash, as an ID-card camera does. */
    private val onTaken: () -> Unit,
    /** The check's board for the eyes, in the world; null when the check ends (from the camera thread). */
    private val showInWorld: (WorldBoard?) -> Unit,
) {
    /** The board where the calibrations put it in the world (null: not seen now), and the check's words for it. */
    class WorldBoard(val panelToWorld: Rigid?, val text: String)

    private val detector by lazy { BoardDetector() }
    private val filmDetector by lazy { FilmDetector() }
    private val fitter = Executors.newSingleThreadExecutor()
    /** What the guide asks to be held: the board, or the film (camera thread only, set by [start]). */
    private var sheet = CalibrationTargets.BOARD
    private val targets get() = sheet.targets
    private val finder: SheetFinder get() = if (sheet === CalibrationTargets.FILM) filmDetector else detector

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
    /** The camera-to-head calibration, while it runs (camera thread only). */
    private var eye: EyeRun? = null
    /** The eye calibration the check draws in the world with (null: none, the check stays in the window). */
    private var cameraToHead: Rigid? = null

    /** On the camera thread. */
    fun onFrame(frame: GreyFrame) {
        size = frame.width to frame.height
        frames++
        eye?.let { e ->
            val wanted: (() -> Bitmap)? = if (frames % PREVIEW_EVERY == 0) ({ preview(frame) }) else null
            val shown = runCatching { e.onFrame(frame, wanted) }.getOrElse {
                log("目とカメラに失敗: $it")
                stopEye()
                null
            }
            shown?.let(show)
            return
        }
        check?.let { c ->
            if (frames % PREVIEW_EVERY != 0) return
            val overlay = runCatching { c.onFrame(frame) }.getOrElse {
                log("確認に失敗: $it")
                stopCheck()
                null
            }
            overlay?.let(show)
            showCheckInWorld(c)
            return
        }
        val seen = runCatching { finder.find(frame) }.getOrElse {
            log("検出に失敗: $it")
            null
        }
        val s = session
        if (s == null || s.isDone) {
            if (frames % PREVIEW_EVERY != 0) return
            show(Overlay(preview(frame), frame.width, frame.height, emptyList(), seen?.outline, false, 0.0,
                if (fitting) "計算中…" else "「始める」でガイドを開始",
                if (seen != null) "${sheet.label}が見えています（${seen.imagePx.size} 角）" else "${sheet.label}を見せると青い枠が出ます"))
            return
        }
        val target = targets[s.index]
        val lens = lensFor(frame.width, frame.height)
        val wire = CalibrationTargets.wireframe(target, lens, frame.width, frame.height, sheet)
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
            Step.NoBoard -> "${sheet.label}をカメラに見せる"
            is Step.Off -> when (step.miss) {
                GuideSession.Miss.PLACE -> "${sheet.label}を橙の枠に重ねる"
                GuideSession.Miss.TILT -> "位置は合っている。傾きを橙の枠に合わせる"
                GuideSession.Miss.TOO_NEAR -> "近すぎる。少し離す"
                GuideSession.Miss.TOO_FAR -> "遠すぎる。少し近づける"
                GuideSession.Miss.SAME_AS_LAST -> "前の位置と同じ。次の枠へ動かす"
            }
            is Step.Holding -> "そのまま止める"
            is Step.Taken -> "採用。次の位置へ"
            Step.Done -> "計算中…"
        }
        val shown = if (s.isDone) emptyList() else CalibrationTargets.wireframe(targets[s.index], lens, frame.width, frame.height, sheet)
        val title = if (s.isDone) "全 ${targets.size} か所 完了" else "${s.index + 1}/${targets.size}  ${targets[s.index].label}"
        show(Overlay(preview(frame), frame.width, frame.height, shown, seen?.outline,
            step is Step.Holding || step is Step.Taken, (step as? Step.Holding)?.progress ?: 0.0, title, hint))
    }

    private fun lensFor(width: Int, height: Int): CalibrationTargets.Lens =
        drawLens ?: (store.lens(width, height) ?: feed().ownLens ?: CalibrationTargets.Lens.guess(width, height)).also { drawLens = it }

    /** Starts the camera-to-head calibration, or stops it. */
    fun toggleEye() = feed().handler.post {
        if (eye != null) {
            stopEye()
            log("目とカメラの位置合わせを終えた")
            return@post
        }
        val (w, h) = size
        val lens = if (w == 0) null else store.camera(w, h)
        if (lens == null) {
            log("先にレンズを校正する（使える校正値がない）")
            return@post
        }
        if (head.headToWorld() == null) log("頭の位置がまだ取れていない。取れると進む")
        stopCheck()
        session = null
        eye = EyeRun(lens, detector, head, store, fitter, log, onTaken)
        log("目とカメラの位置合わせ：ボードを壁に貼って動かさず、頭の向きを変えては止める。${EyeSampler.WANTED} 回で計算する")
    }

    private fun stopEye() {
        eye?.close()
        eye = null
    }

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

    /** The check's board in the world, for the eyes: needs the eye calibration and the head now. */
    private fun showCheckInWorld(c: LensCheck) {
        val toHead = cameraToHead ?: return
        val seen = c.lastBoard
        val headToWorld = head.headToWorld()
        val text = when {
            seen == null -> "ボードが見えない"
            headToWorld == null -> "頭の位置が取れていない"
            else -> seen.second.replace("　", "\n")
        }
        val panel = if (seen != null && headToWorld != null) BoardInWorld.panelToWorld(seen.first, toHead, headToWorld) else null
        showInWorld(WorldBoard(panel, text))
    }

    private fun startCheck() {
        stopEye()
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
        cameraToHead = store.cameraToHead()
        log("確認：歪み補正ありの線画。直線が白い補助線に沿うか、ボードに橙の枠が重なるかを見る")
        if (sheet === CalibrationTargets.FILM) log("（ボードとの照合はボードでだけ。フィルムで測ったレンズは、線画の直線で確かめる）")
        log(if (cameraToHead != null) "目で確認：ボードを見ると、校正値で計算した位置に橙のマス目が空間に出る。実物のボードに重なれば合っている"
            else "目とカメラの位置合わせがまだなので、空間には描かない（窓の中だけで確認）")
    }

    private fun stopCheck() {
        if (check != null && cameraToHead != null) showInWorld(null)
        check?.close()
        check = null
        cameraToHead = null
    }

    /** Starts the guide for [with]: the board (the default), or the film. */
    fun start(with: CalibrationTargets.Sheet = CalibrationTargets.BOARD) = feed().handler.post {
        stopCheck()
        stopEye()
        sheet = with
        session = GuideSession(targets.size)
        views.clear()
        drawLens = null
        fitted = false
        // The film's views are marked in the folder's name, so tools/calibrate_lens.py knows what to look for
        val suffix = if (with === CalibrationTargets.FILM) FILM_FOLDER_SUFFIX else ""
        viewsFolder = File(feed().root.parentFile, "calibrations/" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + suffix)
        log("ガイド開始（${with.label}、${targets.size} か所）：橙の枠に${with.label}を重ねて止めると、自動で次へ進みます")
        if (with === CalibrationTargets.FILM) log("フィルムは横向きに持つ。ボードより近く（20〜40 cm）で、頭は止めてフィルムの方を動かす")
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
        eye?.let {
            it.finishNow()
            return@post
        }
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
        val description = sheet.description
        if (taken.size < LensFitter.MIN_VIEWS) {
            log("採用 ${taken.size} 枚では足りない（${LensFitter.MIN_VIEWS} 枚以上）。「始める」でやり直す")
            return
        }
        fitting = true
        fitted = true
        fitter.execute {
            try {
                val fit = LensFitter.fit(taken, w, h)
                val rejected = store.save(fit, cameraId, description)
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
        feed().handler.post {
            stopCheck()
            stopEye()
        }
    }

    companion object {
        private const val GOOD_RMS = 0.6
        const val FILM_FOLDER_SUFFIX = "-film"
        private const val PREVIEW_STEP = 2
        /** Detection runs on every frame; the image is shown on every other one. */
        private const val PREVIEW_EVERY = 2

        private const val OPAQUE = 0xff shl 24
        private const val GREY = 0x010101

        /** The frame as shown under the guides: grey, at half size. */
        fun preview(frame: GreyFrame) = greyBitmap(frame, PREVIEW_STEP)

        /** The grey frame as a bitmap, every [step]-th pixel. */
        private fun greyBitmap(frame: GreyFrame, step: Int): Bitmap {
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

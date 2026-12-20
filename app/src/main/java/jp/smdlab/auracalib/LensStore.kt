package jp.smdlab.auracalib

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The lens measured last, as lens.json in the app's files (served to every app by [LensProvider]).
 * Each measurement is also kept in history/. A lens.json calibrated on a PC
 * (tools/calibrate_lens.py) can be put in place with adb push; the same keys are read.
 *
 *   {
 *     "imageSize": [1280, 720],
 *     "cameraMatrix": [[fx, 0, cx], [0, fy, cy], [0, 0, 1]],
 *     "distortion": [k1, k2, p1, p2, k3],          OpenCV's order
 *     "rmsPx": 0.31, "views": 15, "coverage3x3": [[..], [..], [..]], "fovDeg": [w, h],
 *     "createdMs": 1766200000000, "device": "...", "cameraId": "0", "source": "AuraCalib", "board": "..."
 *   }
 */
class LensStore(context: Context) {

    private val dir = context.getExternalFilesDir(null) ?: context.filesDir
    val file = File(dir, FILE_NAME)
    /** The camera-to-head transform (the eye calibration), see [saveHead]. */
    val headFile = File(dir, HEAD_FILE_NAME)

    fun read(): JSONObject? = runCatching { JSONObject(file.readText()) }.getOrNull()

    fun readHead(): JSONObject? = runCatching { JSONObject(headFile.readText()) }.getOrNull()

    /** The camera-to-head transform last saved (the eye calibration), or null when there is none or it is broken. */
    fun cameraToHead(): Rigid? = runCatching {
        val m = readHead()?.getJSONArray("cameraToHead") ?: return null
        BoardInWorld.rigidOf((0 until m.length()).map { m.getDouble(it) })
    }.getOrNull()

    /**
     * Saves the camera-to-head transform in history, and for every app unless it looks wrong:
     *
     *   {
     *     "cameraToHead": [16 numbers, 4 x 4 row by row, metres],
     *         camera axes as OpenCV's (x right, y down, z ahead) to the head's as Jetpack XR's
     *         ArDevice pose (x right, y up, z back); world = headPose * cameraToHead * camera
     *     "spreadMm": 3.1, "spreadDeg": 0.4, "views": 16,
     *     "eyes": {"left": {"position", "rotationXyzw", "fovDeg"}, "right": {...}},   relative to the head
     *     "lensCreatedMs": ..., "createdMs": ..., "device": "...", "source": "AuraCalib"
     *   }
     *
     * Returns why it was not used, or null.
     */
    fun saveHead(fit: EyeFit, eyes: JSONObject?): String? {
        val now = System.currentTimeMillis()
        // JSON refuses NaN and infinities; such a fit is kept (as null) only to say why it was not used
        fun number(v: Double): Any = if (v.isFinite()) v else JSONObject.NULL
        val json = JSONObject().apply {
            put("cameraToHead", JSONArray(fit.cameraToHead.matrix4().map(::number)))
            put("spreadMm", number(fit.spreadMm))
            put("spreadDeg", number(fit.spreadDeg))
            put("secondTurnDeg", number(fit.secondTurnDeg))
            put("views", fit.views)
            put("eyes", eyes ?: JSONObject.NULL)
            put("lensCreatedMs", read()?.optLong("createdMs") ?: JSONObject.NULL)
            put("createdMs", now)
            put("device", Build.MODEL)
            put("source", "AuraCalib")
        }
        val problem = EyeFit.problem(fit)
        problem?.let { json.put("rejected", it) }
        writeAtomically(json, headFile, "head", now, accept = problem == null)
        return problem
    }

    /** Keeps [json] in history/, and as [target] when [accept] (atomically: a reader never sees half a file). */
    private fun writeAtomically(json: JSONObject, target: File, prefix: String, now: Long, accept: Boolean) {
        val text = json.toString(2)
        File(dir, "history").apply { mkdirs() }
            .resolve("$prefix-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))}.json").writeText(text)
        if (!accept) return
        val tmp = File(dir, "${target.name}.tmp")
        tmp.writeText(text)
        check(tmp.renameTo(target)) { "could not replace $target" }
    }

    /** The lens last saved, for drawing the targets: if its frames are of [width] x [height]'s shape and it is sane. */
    fun lens(width: Int, height: Int): CalibrationTargets.Lens? =
        camera(width, height)?.let { CalibrationTargets.Lens(it.fx, it.fy, it.cx, it.cy) }

    /**
     * The lens last saved, with its distortion, in pixels of [width] x [height] frames: null when there is
     * none, its frames are of another shape, or it looks wrong.
     */
    fun camera(width: Int, height: Int): CameraLens? {
        val json = read() ?: return null
        return runCatching {
            val size = json.getJSONArray("imageSize")
            val k = json.getJSONArray("cameraMatrix")
            val scale = width / size.getDouble(0)
            if (kotlin.math.abs(size.getDouble(1) * scale - height) > 1) return null
            // A flat list, or one row of it as numpy may write it; none means no distortion. Terms past k3 are not used.
            val d = json.optJSONArray("distortion")?.let { it.optJSONArray(0) ?: it }
            val distortion = DoubleArray(CameraLens.DISTORTION_TERMS) { if (d != null && it < d.length()) d.getDouble(it) else 0.0 }
            if (distortion.any { !it.isFinite() }) return null
            CameraLens(width, height,
                k.getJSONArray(0).getDouble(0) * scale, k.getJSONArray(1).getDouble(1) * scale,
                k.getJSONArray(0).getDouble(2) * scale, k.getJSONArray(1).getDouble(2) * scale, distortion,
            ).takeIf { problem(it.fx, it.fy, it.cx, it.cy, width, height, 0.0) == null }
        }.getOrNull()
    }

    /**
     * Saves [fit] in history, and as the lens for every app (atomically: a reader never sees half a
     * file) unless it looks wrong; then the lens in use stays. Returns why it was not used, or null.
     */
    fun save(fit: LensFit, cameraId: String?): String? {
        val now = System.currentTimeMillis()
        val json = JSONObject().apply {
            put("imageSize", JSONArray(listOf(fit.width, fit.height)))
            put("cameraMatrix", JSONArray(listOf(
                JSONArray(listOf(fit.fx, 0.0, fit.cx)),
                JSONArray(listOf(0.0, fit.fy, fit.cy)),
                JSONArray(listOf(0.0, 0.0, 1.0)),
            )))
            put("distortion", JSONArray(fit.distortion.toList()))
            put("rmsPx", fit.rmsPx)
            put("views", fit.views)
            put("coverage3x3", JSONArray((0 until 3).map { r -> JSONArray((0 until 3).map { c -> fit.coverage[r * 3 + c] }) }))
            put("fovDeg", JSONArray(listOf(fit.fovDeg.first, fit.fovDeg.second)))
            put("createdMs", now)
            put("device", Build.MODEL)
            put("cameraId", cameraId ?: JSONObject.NULL)
            put("source", "AuraCalib")
            put("board", "TekkyuAR ChArUco 7x5, 33 mm squares, DICT_5X5_100")
        }
        val problem = problem(fit.fx, fit.fy, fit.cx, fit.cy, fit.width, fit.height, fit.rmsPx)
        problem?.let { json.put("rejected", it) }
        writeAtomically(json, file, "lens", now, accept = problem == null)
        return problem
    }

    companion object {
        const val FILE_NAME = "lens.json"
        const val HEAD_FILE_NAME = "camera_to_head.json"
        const val MAX_RMS_PX = 2.0
        /** For 1280 px across: about 130 to 30 degrees. */
        private const val MIN_F_PER_WIDTH = 0.15
        private const val MAX_F_PER_WIDTH = 2.5
        /** How far the image centre may be from the frame's middle, as a share of its size. */
        private const val MAX_CENTRE_OFF = 0.15

        /** Why a lens looks wrong for [width] x [height] frames, or null when it looks right. */
        fun problem(fx: Double, fy: Double, cx: Double, cy: Double, width: Int, height: Int, rmsPx: Double): String? = when {
            listOf(fx, fy, cx, cy, rmsPx).any { !it.isFinite() } -> "値が数でない"
            rmsPx > MAX_RMS_PX -> "誤差 %.2f px が大きすぎる".format(rmsPx)
            fx !in width * MIN_F_PER_WIDTH..width * MAX_F_PER_WIDTH || fy !in width * MIN_F_PER_WIDTH..width * MAX_F_PER_WIDTH ->
                "焦点距離 %.0f / %.0f px があり得ない".format(fx, fy)
            kotlin.math.abs(cx - width / 2.0) > width * MAX_CENTRE_OFF || kotlin.math.abs(cy - height / 2.0) > height * MAX_CENTRE_OFF ->
                "画像の中心 (%.0f, %.0f) が真ん中から離れすぎ".format(cx, cy)
            else -> null
        }
    }
}

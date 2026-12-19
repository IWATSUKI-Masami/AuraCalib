package jp.smdlab.auracalib

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor

/** One camera frame in grey (the Y plane, packed), handed to [CameraFeed]'s listener on the camera thread. */
class GreyFrame(val width: Int, val height: Int, val pixels: ByteArray, val nanos: Long)

/**
 * The glasses' camera (the first not facing the user, as TekkyuAR picks it), 1280 x 720, with the
 * camera's own distortion correction off where it allows. Every frame goes to [onFrame] in grey.
 * While recording, a JPEG every [INTERVAL_MS] goes to <app files>/captures/<time>/frame_00012.jpg
 * with frames.csv, results.csv (exposure, focus, correction per frame) and camera_info.json.
 *
 * Every state change runs on the camera thread; other threads only post to it.
 */
class CameraFeed(
    context: Context,
    private val log: (String) -> Unit,
    private val onFrame: (GreyFrame) -> Unit,
) {
    private enum class State { IDLE, OPENING, RUNNING }

    private val manager = context.getSystemService(CameraManager::class.java)
    val root = File(context.getExternalFilesDir(null), "captures")
    private val thread = HandlerThread("camera").apply { start() }
    val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }

    @Volatile private var state = State.IDLE
    /** Bumped by every stop, so callbacks of an earlier start close what they bring and do nothing else. */
    private var generation = 0
    private var closing = false

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var grey = ByteArray(0)

    @Volatile var cameraId: String? = null
        private set
    /** The camera's own idea of its lens, for the frames' size, if it says. */
    @Volatile var ownLens: CalibrationTargets.Lens? = null
        private set

    private var recording: Recording? = null
    val isRecording: Boolean get() = recording != null

    private class Recording(val folder: File, val frames: FileOutputStream, val results: FileOutputStream) {
        var saved = 0
        var lastSavedNanos = 0L
        fun close() {
            runCatching { frames.close() }
            runCatching { results.close() }
        }
    }

    fun start() {
        handler.post { if (state == State.IDLE && !closing) begin() }
    }

    fun stop() {
        handler.post { if (state != State.IDLE) end("stopped") }
    }

    fun toggleRecording() {
        handler.post {
            val r = recording
            if (r != null) {
                recording = null
                r.close()
                log("録画を止めた：${r.saved} 枚（${r.folder.name}）")
            } else {
                startRecording()
            }
        }
    }

    private fun startRecording() {
        try {
            val dir = File(root, SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())).apply { mkdirs() }
            runCatching { writeInfo(dir) }.onFailure { log("カメラ情報: $it") }
            val frames = FileOutputStream(File(dir, "frames.csv")).apply { write("file,sensor_ns,width,height\n".toByteArray()) }
            val results = FileOutputStream(File(dir, "results.csv")).apply {
                write("sensor_ns,exposure_ns,iso,focus_diopters,focal_mm,af_mode,distortion_mode\n".toByteArray())
            }
            recording = Recording(dir, frames, results)
            log("録画中：${dir.absolutePath}")
        } catch (e: Exception) {
            log("録画を始められない: $e")
        }
    }

    /** Writes every camera's own calibration (if it has one) to [dir]/camera_info.json. */
    fun writeInfo(dir: File) {
        val all = JSONArray()
        for (id in manager.cameraIdList) {
            all.put(runCatching { describe(id, manager.getCameraCharacteristics(id)) }
                .getOrElse { JSONObject().put("id", id).put("error", it.toString()) })
        }
        dir.mkdirs()
        File(dir, "camera_info.json").writeText(JSONObject().put("cameras", all).put("chosen", cameraId ?: JSONObject.NULL).toString(2))
    }

    private fun describe(id: String, c: CameraCharacteristics) = JSONObject().apply {
        put("id", id)
        put("facing", when (c.get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_FRONT -> "front"
            CameraCharacteristics.LENS_FACING_BACK -> "back"
            CameraCharacteristics.LENS_FACING_EXTERNAL -> "external"
            else -> "unknown"
        })
        // fx, fy, cx, cy, skew in pixels of the pre-correction active array
        c.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)?.let { put("intrinsics", it.toJson()) }
        // k1, k2, k3, p1, p2 (Brown model)
        c.get(CameraCharacteristics.LENS_DISTORTION)?.let { put("distortion", it.toJson()) }
        c.get(CameraCharacteristics.LENS_POSE_TRANSLATION)?.let { put("poseTranslation", it.toJson()) }
        c.get(CameraCharacteristics.LENS_POSE_ROTATION)?.let { put("poseRotation", it.toJson()) }
        c.get(CameraCharacteristics.LENS_POSE_REFERENCE)?.let { put("poseReference", it) }
        c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { put("activeArray", it.toJson()) }
        c.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)?.let { put("preCorrectionArray", it.toJson()) }
        c.get(CameraCharacteristics.SENSOR_ORIENTATION)?.let { put("sensorOrientation", it) }
        c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.let { put("focalLengthsMm", it.toJson()) }
        c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.let { put("afModes", JSONArray(it.toList())) }
        c.get(CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES)?.let { put("distortionCorrectionModes", JSONArray(it.toList())) }
        c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888)
            ?.let { sizes -> put("yuvSizes", JSONArray(sizes.map { "${it.width}x${it.height}" })) }
    }

    private fun chooseCamera(): String? = manager.cameraIdList.firstOrNull {
        manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_FRONT
    } ?: manager.cameraIdList.firstOrNull()

    /** The camera's intrinsics moved from its sensor array to [size] (the middle of the array at that shape, scaled). */
    private fun ownLens(c: CameraCharacteristics, size: Size): CalibrationTargets.Lens? {
        val k = c.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION) ?: return null
        val array = c.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)
            ?: c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return null
        if (k.size < 4 || k.take(4).any { !it.isFinite() } || k[0] <= 0f) return null  // all zero: not calibrated
        val aw = array.width().toDouble()
        val ah = array.height().toDouble()
        val (cw, ch) = if (aw / ah > size.width.toDouble() / size.height) ah * size.width / size.height to ah else aw to aw * size.height / size.width
        val ox = (aw - cw) / 2
        val oy = (ah - ch) / 2
        val s = size.width / cw
        return CalibrationTargets.Lens(k[0] * s, k[1] * s, (k[2] - ox) * s, (k[3] - oy) * s)
    }

    @SuppressLint("MissingPermission")
    private fun begin() {
        try {
            val id = chooseCamera() ?: return log("カメラが見つからない")
            val characteristics = manager.getCameraCharacteristics(id)
            val size = pickSize(characteristics)
            cameraId = id
            ownLens = ownLens(characteristics, size)
            state = State.OPENING
            val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 4)
            r.setOnImageAvailableListener({ onImage(it) }, handler)
            reader = r
            val mine = generation
            manager.openCamera(id, executor, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (mine != generation) return drop(camera)
                    device = camera
                    state = State.RUNNING
                    try {
                        startSession(characteristics, camera, r)
                        log("カメラ $id：${size.width}×${size.height}" + if (ownLens != null) "（カメラ自身の校正値あり）" else "")
                    } catch (e: Exception) {
                        end("セッション: $e")
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    if (mine != generation) return drop(camera)
                    camera.close()
                    end("切断された")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    if (mine != generation) return drop(camera)
                    camera.close()
                    end("エラー $error")
                }
            })
        } catch (e: Exception) {
            end("開けない: $e")
        }
    }

    /** A camera opened for a start that was stopped since. */
    private fun drop(camera: CameraDevice) {
        camera.close()
        if (closing) thread.quitSafely()
    }

    private fun pickSize(c: CameraCharacteristics): Size {
        val sizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
        return sizes.firstOrNull { it.width == WIDTH && it.height == HEIGHT }
            ?: sizes.minByOrNull { kotlin.math.abs(it.width * it.height - WIDTH * HEIGHT) }
            ?: Size(WIDTH, HEIGHT)
    }

    private fun startSession(c: CameraCharacteristics, camera: CameraDevice, r: ImageReader) {
        val canTurnOffCorrection = c.get(CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES)
            ?.contains(CameraCharacteristics.DISTORTION_CORRECTION_MODE_OFF) == true
        val mine = generation
        val config = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(r.surface)), executor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (mine != generation) return s.close()
                    session = s
                    try {
                        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(r.surface)
                            // Calibration wants the raw lens; results.csv says what the camera really did
                            if (canTurnOffCorrection) {
                                set(CaptureRequest.DISTORTION_CORRECTION_MODE, CaptureRequest.DISTORTION_CORRECTION_MODE_OFF)
                            }
                        }.build()
                        s.setRepeatingRequest(request, object : CameraCaptureSession.CaptureCallback() {
                            override fun onCaptureCompleted(s: CameraCaptureSession, q: CaptureRequest, result: TotalCaptureResult) {
                                if (mine == generation) record(result)
                            }
                        }, handler)
                        if (!canTurnOffCorrection) log("このカメラは自身の歪み補正を切れない（results.csv で確認）")
                    } catch (e: Exception) {
                        end("セッション: $e")
                    }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (mine == generation) end("セッションを作れない")
                }
            })
        camera.createCaptureSession(config)
    }

    private fun record(result: TotalCaptureResult) {
        val out = recording?.results ?: return
        val line = listOf(
            result.get(CaptureResult.SENSOR_TIMESTAMP),
            result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
            result.get(CaptureResult.SENSOR_SENSITIVITY),
            result.get(CaptureResult.LENS_FOCUS_DISTANCE),
            result.get(CaptureResult.LENS_FOCAL_LENGTH),
            result.get(CaptureResult.CONTROL_AF_MODE),
            result.get(CaptureResult.DISTORTION_CORRECTION_MODE),
        ).joinToString(",") { it?.toString() ?: "" }
        runCatching { out.write("$line\n".toByteArray()) }
    }

    private fun onImage(r: ImageReader) {
        try {
            val image = r.acquireLatestImage() ?: return
            image.use {
                saveIfRecording(it)
                val frame = GreyFrame(it.width, it.height, greyOf(it), it.timestamp)
                try {
                    onFrame(frame)
                } catch (e: Exception) {
                    log("フレームの処理に失敗（続ける）: $e")
                }
            }
        } catch (e: Exception) {
            end("フレームの処理に失敗: $e")
        }
    }

    /** The Y plane, packed; the array is reused, so a listener must not keep it. */
    private fun greyOf(image: Image): ByteArray {
        val w = image.width
        val h = image.height
        if (grey.size != w * h) grey = ByteArray(w * h)
        val y = image.planes[0]
        val buffer = y.buffer
        for (row in 0 until h) {
            if (y.pixelStride == 1) {
                buffer.position(row * y.rowStride)
                buffer.get(grey, row * w, w)
            } else {
                for (col in 0 until w) grey[row * w + col] = buffer.get(row * y.rowStride + col * y.pixelStride)
            }
        }
        return grey
    }

    private fun saveIfRecording(image: Image) {
        val rec = recording ?: return
        val now = image.timestamp
        if (now - rec.lastSavedNanos < INTERVAL_MS * 1_000_000L || rec.saved >= MAX_FRAMES) return
        rec.lastSavedNanos = now
        val name = "frame_%05d.jpg".format(rec.saved)
        FileOutputStream(File(rec.folder, name)).use { out ->
            YuvImage(toNv21(image), ImageFormat.NV21, image.width, image.height, null)
                .compressToJpeg(Rect(0, 0, image.width, image.height), JPEG_QUALITY, out)
        }
        rec.frames.write("$name,$now,${image.width},${image.height}\n".toByteArray())
        rec.saved++
        if (rec.saved % LOG_EVERY == 0) log("録画：${rec.saved} 枚")
        if (rec.saved == MAX_FRAMES) log("録画：$MAX_FRAMES 枚で上限。止めてもう一度始める")
    }

    /** On the camera thread: closes the camera (and a recording) and ignores late callbacks. */
    private fun end(why: String) {
        val wasActive = state != State.IDLE
        generation++
        runCatching { session?.close() }
        runCatching { device?.close() }
        runCatching { reader?.close() }
        recording?.let {
            it.close()
            log("録画を止めた：${it.saved} 枚（${it.folder.name}）")
        }
        recording = null
        session = null
        device = null
        reader = null
        state = State.IDLE
        if (wasActive && why != "stopped") log("カメラ：$why")
    }

    fun close() {
        handler.post {
            val opening = state == State.OPENING
            closing = true
            if (state != State.IDLE) end("stopped")
            // An open under way still calls back; drop() closes that camera, then ends the thread
            if (!opening) thread.quitSafely()
        }
    }

    private companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720
        const val INTERVAL_MS = 200L
        const val MAX_FRAMES = 1500
        const val JPEG_QUALITY = 95
        const val LOG_EVERY = 25
    }
}

/** NV21 bytes (Y, then interleaved V U) from a YUV_420_888 image, whatever its strides. */
private fun toNv21(image: Image): ByteArray {
    val w = image.width
    val h = image.height
    val out = ByteArray(w * h * 3 / 2)
    val y = image.planes[0]
    var pos = 0
    for (row in 0 until h) {
        if (y.pixelStride == 1) {
            y.buffer.position(row * y.rowStride)
            y.buffer.get(out, pos, w)
            pos += w
        } else {
            for (col in 0 until w) out[pos++] = y.buffer.get(row * y.rowStride + col * y.pixelStride)
        }
    }
    val u = image.planes[1]
    val v = image.planes[2]
    for (row in 0 until h / 2) {
        for (col in 0 until w / 2) {
            out[pos++] = v.buffer.get(row * v.rowStride + col * v.pixelStride)
            out[pos++] = u.buffer.get(row * u.rowStride + col * u.pixelStride)
        }
    }
    return out
}

private fun Float.finiteOrNull(): Any = if (isFinite()) toDouble() else JSONObject.NULL

/** NaN would make JSONObject.toString throw, so it becomes null. */
private fun FloatArray.toJson() = JSONArray(map { it.finiteOrNull() })
private fun Rect.toJson() = JSONArray(listOf(left, top, width(), height()))

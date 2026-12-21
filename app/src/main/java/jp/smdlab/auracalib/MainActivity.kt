package jp.smdlab.auracalib

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.MediaActionSound
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import org.opencv.android.OpenCVLoader
import java.util.concurrent.atomic.AtomicReference

/**
 * Measures the glasses' camera lens with TekkyuAR's ChArUco board and keeps it for every app
 * ([LensProvider]). Also records raw camera frames for work on a PC.
 */
class MainActivity : ComponentActivity() {

    private lateinit var guide: GuideView
    private lateinit var logView: TextView
    private val store by lazy { LensStore(this) }
    private val head by lazy { HeadTracker(this, ::log) }
    private val run: CalibrationRun by lazy { CalibrationRun(store, head, { feed }, ::present, ::log, ::shutter, ::presentInWorld) }
    /** Made on the first board shown in the world. */
    private var inWorld: EyeOverlay? = null
    private val feed: CameraFeed by lazy { CameraFeed(this, ::log) { run.onFrame(it) } }
    private var hasOpenCv = false
    private var askedForPermissions = false
    /** The newest overlay not drawn yet: the main thread takes only the newest, so a slow screen never queues frames. */
    private val pending = AtomicReference<Overlay?>(null)

    private fun present(overlay: Overlay) {
        if (pending.getAndSet(overlay) == null) runOnUiThread { pending.getAndSet(null)?.let { guide.overlay = it } }
    }
    /** From the camera thread: the check's board for the eyes (null: the check ended). */
    private fun presentInWorld(board: CalibrationRun.WorldBoard?) = runOnUiThread {
        if (isDestroyed) return@runOnUiThread
        val session = head.xrSession ?: return@runOnUiThread
        if (board == null) {
            inWorld?.hide()
            return@runOnUiThread
        }
        val overlay = inWorld ?: EyeOverlay(this, ::log).also { inWorld = it }
        overlay.show(session, board.panelToWorld, board.text)
    }

    private val sound = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) }

    /** From the camera thread: a view was taken. */
    private fun shutter() {
        sound.play(MediaActionSound.SHUTTER_CLICK)
        runOnUiThread { guide.flash() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hasOpenCv = OpenCVLoader.initLocal()
        setContentView(buildScreen())
        if (!hasOpenCv) log("OpenCV を読み込めない")
        store.read()?.let { log("保存済みの校正：誤差 %.2f px、%s".format(it.optDouble("rmsPx"), store.file.absolutePath)) }
            ?: log("まだ校正していない")
    }

    override fun onResume() {
        super.onResume()
        if (!hasOpenCv) return
        val missing = arrayOf(Manifest.permission.CAMERA, HEAD_TRACKING).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (Manifest.permission.CAMERA !in missing) feed.start()
        if (HEAD_TRACKING !in missing) head.start()
        if (missing.isNotEmpty() && !askedForPermissions) {
            askedForPermissions = true
            requestPermissions(missing.toTypedArray(), CAMERA_REQUEST)
        }
    }

    override fun onPause() {
        head.pause()
        if (hasOpenCv) feed.stop()
        super.onPause()
    }

    override fun onDestroy() {
        sound.release()
        inWorld?.close()
        if (hasOpenCv) {
            // The check is released on the camera thread, so before the thread ends
            run.close()
            feed.close()
        }
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != CAMERA_REQUEST) return
        if (grantResults.isEmpty()) {
            log("許可を取り消した")
            return
        }
        permissions.zip(grantResults.toTypedArray()).forEach { (permission, result) ->
            val granted = result == PackageManager.PERMISSION_GRANTED
            when {
                permission == Manifest.permission.CAMERA && granted -> feed.start()
                permission == HEAD_TRACKING && granted -> head.start()
                else -> log("許可されなかった：$permission（adb shell pm grant jp.smdlab.auracalib $permission）")
            }
        }
    }

    private fun buildScreen(): LinearLayout {
        guide = GuideView(this)
        logView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
        }
        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            setOnClickListener { if (hasOpenCv) onClick() }
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(button("始める") { run.start() })
            addView(button("フィルムで始める") { run.start(CalibrationTargets.FILM) })
            addView(button("この位置を飛ばす") { run.skip() })
            addView(button("ここまでで計算") { run.finishNow() })
            addView(button("確認") { run.toggleCheck() })
            addView(button("目の位置合わせ") { run.toggleEye() })
            addView(button("生画像の録画") { feed.toggleRecording() })
            addView(button("カメラ情報") {
                feed.handler.post { runCatching { feed.writeInfo(feed.root) }.onSuccess { log("カメラ情報：${feed.root}/camera_info.json") } }
            })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(guide, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 3f))
            addView(buttons)
            addView(ScrollView(context).apply { addView(logView) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    fun log(message: String) {
        Log.i(TAG, message)
        runOnUiThread {
            logView.text = (logView.text.toString().lines().takeLast(MAX_LOG_LINES - 1) + message).joinToString("\n")
        }
    }

    private companion object {
        const val TAG = "AuraCalib"
        const val MAX_LOG_LINES = 40
        const val CAMERA_REQUEST = 1
        /** Android XR's permission for the head's pose. */
        const val HEAD_TRACKING = "android.permission.HEAD_TRACKING"
    }
}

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
    private val run: CalibrationRun by lazy { CalibrationRun(store, { feed }, ::present, ::log, ::shutter) }
    private val feed: CameraFeed by lazy { CameraFeed(this, ::log) { run.onFrame(it) } }
    private var hasOpenCv = false
    private var askedForCamera = false
    /** The newest overlay not drawn yet: the main thread takes only the newest, so a slow screen never queues frames. */
    private val pending = AtomicReference<Overlay?>(null)

    private fun present(overlay: Overlay) {
        if (pending.getAndSet(overlay) == null) runOnUiThread { pending.getAndSet(null)?.let { guide.overlay = it } }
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
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) feed.start()
        else if (!askedForCamera) {
            askedForCamera = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_REQUEST)
        }
    }

    override fun onPause() {
        if (hasOpenCv) feed.stop()
        super.onPause()
    }

    override fun onDestroy() {
        sound.release()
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
        when (grantResults.firstOrNull()) {
            PackageManager.PERMISSION_GRANTED -> feed.start()
            null -> log("カメラの許可を取り消した")
            else -> log("カメラを許可されなかった（adb shell pm grant jp.smdlab.auracalib android.permission.CAMERA）")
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
            addView(button("この位置を飛ばす") { run.skip() })
            addView(button("ここまでで計算") { run.finishNow() })
            addView(button("確認") { run.toggleCheck() })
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
    }
}

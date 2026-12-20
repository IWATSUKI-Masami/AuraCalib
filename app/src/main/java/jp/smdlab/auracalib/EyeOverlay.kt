package jp.smdlab.auracalib

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.scene
import jp.smdlab.auracalib.CalibrationTargets.BOARD_COLUMNS
import jp.smdlab.auracalib.CalibrationTargets.BOARD_ROWS
import jp.smdlab.auracalib.CalibrationTargets.SQUARE_MM

/**
 * The check seen with the eyes: the board's squares drawn in the world where the calibrations put the
 * board, so through the glasses they lie on the real board when the lens, the eye calibration and the
 * tracking are right. The numbers of the check are written above it. Main thread only.
 */
class EyeOverlay(private val context: Context, private val log: (String) -> Unit) {

    private var panel: PanelEntity? = null
    private val ghost = BoardGhost(context)
    private var lastShownMs = 0L
    /** After [close], nothing is drawn again (a frame posted before may still arrive). */
    private var closed = false

    /** The board's panel in the world (from [BoardInWorld.panelToWorld]), or null when no board is seen now. */
    fun show(session: Session, panelToWorld: Rigid?, text: String) {
        if (closed) return
        val now = SystemClock.uptimeMillis()
        val p = panel ?: create(session) ?: return
        ghost.text = text
        if (panelToWorld == null) {
            // Kept a moment: a board lost for a frame or two should not blink
            if (now - lastShownMs > KEEP_MS) p.setEnabled(false)
            return
        }
        lastShownMs = now
        val q = BoardInWorld.quaternion(panelToWorld.rotation)
        val t = panelToWorld.translation
        val inPerception = Pose(Vector3(t[0].toFloat(), t[1].toFloat(), t[2].toFloat()),
            Quaternion(q[0].toFloat(), q[1].toFloat(), q[2].toFloat(), q[3].toFloat()))
        // The tracking's poses are in perception space; the panel hangs in the activity space
        val scene = session.scene
        p.setPose(scene.perceptionSpace.transformPoseTo(inPerception, scene.activitySpace))
        p.setEnabled(true)
    }

    fun hide() {
        panel?.setEnabled(false)
    }

    fun close() {
        closed = true
        panel?.let { runCatching { it.dispose() }.onFailure { e -> log("空間のボードを消せない: $e") } }
        panel = null
    }

    private fun create(session: Session): PanelEntity? = runCatching {
        PanelEntity.create(session, ghost, IntSize2d(BoardGhost.WIDTH_PX, BoardGhost.HEIGHT_PX), "board in the world").apply {
            parent = session.scene.activitySpace
            // AURA sizes a panel by its pixels (about 2550 px/m) whatever size is asked: scaled to the board's true size
            val wantedM = (BoardGhost.WIDTH_MM / BoardInWorld.MM_PER_M).toFloat()
            val shownM = size.width
            if (shownM > 0f) setScale(wantedM / shownM)
            setEnabled(false)
            log("空間のボード：%.3f x %.3f m を %.2f 倍して幅 %.3f m（ボードの実寸）".format(size.width, size.height, getScale(), wantedM))
        }
    }.onFailure { log("空間に描けない（全空間になっているか）: $it") }.getOrNull()?.also { panel = it }

    /** The board's squares at full size with a margin, the text above; the rest is clear (the real world shows). */
    private class BoardGhost(context: Context) : View(context) {
        var text = ""
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }
        private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(255, 150, 0)
            style = Paint.Style.STROKE
            strokeWidth = OUTLINE_MM * PX_PER_MM
        }
        private val inner = Paint(outline).apply { strokeWidth = LINE_MM * PX_PER_MM }
        private val writing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = TEXT_MM * PX_PER_MM
            textAlign = Paint.Align.CENTER
        }

        init {
            setBackgroundColor(Color.TRANSPARENT)
        }

        override fun onDraw(canvas: Canvas) {
            val left = (WIDTH_MM - BOARD_W_MM).toFloat() / 2 * PX_PER_MM
            val top = (HEIGHT_MM - BOARD_H_MM).toFloat() / 2 * PX_PER_MM
            val square = SQUARE_MM.toFloat() * PX_PER_MM
            for (c in 1 until BOARD_COLUMNS) canvas.drawLine(left + c * square, top, left + c * square, top + BOARD_ROWS * square, inner)
            for (r in 1 until BOARD_ROWS) canvas.drawLine(left, top + r * square, left + BOARD_COLUMNS * square, top + r * square, inner)
            canvas.drawRect(left, top, left + BOARD_COLUMNS * square, top + BOARD_ROWS * square, outline)
            text.lines().forEachIndexed { i, line ->
                canvas.drawText(line, WIDTH_PX / 2f, (i + 1) * writing.textSize * LINE_SPACING, writing)
            }
        }

        companion object {
            const val PX_PER_MM = 4
            val BOARD_W_MM = BOARD_COLUMNS * SQUARE_MM
            val BOARD_H_MM = BOARD_ROWS * SQUARE_MM
            /** Room around the board for the outline, and above and below it for the text (kept even, so the board is centred). */
            val WIDTH_MM = BOARD_W_MM + 2 * SIDE_MM
            val HEIGHT_MM = BOARD_H_MM + 2 * TEXT_ROOM_MM
            val WIDTH_PX = (WIDTH_MM * PX_PER_MM).toInt()
            val HEIGHT_PX = (HEIGHT_MM * PX_PER_MM).toInt()
            private const val SIDE_MM = 10.0
            private const val TEXT_ROOM_MM = 45.0
            private const val TEXT_MM = 12f
            private const val LINE_SPACING = 1.25f
            private const val OUTLINE_MM = 2.5f
            private const val LINE_MM = 1f
        }
    }

    private companion object {
        const val KEEP_MS = 1000L
    }
}

package jp.smdlab.auracalib

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import jp.smdlab.auracalib.CalibrationTargets.Point
import kotlin.math.min

/** What the guide shows for one frame (built on the camera thread, drawn on the main thread). */
class Overlay(
    val preview: Bitmap,
    /** The camera frame's size; the shapes below are in its pixels. */
    val frameWidth: Int,
    val frameHeight: Int,
    /** The target's board, grid lines with the outline first; empty when no guide runs. */
    val wireframe: List<Pair<Point, Point>>,
    /** The board seen, four corners, or null. */
    val seen: List<Point>?,
    val onTarget: Boolean,
    /** 0..1 of the hold on the target. */
    val hold: Double,
    val title: String,
    val hint: String,
    /** Thin straight lines across the frame, to hold the image's edges against (the check). */
    val guides: List<Pair<Point, Point>> = emptyList(),
    /** How many of the first [wireframe] lines are its outline, drawn thicker. */
    val outlineSegments: Int = 4,
)

/**
 * The camera image with the place to hold the board drawn over it as a wireframe (orange), and the
 * board the camera sees (blue, green when it lies on the target). Look here and move the board
 * until the two match: the board then sits where the calibration needs a view.
 */
class GuideView(context: Context) : View(context) {

    var overlay: Overlay? = null
        set(value) {
            field = value
            invalidate()
        }

    private val target = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ORANGE; style = Paint.Style.STROKE }
    private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(140, 255, 255, 255); strokeWidth = 2f }
    private val seen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 40f }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 28f }
    private val bar = Paint().apply { color = GREEN }
    private val shade = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val frameRect = RectF()
    private val flashPaint = Paint().apply { color = Color.WHITE }
    private var flashStartMs = 0L

    /** A white flash over the camera image, fading out: a view was taken. */
    fun flash() {
        flashStartMs = SystemClock.uptimeMillis()
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val o = overlay ?: return
        // Fit the frame in the view, keeping its shape
        val scale = min(width.toFloat() / o.frameWidth, height.toFloat() / o.frameHeight)
        val left = (width - o.frameWidth * scale) / 2
        val top = (height - o.frameHeight * scale) / 2
        frameRect.set(left, top, left + o.frameWidth * scale, top + o.frameHeight * scale)
        canvas.drawBitmap(o.preview, null, frameRect, null)
        fun x(p: Point) = left + p.x.toFloat() * scale
        fun y(p: Point) = top + p.y.toFloat() * scale

        for ((a, b) in o.guides) canvas.drawLine(x(a), y(a), x(b), y(b), guide)
        o.wireframe.forEachIndexed { i, (a, b) ->
            target.strokeWidth = if (i < o.outlineSegments) 6f else 2f
            canvas.drawLine(x(a), y(a), x(b), y(b), target)
        }
        o.seen?.let { corners ->
            seen.color = if (o.onTarget) GREEN else BLUE
            val path = Path().apply {
                moveTo(x(corners[0]), y(corners[0]))
                for (c in corners.drop(1)) lineTo(x(c), y(c))
                close()
            }
            canvas.drawPath(path, seen)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), 120f, shade)
        canvas.drawText(o.title, 24f, 52f, text)
        canvas.drawText(o.hint, 24f, 98f, small)
        if (o.hold > 0) canvas.drawRect(0f, 114f, (width * o.hold).toFloat(), 120f, bar)
        drawFlash(canvas)
    }

    private fun drawFlash(canvas: Canvas) {
        val age = SystemClock.uptimeMillis() - flashStartMs
        if (age >= FLASH_MS) return
        flashPaint.alpha = (FLASH_ALPHA * (1 - age.toFloat() / FLASH_MS)).toInt()
        canvas.drawRect(frameRect, flashPaint)
        postInvalidateOnAnimation()
    }

    private companion object {
        val ORANGE = Color.rgb(255, 140, 0)
        val GREEN = Color.rgb(60, 220, 90)
        val BLUE = Color.rgb(80, 170, 255)
        const val FLASH_MS = 300L
        const val FLASH_ALPHA = 230
    }
}

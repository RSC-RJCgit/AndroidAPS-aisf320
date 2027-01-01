package app.aaps.plugins.main.general.overview.graphData

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The day navigator strip, in the style of LoopFollow. It sits above the IOB graph (2027-01-02, per explicit request).
 *
 * It always shows the same 24 hours and never scrolls or zooms itself, so it is a map of the day rather than another graph.
 * The background is black in both themes and the low and high marks are two faint lines, which is the look the strip is
 * asked to have. A light band marks the part of the day the main graph shows. A tap, or the release of a sideways drag,
 * moves the main graph to that time.
 *
 * This is a plain [View] and not a GraphView panel like graph 5, because none of what it draws is a GraphView series: the
 * band and the touch handling are the whole point of the strip, and a GraphView would have to carry them as overlays
 * anyway. It holds no data of its own and reads nothing; [update] is given everything it draws, so the only work here is
 * the drawing itself.
 *
 * The 4.0 app draws the same strip in Compose (`Nav24hGraphCompose`), below the IOB graph and with layers for insulin,
 * carbs, IOB and basal. This one keeps to glucose, because the 3426 app has no ready series for those over a whole day and
 * the extra queries would cost more than the strip is worth.
 */
class DayNavStripView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /** One glucose reading, with its value in the user's own units, the same units as the marks. */
    data class Reading(val timestamp: Long, val value: Double)

    /** Called with the time the touch landed on, once the touch is released. */
    var onPick: ((Long) -> Unit)? = null

    private var rangeStart = 0L
    private var rangeEnd = 0L
    private var readings: List<Reading> = emptyList()
    private var lowMark = 0.0
    private var highMark = 0.0
    private var windowFrom = 0L
    private var windowTo = 0L
    private var nowTime = 0L

    private var lowColor = Color.RED
    private var inRangeColor = Color.WHITE
    private var highColor = Color.YELLOW
    private var markColor = Color.GRAY

    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val backgroundPaint = Paint().apply { color = Color.BLACK }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = density }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bandFillPaint = Paint().apply { color = Color.argb(46, 255, 255, 255) }
    private val bandEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val nowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = density
    }
    private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(160, 255, 255, 255)
        strokeWidth = density * 2f
    }

    /** Where the finger is during a sideways drag, so the strip answers the drag without loading anything. */
    private var previewX: Float? = null
    private var downX = 0f
    private var downY = 0f

    /** Latched once the gesture is known: null while it is still undecided, true to pick, false to leave it to the parent. */
    private var picking: Boolean? = null

    /** The colours the strip draws glucose and the marks in. White for in range, because the background is always black. */
    fun setColors(low: Int, high: Int, mark: Int) {
        lowColor = low
        highColor = high
        markColor = mark
    }

    /**
     * Everything the strip draws, in one call, so it redraws once per overview update.
     *
     * [values] and the two marks are all in the user's own units. [windowFrom] and [windowTo] are the part of the day the
     * main graph shows, which becomes the band.
     */
    fun update(
        rangeStart: Long,
        rangeEnd: Long,
        values: List<Reading>,
        lowMark: Double,
        highMark: Double,
        windowFrom: Long,
        windowTo: Long,
        now: Long
    ) {
        this.rangeStart = rangeStart
        this.rangeEnd = rangeEnd
        this.readings = values
        this.lowMark = lowMark
        this.highMark = highMark
        this.windowFrom = windowFrom
        this.windowTo = windowTo
        this.nowTime = now
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val span = (rangeEnd - rangeStart).toDouble()
        if (span <= 0.0) return

        canvas.drawRect(0f, 0f, w, h, backgroundPaint)

        fun x(timestamp: Long): Float = ((timestamp - rangeStart) / span).toFloat() * w

        // The same scale rule as the main graph: both marks are in view even when no reading reaches them.
        val yMax = maxOf(readings.maxOfOrNull { it.value } ?: highMark, highMark)
        val yMin = minOf(readings.minOfOrNull { it.value } ?: lowMark, lowMark)
        val ySpan = (yMax - yMin).takeIf { it > 0.0 } ?: 1.0
        // A small margin top and bottom, so a reading at either mark is not drawn half outside the strip.
        val inset = density * 2f
        fun y(value: Double): Float = (h - inset - ((value - yMin) / ySpan).toFloat() * (h - 2 * inset))

        markPaint.color = markColor
        markPaint.alpha = 115
        listOf(lowMark, highMark).forEach { mark ->
            val py = y(mark)
            canvas.drawLine(0f, py, w, py, markPaint)
        }

        val dotRadius = density * 1.2f
        readings.forEach { reading ->
            if (reading.timestamp < rangeStart || reading.timestamp > rangeEnd) return@forEach
            dotPaint.color = when {
                reading.value < lowMark  -> lowColor
                reading.value > highMark -> highColor
                else                     -> inRangeColor
            }
            canvas.drawCircle(x(reading.timestamp), y(reading.value), dotRadius, dotPaint)
        }

        val nowX = x(nowTime)
        if (nowX in 0f..w) canvas.drawLine(nowX, 0f, nowX, h, nowPaint)

        // The part of the day the main graph is showing
        if (windowTo > windowFrom) {
            val left = x(windowFrom.coerceIn(rangeStart, rangeEnd))
            val right = x(windowTo.coerceIn(rangeStart, rangeEnd))
            if (right > left) {
                canvas.drawRect(left, 0f, right, h, bandFillPaint)
                canvas.drawRect(left, 0f, right, h, bandEdgePaint)
            }
        }

        previewX?.let { canvas.drawLine(it, 0f, it, h, previewPaint) }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat()
        if (w <= 0f || rangeEnd <= rangeStart) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN                             -> {
                downX = event.x
                downY = event.y
                picking = null
                // The strip has to hold the gesture until it knows it is sideways, or the list it sits in takes it away
                // after a few pixels and a drag along the strip never arrives.
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE                             -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (picking == null && hypot(dx, dy) > slop) {
                    // Sideways is the strip's, up and down belongs to the page it sits in.
                    picking = abs(dx) > abs(dy)
                    if (picking == false) {
                        parent?.requestDisallowInterceptTouchEvent(false)
                        previewX = null
                        invalidate()
                        return false
                    }
                }
                if (picking == true) {
                    // Only a marker moves with the finger. The 4.0 strip moves the graphs themselves on every step of the
                    // drag, which it can afford because its graphs read from flows that are already loaded. Here a move
                    // starts a whole history calculation, so the graphs follow once, on release.
                    previewX = event.x.coerceIn(0f, w)
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP                               -> {
                val picked = picking != false
                previewX = null
                invalidate()
                parent?.requestDisallowInterceptTouchEvent(false)
                if (picked) onPick?.invoke(timeAt(event.x, w))
                picking = null
                return true
            }

            MotionEvent.ACTION_CANCEL                           -> {
                previewX = null
                picking = null
                invalidate()
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return false
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    /** Where on the strip a touch landed, as a time. */
    private fun timeAt(x: Float, w: Float): Long =
        rangeStart + ((x.coerceIn(0f, w) / w).toDouble() * (rangeEnd - rangeStart)).toLong()
}

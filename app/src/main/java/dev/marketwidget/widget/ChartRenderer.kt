package dev.marketwidget.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Chart colours, baked into the bitmap. One set per widget theme. */
data class ChartPalette(
    val up: Int,
    val down: Int,
    /** Line colour when the data is stale (spec: grey it out). */
    val stale: Int,
    val baseline: Int,
    val label: Int,
    /** Alpha (0–255) at the top of the fill gradient under the line. */
    val fillAlpha: Int,
    /** Tapped-point marker: dotted line, and a label in inverse colours so it reads over the chart. */
    val marker: Int,
    val tipBackground: Int,
    val tipText: Int,
    val tipUp: Int,
    val tipDown: Int,
) {
    companion object {
        val Light = ChartPalette(
            up = 0xFF188038.toInt(), down = 0xFFD93025.toInt(), stale = 0xFFAEB2B8.toInt(),
            baseline = 0x99606368.toInt(), label = 0xFF5F6368.toInt(), fillAlpha = 0x40,
            marker = 0xCC5F6368.toInt(), tipBackground = 0xF2303134.toInt(), tipText = 0xFFF1F3F4.toInt(),
            tipUp = 0xFF81C995.toInt(), tipDown = 0xFFF28B82.toInt(),
        )
        val Dark = ChartPalette(
            up = 0xFF81C995.toInt(), down = 0xFFF28B82.toInt(), stale = 0xFF6F7378.toInt(),
            baseline = 0x99A8ACB2.toInt(), label = 0xFFBDC1C6.toInt(), fillAlpha = 0x4C,
            marker = 0xCCBDC1C6.toInt(), tipBackground = 0xF2E8EAED.toInt(), tipText = 0xFF202124.toInt(),
            tipUp = 0xFF188038.toInt(), tipDown = 0xFFD93025.toInt(),
        )

        /**
         * "Follow system": the bitmap is baked once and the launcher can switch light/dark without
         * asking the widget to redraw, so use mid-tones that read on both.
         */
        val Neutral = ChartPalette(
            up = 0xFF34A853.toInt(), down = 0xFFEA4335.toInt(), stale = 0xFF9AA0A6.toInt(),
            baseline = 0x99888888.toInt(), label = 0xFF8E9196.toInt(), fillAlpha = 0x48,
            marker = 0xCC8E9196.toInt(), tipBackground = 0xF2303134.toInt(), tipText = 0xFFF1F3F4.toInt(),
            tipUp = 0xFF81C995.toInt(), tipDown = 0xFFF28B82.toInt(),
        )
    }
}

/** Pure scaling maths, kept apart from drawing so it can be unit-tested on the JVM. */
object ChartGeometry {
    /**
     * Include the previous-close baseline in the vertical range only if that stretches the range
     * by at most this fraction. Otherwise a big gap or jump would squash the day's line into a
     * strip; the baseline is then marked at the chart edge instead.
     */
    const val BASELINE_MAX_STRETCH = 0.25

    enum class BaselineMark { NONE, LINE, ABOVE, BELOW }

    data class YRange(val lo: Double, val hi: Double, val baseline: BaselineMark)

    fun yRange(values: List<Double>, baseline: Double?): YRange {
        var lo = values.min()
        var hi = values.max()
        var mark = BaselineMark.NONE
        if (baseline != null) {
            // A nearly flat line still gets a little room, so a close baseline can join it.
            val span = max(hi - lo, abs(hi) * 0.002)
            val extra = when {
                baseline > hi -> baseline - hi
                baseline < lo -> lo - baseline
                else -> 0.0
            }
            mark = when {
                extra <= span * BASELINE_MAX_STRETCH -> {
                    lo = min(lo, baseline)
                    hi = max(hi, baseline)
                    BaselineMark.LINE
                }
                baseline > hi -> BaselineMark.ABOVE
                else -> BaselineMark.BELOW
            }
        }
        if (hi - lo < 1e-9) {
            val pad = max(abs(hi) * 0.001, 1e-6)
            lo -= pad
            hi += pad
        }
        return YRange(lo, hi, mark)
    }

    /**
     * Horizontal positions in 0..1. With session bounds (1D), by time across the whole session,
     * so a chart at 11:00 ends part-way; otherwise evenly by index (overnight gaps collapse).
     */
    fun xFractions(times: List<Long>, sessionStart: Long?, sessionEnd: Long?): List<Double> {
        if (times.isEmpty()) return emptyList()
        if (sessionStart != null && sessionEnd != null && sessionEnd > sessionStart) {
            val span = (sessionEnd - sessionStart).toDouble()
            return times.map { ((it - sessionStart) / span).coerceIn(0.0, 1.0) }
        }
        val last = (times.size - 1).coerceAtLeast(1)
        return times.indices.map { it.toDouble() / last }
    }

    /**
     * Index of the point drawn nearest to [x] (0..1 across the chart). Past the end of a 1D line
     * that stops part-way through the session, that is the last point.
     */
    fun nearestIndex(xs: List<Double>, x: Double): Int {
        var best = 0
        for (i in 1 until xs.size) if (abs(xs[i] - x) < abs(xs[best] - x)) best = i
        return best
    }
}

/** What to draw for a tapped point: which point, and its label (already formatted). */
data class ProbeMark(val index: Int, val value: String, val change: String, val up: Boolean, val time: String)

/**
 * Draws a price line into a Bitmap, since Glance has no canvas. Bitmaps are sized to the layout's
 * pixel size and capped, because RemoteViews limits total bitmap memory across all layouts.
 */
object ChartRenderer {
    /** Per-bitmap cap. Eight responsive layouts stay well under the RemoteViews budget. */
    private const val MAX_BYTES = 2_000_000

    fun render(
        times: List<Long>,
        values: List<Double>,
        baseline: Double?,
        sessionStart: Long?,
        sessionEnd: Long?,
        widthPx: Int,
        heightPx: Int,
        density: Float,
        lineColor: Int,
        palette: ChartPalette,
        /** Shown at the edge when the baseline is outside the drawn range, e.g. "prev 64.84". */
        baselineLabel: String?,
        probe: ProbeMark? = null,
    ): Bitmap {
        var w = widthPx.coerceAtLeast(1)
        var h = heightPx.coerceAtLeast(1)
        var scale = density
        val bytes = w.toLong() * h * 4
        if (bytes > MAX_BYTES) {
            val shrink = sqrt(MAX_BYTES.toDouble() / bytes)
            w = (w * shrink).roundToInt().coerceAtLeast(1)
            h = (h * shrink).roundToInt().coerceAtLeast(1)
            scale = (density * shrink).toFloat()
        }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        if (values.size < 2) return bitmap

        val canvas = Canvas(bitmap)
        val stroke = 1.75f * scale
        val dot = 2.75f * scale
        val range = ChartGeometry.yRange(values, baseline)
        val xs = ChartGeometry.xFractions(times, sessionStart, sessionEnd)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.label
            textSize = 10f * scale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            textAlign = Paint.Align.RIGHT
        }
        val showLabel = baselineLabel != null &&
            (range.baseline == ChartGeometry.BaselineMark.ABOVE || range.baseline == ChartGeometry.BaselineMark.BELOW)
        val labelBand = if (showLabel) labelPaint.textSize + 4 * scale else 0f

        // Room for the stroke and the end dot, plus a little air so the line never touches the edge.
        val padX = dot + stroke / 2
        val air = h * 0.06f
        val padTop = dot + air + if (showLabel && range.baseline == ChartGeometry.BaselineMark.ABOVE) labelBand else 0f
        val padBottom = dot + air + if (showLabel && range.baseline == ChartGeometry.BaselineMark.BELOW) labelBand else 0f
        val plotW = (w - 2 * padX).coerceAtLeast(1f)
        val plotH = (h - padTop - padBottom).coerceAtLeast(1f)
        fun x(i: Int) = (padX + plotW * xs[i]).toFloat()
        fun y(v: Double) = (padTop + plotH * (1 - (v - range.lo) / (range.hi - range.lo))).toFloat()

        val last = values.size - 1
        val line = Path().apply {
            moveTo(x(0), y(values[0]))
            for (i in 1..last) lineTo(x(i), y(values[i]))
        }

        // Soft fill under the line.
        val fill = Path(line).apply {
            lineTo(x(last), h.toFloat())
            lineTo(x(0), h.toFloat())
            close()
        }
        canvas.drawPath(fill, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                0f, padTop, 0f, h.toFloat(),
                withAlpha(lineColor, palette.fillAlpha), withAlpha(lineColor, 0x00),
                Shader.TileMode.CLAMP,
            )
        })

        // Previous close: a dashed line when it fits the range, else a label at the edge it is beyond.
        when (range.baseline) {
            ChartGeometry.BaselineMark.LINE -> {
                val by = y(baseline!!)
                canvas.drawLine(0f, by, w.toFloat(), by, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = palette.baseline
                    strokeWidth = max(1f, scale)
                    pathEffect = DashPathEffect(floatArrayOf(4 * scale, 3 * scale), 0f)
                })
            }
            ChartGeometry.BaselineMark.ABOVE -> if (showLabel) {
                canvas.drawText("▲ $baselineLabel", w - padX, labelPaint.textSize, labelPaint)
            }
            ChartGeometry.BaselineMark.BELOW -> if (showLabel) {
                canvas.drawText("▼ $baselineLabel", w - padX, h - 2 * scale, labelPaint)
            }
            ChartGeometry.BaselineMark.NONE -> Unit
        }

        canvas.drawPath(line, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = lineColor
            strokeWidth = stroke
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        })
        // Latest price.
        canvas.drawCircle(x(last), y(values[last]), dot, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = lineColor })
        if (probe != null && probe.index in values.indices) {
            drawProbe(canvas, probe, x(probe.index), y(values[probe.index]), w, h, scale, dot, lineColor, palette)
        }
        return bitmap
    }

    /** Dotted vertical line through the tapped point, a dot on it, and its value in a label. */
    private fun drawProbe(
        canvas: Canvas, probe: ProbeMark, px: Float, py: Float, w: Int, h: Int,
        scale: Float, dot: Float, lineColor: Int, palette: ChartPalette,
    ) {
        canvas.drawLine(px, 0f, px, h.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = palette.marker
            strokeWidth = max(1f, 1.25f * scale)
            pathEffect = DashPathEffect(floatArrayOf(2.5f * scale, 2.5f * scale), 0f)
        })
        canvas.drawCircle(px, py, dot * 1.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.tipBackground })
        canvas.drawCircle(px, py, dot, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = lineColor })

        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.tipText
            textSize = 11f * scale
            typeface = Typeface.DEFAULT_BOLD
        }
        val changePaint = Paint(valuePaint).apply { color = if (probe.up) palette.tipUp else palette.tipDown }
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(palette.tipText, 0xCC)
            textSize = 9.5f * scale
        }
        val gap = 6 * scale
        val padH = 6 * scale
        val padV = 3.5f * scale
        val line1 = valuePaint.measureText(probe.value) + gap + changePaint.measureText(probe.change)
        val boxW = max(line1, timePaint.measureText(probe.time)) + 2 * padH
        val v = valuePaint.fontMetrics
        val t = timePaint.fontMetrics
        val boxH = padV + (v.descent - v.ascent) + 1.5f * scale + (t.descent - t.ascent) + padV
        val margin = 2 * scale
        // At the top, unless the point sits under it: then at the bottom.
        val top = if (py < boxH + margin * 3) h - boxH - margin else margin
        val left = (px - boxW / 2).coerceIn(margin, max(margin, w - boxW - margin))
        canvas.drawRoundRect(
            left, top, left + boxW, top + boxH, 6 * scale, 6 * scale,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.tipBackground },
        )
        val base1 = top + padV - v.ascent
        canvas.drawText(probe.value, left + padH, base1, valuePaint)
        canvas.drawText(probe.change, left + padH + valuePaint.measureText(probe.value) + gap, base1, changePaint)
        canvas.drawText(probe.time, left + padH, base1 + v.descent + 1.5f * scale - t.ascent, timePaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)
}

package dev.marketwidget.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Draws a price line into a Bitmap, since Glance has no canvas. Bitmaps are sized to the widget's
 * pixel size and capped, because RemoteViews limits total bitmap memory across all layouts.
 */
object ChartRenderer {
    /** Per-bitmap cap. Six responsive layouts stay well under the RemoteViews budget. */
    private const val MAX_BYTES = 2_500_000

    fun render(
        values: List<Double>,
        baseline: Double?,
        widthPx: Int,
        heightPx: Int,
        density: Float,
        lineColor: Int,
        baselineColor: Int,
    ): Bitmap {
        var w = widthPx.coerceAtLeast(1)
        var h = heightPx.coerceAtLeast(1)
        val bytes = w.toLong() * h * 4
        if (bytes > MAX_BYTES) {
            val scale = sqrt(MAX_BYTES.toDouble() / bytes)
            w = (w * scale).roundToInt().coerceAtLeast(1)
            h = (h * scale).roundToInt().coerceAtLeast(1)
        }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        if (values.size < 2) return bitmap

        val canvas = Canvas(bitmap)
        val stroke = 1.75f * density
        val padX = stroke
        val padY = stroke * 2

        var lo = values.min()
        var hi = values.max()
        if (baseline != null) {
            lo = min(lo, baseline)
            hi = max(hi, baseline)
        }
        if (hi - lo < 1e-9) {
            hi += 1.0
            lo -= 1.0
        }
        val last = values.size - 1
        fun x(i: Int) = padX + (w - 2 * padX) * i / last
        fun y(v: Double) = (padY + (h - 2 * padY) * (1 - (v - lo) / (hi - lo))).toFloat()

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
                0f, 0f, 0f, h.toFloat(),
                withAlpha(lineColor, 0x55), withAlpha(lineColor, 0x00),
                Shader.TileMode.CLAMP,
            )
        })

        // Dashed previous-close baseline (1D only).
        if (baseline != null) {
            val by = y(baseline)
            canvas.drawLine(0f, by, w.toFloat(), by, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = baselineColor
                strokeWidth = max(1f, density)
                pathEffect = DashPathEffect(floatArrayOf(4 * density, 3 * density), 0f)
            })
        }

        canvas.drawPath(line, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = lineColor
            strokeWidth = stroke
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        })
        return bitmap
    }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)
}

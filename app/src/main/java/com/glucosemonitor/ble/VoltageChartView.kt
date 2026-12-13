package com.glucosemonitor.ble

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.min

data class Sample(
    val timestampMs: Long,
    val voltage: Double,
    val source: String
)

class VoltageChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var samples: List<Sample> = emptyList()
    private val windowMs = 30_000L

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2A3038")
        strokeWidth = 2f
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9AA4B2")
        textSize = 28f
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        strokeWidth = 5f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }

    fun setData(data: List<Sample>) {
        samples = data
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padLeft = 110f
        val padRight = 28f
        val padTop = 32f
        val padBottom = 48f

        val plotW = w - padLeft - padRight
        val plotH = h - padTop - padBottom
        if (plotW <= 0f || plotH <= 0f) return

        val now = samples.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
        val startMs = now - windowMs
        val visible = samples.filter { it.timestampMs >= startMs }

        var minV = 0.0
        var maxV = 5.0
        if (visible.isNotEmpty()) {
            val lo = visible.minOf { it.voltage }
            val hi = visible.maxOf { it.voltage }
            val span = max(0.2, hi - lo)
            minV = max(0.0, lo - span * 0.15)
            maxV = min(5.5, hi + span * 0.15)
            if (maxV - minV < 0.2) {
                maxV = minV + 0.2
            }
        }

        val steps = 4
        for (i in 0..steps) {
            val ratio = i.toFloat() / steps
            val y = padTop + plotH * (1f - ratio)
            canvas.drawLine(padLeft, y, padLeft + plotW, y, gridPaint)
            val v = minV + (maxV - minV) * ratio
            canvas.drawText(String.format("%.2fV", v), 14f, y + 10f, textPaint)
        }

        canvas.drawText("-30s", padLeft, h - 12f, textPaint)
        canvas.drawText("0s", padLeft + plotW - 40f, h - 12f, textPaint)

        if (visible.isEmpty()) {
            canvas.drawText("暂无数据", padLeft + plotW / 2f - 60f, padTop + plotH / 2f, textPaint)
            return
        }

        val path = Path()
        var lastX = 0f
        var lastY = 0f

        visible.forEachIndexed { idx, s ->
            val xRatio = ((s.timestampMs - startMs).toFloat() / windowMs.toFloat()).coerceIn(0f, 1f)
            val yRatio = ((s.voltage - minV) / (maxV - minV)).toFloat().coerceIn(0f, 1f)
            val x = padLeft + plotW * xRatio
            val y = padTop + plotH * (1f - yRatio)
            if (idx == 0) {
                path.moveTo(x, y)
            } else {
                path.lineTo(x, y)
            }
            lastX = x
            lastY = y
        }

        canvas.drawPath(path, linePaint)
        canvas.drawCircle(lastX, lastY, 9f, dotPaint)
    }
}

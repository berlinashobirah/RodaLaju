package com.rodalaju.rental.ui.admin

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.rodalaju.rental.R
import java.util.Locale

/** Grafik batang sederhana (tanpa pustaka): label di bawah, nilai tertinggi ditandai dan diberi angka. */
class BarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var data: List<Pair<String, Long>> = emptyList()
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    fun setData(values: List<Pair<String, Long>>) {
        data = values
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (data.isEmpty()) return
        val d = resources.displayMetrics.density
        val sp = resources.displayMetrics.scaledDensity
        labelPaint.textSize = 11f * sp
        labelPaint.color = ContextCompat.getColor(context, R.color.on_surface_variant)
        valuePaint.textSize = 11f * sp
        valuePaint.color = ContextCompat.getColor(context, R.color.primary)

        val top = 26f * d
        val bottom = height - 24f * d
        val left = 6f * d
        val right = width - 6f * d
        val slot = (right - left) / data.size
        val barWidth = slot * 0.5f
        val max = data.maxOf { it.second }.coerceAtLeast(1L)
        val peak = data.indexOfFirst { it.second == data.maxOf { x -> x.second } }

        data.forEachIndexed { i, (label, value) ->
            val cx = left + slot * i + slot / 2
            val h = ((bottom - top) * (value.toFloat() / max)).coerceAtLeast(3f * d)
            val isPeak = i == peak && value > 0
            barPaint.color = ContextCompat.getColor(
                context, if (isPeak) R.color.secondary_container else R.color.primary_fixed
            )
            canvas.drawRoundRect(
                RectF(cx - barWidth / 2, bottom - h, cx + barWidth / 2, bottom), 6f * d, 6f * d, barPaint
            )
            canvas.drawText(label, cx, height - 7f * d, labelPaint)
            if (isPeak) canvas.drawText(short(value), cx, bottom - h - 6f * d, valuePaint)
        }
    }

    private fun short(v: Long): String = when {
        v >= 1_000_000 -> String.format(Locale("id", "ID"), "%.1f jt", v / 1_000_000.0)
        v >= 1_000 -> "${v / 1_000} rb"
        else -> v.toString()
    }
}

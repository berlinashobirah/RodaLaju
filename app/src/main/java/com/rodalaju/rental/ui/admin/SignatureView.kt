package com.rodalaju.rental.ui.admin

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.rodalaju.rental.R
import java.io.ByteArrayOutputStream

/**
 * Kotak tanda tangan sederhana: gambar dengan jari, [clear] untuk mengulang, [toPng] untuk menyimpan.
 * Saat digambar, ScrollView induk tidak ikut bergulir.
 */
class SignatureView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.primary)
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.5f * resources.displayMetrics.density
    }
    private var lastX = 0f
    private var lastY = 0f
    private var strokes = 0

    /** Dipanggil saat isi berubah (true = sudah ada coretan). */
    var onChanged: ((Boolean) -> Unit)? = null

    val isSigned: Boolean get() = strokes > 0

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawPath(path, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                path.moveTo(x, y)
                path.lineTo(x + 0.1f, y + 0.1f)   // titik tunggal tetap terlihat
                lastX = x
                lastY = y
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.historySize) {
                    quadTo(event.getHistoricalX(i), event.getHistoricalY(i))
                }
                quadTo(x, y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                path.lineTo(x, y)
                strokes++
                onChanged?.invoke(true)
            }
        }
        invalidate()
        return true
    }

    private fun quadTo(x: Float, y: Float) {
        path.quadTo(lastX, lastY, (x + lastX) / 2f, (y + lastY) / 2f)
        lastX = x
        lastY = y
    }

    fun clear() {
        path.reset()
        strokes = 0
        invalidate()
        onChanged?.invoke(false)
    }

    /** Tanda tangan di atas latar putih (PNG). null jika kosong. */
    fun toPng(): ByteArray? {
        if (!isSigned || width == 0 || height == 0) return null
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(android.graphics.Color.WHITE)
            drawPath(path, paint)
        }
        return ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            out.toByteArray()
        }
    }
}

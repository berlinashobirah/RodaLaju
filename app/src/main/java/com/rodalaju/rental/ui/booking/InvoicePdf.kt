package com.rodalaju.rental.ui.booking

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.TextPaint
import android.text.TextUtils
import com.rodalaju.rental.R
import com.rodalaju.rental.data.InvoiceData
import com.rodalaju.rental.ui.common.QrCode
import com.rodalaju.rental.ui.common.toNegativeRupiah
import com.rodalaju.rental.ui.common.toRupiah
import java.io.File

/** Membuat PDF invoice (A4, satu halaman) memakai PdfDocument bawaan Android. Panggil dari thread background. */
object InvoicePdf {

    private const val W = 595
    private const val H = 842
    private const val M = 40f

    private val NAVY = Color.parseColor("#00152D")
    private val AMBER = Color.parseColor("#FFB95C")
    private val SOFT = Color.parseColor("#B8C6E3")
    private val GRAY = Color.parseColor("#5B6573")
    private val LINE = Color.parseColor("#D9DEE7")
    private val BOX = Color.parseColor("#EEF1F7")
    private val ACCENT = Color.parseColor("#855300")

    fun write(context: Context, data: InvoiceData, out: File) {
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, 1).create())
            draw(context, page.canvas, data)
            doc.finishPage(page)
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun paint(size: Float, color: Int, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textAlign = align
        }

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private fun fit(text: String, paint: Paint, maxWidth: Float): String =
        TextUtils.ellipsize(text, TextPaint(paint), maxWidth, TextUtils.TruncateAt.END).toString()

    private fun draw(ctx: Context, c: Canvas, d: InvoiceData) {
        val right = W - M

        // Header
        c.drawRect(0f, 0f, W.toFloat(), 124f, fill(NAVY))
        c.drawText("RodaLaju", M, 54f, paint(26f, Color.WHITE, bold = true))
        c.drawText(ctx.getString(R.string.inv_official), M + 118f, 54f, paint(9f, AMBER, bold = true))
        c.drawText(ctx.getString(R.string.inv_subtitle), M, 76f, paint(11f, SOFT))
        c.drawText(ctx.getString(R.string.inv_ribbon), M, 106f, paint(9f, AMBER, bold = true))

        c.drawRoundRect(RectF(right - 118f, 32f, right, 66f), 17f, 17f, fill(AMBER))
        c.drawText(ctx.getString(R.string.inv_paid), right - 59f, 55f, paint(15f, NAVY, bold = true, align = Paint.Align.CENTER))
        c.drawText(ctx.getString(R.string.inv_paid_en), right, 84f, paint(9f, SOFT, align = Paint.Align.RIGHT))

        // Metadata
        val label = paint(9f, GRAY)
        val value = paint(12f, NAVY, bold = true)
        val colRight = W / 2f + 10f
        c.drawText(ctx.getString(R.string.inv_number), M, 154f, label)
        c.drawText(d.invoiceNumber, M, 171f, value)
        c.drawText(ctx.getString(R.string.inv_order_code), colRight, 154f, label)
        c.drawText(d.orderCode, colRight, 171f, value)
        c.drawText(ctx.getString(R.string.inv_time), M, 203f, label)
        c.drawText(d.timeText, M, 220f, paint(11f, NAVY, bold = true))
        c.drawText(ctx.getString(R.string.inv_channel), colRight, 203f, label)
        c.drawText(fit(d.channel, value, right - colRight), colRight, 220f, paint(11f, NAVY, bold = true))
        d.channelDetail?.let { c.drawText(it, colRight, 235f, paint(10f, GRAY)) }

        // Garis putus-putus
        val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LINE
            strokeWidth = 1.2f
            pathEffect = DashPathEffect(floatArrayOf(6f, 4f), 0f)
        }
        c.drawLine(M, 254f, right, 254f, dash)

        // Data penyewa
        c.drawText(ctx.getString(R.string.inv_billed_to), M, 278f, paint(12f, NAVY, bold = true))
        val key = paint(10f, GRAY)
        val v = paint(11f, NAVY, bold = true, align = Paint.Align.RIGHT)
        c.drawText(ctx.getString(R.string.inv_name), M, 300f, key)
        c.drawText(fit(d.customerName, v, 330f), right, 300f, v)
        var y = 300f
        d.customerPhone?.let {
            y += 18f
            c.drawText(ctx.getString(R.string.inv_phone), M, y, key)
            c.drawText(it, right, y, v)
        }

        // Rincian
        y += 40f
        c.drawText(ctx.getString(R.string.inv_items), M, y, paint(12f, NAVY, bold = true))
        c.drawText(
            ctx.getString(R.string.inv_items_count, d.lines.size), right, y,
            paint(9f, GRAY, align = Paint.Align.RIGHT)
        )
        y += 14f
        val title = paint(11f, NAVY, bold = true)
        val sub = paint(9f, GRAY)
        d.lines.forEach { line ->
            if (y > 640f) return@forEach
            y += 22f
            c.drawText(fit(line.title, title, right - M - 120f), M, y, title)
            line.subtitle?.let { c.drawText(fit(it, sub, right - M - 120f), M, y + 14f, sub) }
            val amountText = if (line.negative) line.amount.toNegativeRupiah() else line.amount.toRupiah()
            c.drawText(
                amountText, right, y,
                paint(11f, if (line.negative) ACCENT else NAVY, bold = true, align = Paint.Align.RIGHT)
            )
            y += 20f
            c.drawLine(M, y, right, y, Paint().apply { color = LINE; strokeWidth = 0.8f })
        }

        // Total
        y += 16f
        c.drawRoundRect(RectF(M, y, right, y + 62f), 12f, 12f, fill(BOX))
        c.drawText(ctx.getString(R.string.inv_total), M + 16f, y + 26f, paint(10f, GRAY, bold = true))
        c.drawText(d.totalNote, M + 16f, y + 44f, paint(9f, ACCENT, bold = true))
        c.drawText(d.total.toRupiah(), right - 16f, y + 38f, paint(20f, NAVY, bold = true, align = Paint.Align.RIGHT))

        // QR keaslian
        val qrTop = H - 196f
        val qr = QrCode.bitmap(d.qrPayload, 360)
        c.drawBitmap(qr, null, RectF(right - 100f, qrTop, right, qrTop + 100f), null)
        val auth = TextPaint(paint(10f, GRAY))
        c.drawText(fit(ctx.getString(R.string.inv_auth_text), auth, right - M - 120f), M, qrTop + 54f, auth)

        // Footer
        c.drawLine(M, H - 64f, right, H - 64f, Paint().apply { color = LINE; strokeWidth = 0.8f })
        c.drawText(
            ctx.getString(R.string.inv_footer), W / 2f, H - 44f,
            paint(8f, GRAY, align = Paint.Align.CENTER)
        )
    }
}

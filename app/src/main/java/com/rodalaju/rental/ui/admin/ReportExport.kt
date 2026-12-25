package com.rodalaju.rental.ui.admin

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.TextPaint
import android.text.TextUtils
import com.rodalaju.rental.R
import com.rodalaju.rental.data.FinancialReport
import com.rodalaju.rental.ui.common.toRupiah
import java.io.File
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Ekspor laporan keuangan: CSV (dibuka di Excel) dan PDF A4 satu halaman. Panggil dari thread background. */
object ReportExport {

    private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale("id", "ID"))
    private val FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd")

    fun fileName(r: FinancialReport, ext: String) =
        "Laporan-RodaLaju_${r.period.start.format(FILE_DATE)}-${r.period.end.format(FILE_DATE)}.$ext"

    fun rangeText(r: FinancialReport) =
        "${r.period.start.format(DATE)} - ${r.period.end.format(DATE)}"

    // ---------- CSV ----------

    private fun cell(text: String) = "\"" + text.replace("\"", "\"\"") + "\""

    fun writeCsv(r: FinancialReport, out: File) {
        fun pct(v: Long) = String.format(Locale("id", "ID"), "%.1f", r.share(v))
        val sb = StringBuilder()
        sb.append("sep=;\r\n")
        sb.append("Laporan Keuangan RodaLaju\r\n")
        sb.append("Periode;").append(cell(rangeText(r))).append("\r\n")
        sb.append("Pesanan berbayar;").append(r.orders).append("\r\n\r\n")
        sb.append("Komponen;Nilai (Rp);Persen dari omzet;Keterangan\r\n")
        sb.append("Sewa unit mobil;${r.rental};${pct(r.rental)};\r\n")
        sb.append("Jasa driver;${r.driver};${pct(r.driver)};${r.driverTrips} trip\r\n")
        sb.append("Biaya antar unit;${r.delivery};${pct(r.delivery)};${r.deliveryCount} pesanan\r\n")
        sb.append("Denda & selisih BBM;${r.penalties};${pct(r.penalties)};${r.penaltyCount} pesanan\r\n")
        sb.append("Diskon voucher;${-r.discount};;sudah dikurangi\r\n")
        sb.append("Total omzet kotor;${r.gross};;\r\n")
        sb.append("Omzet periode sebelumnya;${r.previousGross};;\r\n")
        sb.append("Rata-rata harian;${r.dailyAverage};;\r\n\r\n")
        sb.append("Armada;Hari tersewa;Utilisasi (%);Pendapatan (Rp)\r\n")
        r.topFleet.forEach {
            sb.append(cell(it.name)).append(';').append(it.daysRented).append(';')
                .append(it.utilization).append(';').append(it.revenue).append("\r\n")
        }
        // BOM agar Excel membaca UTF-8
        out.writeText("\uFEFF" + sb.toString(), Charsets.UTF_8)
    }

    // ---------- PDF ----------

    private const val W = 595
    private const val H = 842
    private const val M = 40f
    private val NAVY = Color.parseColor("#00152D")
    private val AMBER = Color.parseColor("#FFB95C")
    private val SOFT = Color.parseColor("#B8C6E3")
    private val GRAY = Color.parseColor("#5B6573")
    private val LINE = Color.parseColor("#D9DEE7")
    private val BOX = Color.parseColor("#EEF1F7")

    private fun paint(size: Float, color: Int, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textAlign = align
        }

    private fun fit(text: String, p: Paint, maxWidth: Float) =
        TextUtils.ellipsize(text, TextPaint(p), maxWidth, TextUtils.TruncateAt.END).toString()

    fun writePdf(ctx: Context, r: FinancialReport, out: File) {
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, 1).create())
            draw(ctx, page.canvas, r)
            doc.finishPage(page)
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun draw(ctx: Context, c: Canvas, r: FinancialReport) {
        val right = W - M
        c.drawRect(0f, 0f, W.toFloat(), 110f, Paint().apply { color = NAVY })
        c.drawText("RodaLaju", M, 52f, paint(26f, Color.WHITE, bold = true))
        c.drawText(ctx.getString(R.string.rp_pdf_title), M, 76f, paint(12f, SOFT))
        c.drawText(rangeText(r), M, 96f, paint(10f, AMBER, bold = true))

        // Omzet
        var y = 150f
        c.drawText(ctx.getString(R.string.rp_gross), M, y, paint(10f, GRAY))
        y += 30f
        c.drawText(r.gross.toRupiah(), M, y, paint(26f, NAVY, bold = true))
        y += 20f
        c.drawText(
            ctx.getString(R.string.rp_avg, r.dailyAverage.toRupiah()) + "  •  " +
                ctx.getString(R.string.rp_orders, r.orders),
            M, y, paint(10f, GRAY)
        )

        // Komponen
        y += 36f
        c.drawText(ctx.getString(R.string.rp_pdf_component), M, y, paint(12f, NAVY, bold = true))
        y += 10f
        val rows = listOf(
            Triple(ctx.getString(R.string.rp_rental), r.rental, null as String?),
            Triple(ctx.getString(R.string.rp_driver), r.driver, ctx.getString(R.string.rp_driver_note, r.driverTrips)),
            Triple(ctx.getString(R.string.rp_delivery), r.delivery, ctx.getString(R.string.rp_delivery_note, r.deliveryCount)),
            Triple(ctx.getString(R.string.rp_penalty), r.penalties, ctx.getString(R.string.rp_penalty_note, r.penaltyCount)),
            Triple(ctx.getString(R.string.rp_pdf_discount), -r.discount, null as String?),
            Triple(ctx.getString(R.string.rp_pdf_prev), r.previousGross, null as String?)
        )
        val label = paint(11f, NAVY)
        val sub = paint(9f, GRAY)
        val value = paint(11f, NAVY, bold = true, align = Paint.Align.RIGHT)
        val linePaint = Paint().apply { color = LINE; strokeWidth = 1f }
        rows.forEach { (name, amount, note) ->
            y += 26f
            c.drawText(name, M, y, label)
            note?.let { c.drawText(it, M + 220f, y, sub) }
            c.drawText(if (amount < 0) "-" + (-amount).toRupiah() else amount.toRupiah(), right, y, value)
            c.drawLine(M, y + 9f, right, y + 9f, linePaint)
        }

        // Armada
        y += 44f
        c.drawText(ctx.getString(R.string.rp_fleet_title), M, y, paint(12f, NAVY, bold = true))
        c.drawText(ctx.getString(R.string.rp_fleet_sub), right, y, paint(9f, GRAY, align = Paint.Align.RIGHT))
        if (r.topFleet.isEmpty()) {
            y += 24f
            c.drawText(ctx.getString(R.string.rp_fleet_empty), M, y, sub)
        }
        r.topFleet.forEach { f ->
            y += 28f
            c.drawText(fit(f.name, label, 260f), M, y, label)
            c.drawText(
                ctx.getString(R.string.rp_fleet_line, f.daysRented, f.utilization), M + 270f, y, sub
            )
            c.drawText(f.revenue.toRupiah(), right, y, value)
            // bar utilisasi
            val barTop = y + 6f
            c.drawRoundRect(M, barTop, right, barTop + 6f, 3f, 3f, Paint().apply { color = BOX })
            c.drawRoundRect(M, barTop, M + (right - M) * f.utilization / 100f, barTop + 6f, 3f, 3f, Paint().apply { color = AMBER })
            y += 12f
        }

        c.drawText(ctx.getString(R.string.rp_pdf_footer), M, H - 30f, paint(8f, GRAY))
    }
}

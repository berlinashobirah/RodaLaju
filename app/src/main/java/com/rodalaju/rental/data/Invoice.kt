package com.rodalaju.rental.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Satu baris rincian pada invoice (dipakai layar dan PDF agar isinya selalu sama). */
data class InvoiceLine(
    val title: String,
    val subtitle: String?,
    val amount: Long,
    /** true untuk potongan (promo), ditampilkan sebagai angka negatif. */
    val negative: Boolean = false
)

data class InvoiceData(
    val invoiceNumber: String,
    val orderCode: String,
    val timeText: String,
    val channel: String,
    val channelDetail: String?,
    val customerName: String,
    val customerPhone: String?,
    val lines: List<InvoiceLine>,
    val total: Long,
    val totalNote: String,
    /** Isi QR: dipakai petugas untuk memeriksa keaslian invoice. */
    val qrPayload: String
)

/** Data penyewa dari users/{uid}. */
data class CustomerInfo(val name: String, val phone: String?, val email: String?)

private val INVOICE_ZONE: ZoneId = ZoneId.of("Asia/Jakarta")

/**
 * Nomor invoice: memakai field bookings.invoiceNumber bila admin sudah menerbitkan,
 * jika tidak dibuat dari tanggal transaksi + 5 digit tetap dari id pesanan (INV/RL/20241214/00892).
 */
fun invoiceNumberFor(booking: BookingData, adminValue: String?, atMillis: Long?): String {
    if (!adminValue.isNullOrBlank()) return adminValue
    val date = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(INVOICE_ZONE)
        .format(Instant.ofEpochMilli(atMillis ?: booking.createdAtMillis ?: System.currentTimeMillis()))
    val seq = Math.floorMod(booking.bookingId.hashCode(), 100_000).toString().padStart(5, '0')
    return "INV/RL/$date/$seq"
}

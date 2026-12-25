package com.rodalaju.rental.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Kelompok metode pembayaran pada layar Pembayaran (accordion). */
enum class PayGroup { VA, QRIS, CASH }

/** Bank Virtual Account yang tersedia. */
enum class Bank(
    val code: String,
    val shortName: String,
    val fullName: String,
    val prefix: String,
    val methodKey: String
) {
    BCA("BCA", "BCA VA", "BCA Virtual Account", "8277", "va_bca"),
    MANDIRI("MDR", "Mandiri VA", "Mandiri Virtual Account", "8910", "va_mandiri"),
    BRI("BRI", "BRI BRIVA", "BRI Virtual Account", "1029", "va_bri")
}

/**
 * Data tagihan yang dihitung di sisi aplikasi.
 * CATATAN: nomor VA di sini SIMULASI (belum terhubung payment gateway seperti Midtrans/Xendit).
 * Pembayaran diverifikasi manual oleh admin lewat bukti transfer yang diunggah.
 */
object PaymentInfo {
    /** Batas waktu pembayaran sejak pesanan dibuat. */
    const val PAYMENT_WINDOW_MS = 24L * 60 * 60 * 1000
    const val ACCOUNT_NAME = "PT Roda Laju Nusantara"

    /** Nomor WhatsApp CS (demo). Format internasional tanpa +. */
    const val CS_WHATSAPP = "6283122662986"

    private val WIB: ZoneId = ZoneId.of("Asia/Jakarta")

    /** Contoh: RNT-20261204-A1B2C3 */
    fun orderCode(bookingId: String, createdAtMillis: Long): String {
        val date = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(WIB)
            .format(Instant.ofEpochMilli(createdAtMillis))
        return "RNT-$date-${bookingId.take(6).uppercase()}"
    }

    /** Nomor VA 16 digit yang selalu sama untuk satu pesanan + bank. */
    fun vaNumber(bank: Bank, bookingId: String): String {
        var h = 1125899906842597L
        for (c in bookingId + bank.code) h = 31 * h + c.code
        val body = Math.floorMod(h, 1_000_000_000_000L).toString().padStart(12, '0')
        return bank.prefix + body
    }

    /** "8277081234567890" -> "8277 0812 3456 7890" */
    fun grouped(number: String): String = number.chunked(4).joinToString(" ")
}

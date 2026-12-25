package com.rodalaju.rental.data

/** Status pesanan di sisi aplikasi (dokumen perancangan bagian 6). */
enum class OrderStatus(val isActive: Boolean) {
    WAITING_PAYMENT(true),
    WAITING_VERIFICATION(true),
    CONFIRMED(true),
    ONGOING(true),
    PENALTY_DUE(true),
    COMPLETED(false),
    CANCELLED(false),
    REJECTED(false),
    EXPIRED(false)
}

/** Satu baris pada daftar Pesanan. */
data class OrderItem(
    val booking: BookingData,
    val payment: PaymentState?,
    /** Diisi admin setelah pembayaran terverifikasi (pesanan dengan sopir). */
    val driverName: String?,
    val driverPhone: String?,
    val status: OrderStatus,
    /** Field tambahan dari admin (waktu tahap, driver, dll.). */
    val extras: BookingExtras,
    /** Pembayaran denda (bookings/{id}/penalty_payment/info); hanya dibaca untuk pesanan penalty_due. */
    val penaltyPayment: PaymentState? = null
) {
    /** Bukti pelunasan denda sudah dikirim dan menunggu pemeriksaan admin. */
    val penaltyAwaitingVerification: Boolean
        get() = status == OrderStatus.PENALTY_DUE && penaltyPayment != null && !penaltyPayment.isRejected && !penaltyPayment.isVerified

    /** Kode yang sama dengan yang tampil di layar Pembayaran / Pesanan Berhasil. */
    val orderCode: String get() = orderCodeFor(booking, payment)

    val isPaid: Boolean
        get() = payment?.isVerified == true || status in PAID_STATUSES

    private companion object {
        val PAID_STATUSES = setOf(
            OrderStatus.CONFIRMED, OrderStatus.ONGOING, OrderStatus.PENALTY_DUE, OrderStatus.COMPLETED
        )
    }
}

/**
 * Status yang tampil = status dari admin (bookings.status) digabung dengan data pembayaran.
 * Selama admin belum mengubah status ("pending"), status ditentukan dari pembayaran dan batas 24 jam.
 */
fun deriveOrderStatus(raw: String?, payment: PaymentState?, createdAtMillis: Long?, nowMillis: Long): OrderStatus =
    when (raw) {
        "completed" -> OrderStatus.COMPLETED
        "cancelled" -> OrderStatus.CANCELLED
        "rejected" -> OrderStatus.REJECTED
        "expired" -> OrderStatus.EXPIRED
        "ongoing" -> OrderStatus.ONGOING
        "penalty_due" -> OrderStatus.PENALTY_DUE
        "confirmed" -> OrderStatus.CONFIRMED
        else -> when {
            payment?.isRejected == true -> OrderStatus.REJECTED
            payment?.isVerified == true -> OrderStatus.CONFIRMED
            payment != null -> OrderStatus.WAITING_VERIFICATION
            createdAtMillis != null && nowMillis > createdAtMillis + PaymentInfo.PAYMENT_WINDOW_MS -> OrderStatus.EXPIRED
            else -> OrderStatus.WAITING_PAYMENT
        }
    }

/** Kode pesanan yang sama dengan layar Pembayaran / Pesanan Berhasil (dari dokumen pembayaran bila ada). */
fun orderCodeFor(booking: BookingData, payment: PaymentState?): String =
    payment?.orderCode
        ?: booking.createdAtMillis?.let { PaymentInfo.orderCode(booking.bookingId, it) }
        ?: booking.bookingId.take(6).uppercase()

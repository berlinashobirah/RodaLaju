package com.rodalaju.rental.data

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/** Denda yang belum lunas: pesanan + status pembayaran dendanya (bila sudah dikirim). */
data class UnpaidPenalty(
    val booking: BookingData,
    val payment: PaymentState?
) {
    val amount: Long get() = booking.penaltyDue
    val orderCode: String get() = orderCodeFor(booking, null)

    /** Bukti sudah dikirim dan menunggu admin: penyewa tidak perlu membayar lagi, hanya menunggu. */
    val awaitingVerification: Boolean
        get() = payment != null && !payment.isRejected && !payment.isVerified
}

/**
 * Pemblokiran sementara pemesanan: selama ada pesanan berstatus penalty_due milik penyewa,
 * pesanan baru tidak boleh dibuat. Blokir terbuka sendiri begitu admin memverifikasi pelunasan denda
 * (status pesanan menjadi completed).
 *
 * Ada dua lapis:
 *  1. Aplikasi (objek ini): dibaca dari pesanan penyewa sendiri, jadi selalu mengikuti status terbaru.
 *  2. Firestore rules: users/{uid}.penaltyBlocked (diset admin saat pengembalian, dihapus saat denda
 *     terverifikasi) menolak pembuatan bookings baru walau aplikasi dilewati.
 */
object PenaltyGuard {

    private val db get() = FirebaseFirestore.getInstance()

    /**
     * Denda belum lunas milik penyewa yang login, atau null bila tidak ada.
     * Gagal membaca (mis. tidak ada sinyal) dianggap tidak ada: lapis rules tetap melindungi.
     */
    suspend fun findUnpaid(): UnpaidPenalty? = runCatching {
        val uid = AuthRepository.currentUid ?: return@runCatching null
        // Satu filter kesamaan saja (tanpa indeks komposit); status disaring di sini.
        val docs = db.collection("bookings").whereEqualTo("userId", uid).get().await().documents
        val doc = docs.firstOrNull { it.getString("status") == "penalty_due" } ?: return@runCatching null
        val booking = OrderRepository.parseBooking(doc)
        val payment = runCatching { OrderRepository.loadPenaltyPayment(doc.id) }.getOrNull()
        UnpaidPenalty(booking, payment)
    }.getOrNull()
}

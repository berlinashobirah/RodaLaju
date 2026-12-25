package com.rodalaju.rental.data

import android.util.Base64
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/**
 * Pembayaran disimpan di dua dokumen:
 *
 *  bookings/{bookingId}/payment/info   (ringan, dibaca halaman Pesanan Berhasil)
 *      userId, method, amount, orderCode, vaNumber, hasProof, status, submittedAt
 *  bookings/{bookingId}/payment/proof  (berat, foto JPEG Base64; hanya jika ada bukti)
 *      userId, status, data, contentType, submittedAt
 *
 * status: "waiting_verification" (awal) -> admin mengubah info.status menjadi "verified" atau "rejected".
 */
object PaymentRepository {

    suspend fun submit(
        bookingId: String,
        methodKey: String,
        amount: Long,
        orderCode: String,
        vaNumber: String?,
        proof: ByteArray?
    ) {
        val uid = AuthRepository.currentUid ?: error("Belum login")
        require(proof == null || proof.size <= DocumentRepository.MAX_UPLOAD_BYTES) {
            "Foto terlalu besar, pilih foto lain."
        }
        val db = FirebaseFirestore.getInstance()
        val payment = db.collection("bookings").document(bookingId).collection("payment")

        val info = hashMapOf<String, Any?>(
            "userId" to uid,
            "method" to methodKey,
            "amount" to amount,
            "orderCode" to orderCode,
            "vaNumber" to vaNumber,
            "hasProof" to (proof != null),
            "status" to STATUS_WAITING,
            "submittedAt" to FieldValue.serverTimestamp()
        )
        val batch = db.batch()
        batch.set(payment.document("info"), info)
        if (proof != null) {
            batch.set(
                payment.document("proof"),
                hashMapOf<String, Any?>(
                    "userId" to uid,
                    "status" to STATUS_WAITING,
                    "data" to Base64.encodeToString(proof, Base64.NO_WRAP),
                    "contentType" to "image/jpeg",
                    "submittedAt" to FieldValue.serverTimestamp()
                )
            )
        }
        batch.commit().await()
        runCatching { CarCalendar.keep(bookingId) }
    }

    /**
     * Pelunasan denda disimpan terpisah dari pembayaran sewa supaya riwayat keduanya tidak tertimpa:
     *   bookings/{bookingId}/penalty_payment/info   userId, method, amount, orderCode, vaNumber, hasProof, status, submittedAt
     *   bookings/{bookingId}/penalty_payment/proof  foto bukti (Base64) bila ada
     * Admin memverifikasi lewat AdminRepository.verifyPenaltyPayment.
     */
    suspend fun submitPenalty(
        bookingId: String,
        methodKey: String,
        amount: Long,
        orderCode: String,
        vaNumber: String?,
        proof: ByteArray
    ) {
        val uid = AuthRepository.currentUid ?: error("Belum login")
        require(proof.size <= DocumentRepository.MAX_UPLOAD_BYTES) { "Foto terlalu besar, pilih foto lain." }
        val db = FirebaseFirestore.getInstance()
        val payment = db.collection("bookings").document(bookingId).collection("penalty_payment")

        val batch = db.batch()
        batch.set(
            payment.document("info"),
            hashMapOf<String, Any?>(
                "userId" to uid,
                "method" to methodKey,
                "amount" to amount,
                "orderCode" to orderCode,
                "vaNumber" to vaNumber,
                "hasProof" to true,
                "status" to STATUS_WAITING,
                "submittedAt" to FieldValue.serverTimestamp()
            )
        )
        batch.set(
            payment.document("proof"),
            hashMapOf<String, Any?>(
                "userId" to uid,
                "status" to STATUS_WAITING,
                "data" to Base64.encodeToString(proof, Base64.NO_WRAP),
                "contentType" to "image/jpeg",
                "submittedAt" to FieldValue.serverTimestamp()
            )
        )
        batch.commit().await()
    }

    const val STATUS_WAITING = "waiting_verification"
    const val STATUS_VERIFIED = "verified"
    const val STATUS_REJECTED = "rejected"
}

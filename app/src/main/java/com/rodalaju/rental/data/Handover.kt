package com.rodalaju.rental.data

import android.util.Base64
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/** Bagian bodi yang diperiksa saat serah terima (urutan = urutan tampil). */
enum class BodyPart(val key: String) {
    FRONT("front"),
    RIGHT("right"),
    LEFT("left"),
    GLASS("glass"),
    TIRES("tires"),
    INTERIOR("interior")
}

/** Foto wajib 4 sudut. */
enum class HandoverAngle(val key: String) {
    FRONT("front"),
    RIGHT("right"),
    LEFT("left"),
    REAR_CABIN("rear_cabin")
}

/** Checklist kelengkapan dokumen & jaminan. */
enum class HandoverDoc(val key: String) {
    STNK("stnk"),
    TOOLKIT("toolkit"),
    KEYS("keys"),
    GUARANTEE("guarantee")
}

/** Catatan kerusakan satu bagian bodi (null di peta = mulus). */
data class BodyNote(val text: String, val photo: ByteArray?)

/** Foto yang sudah diambil + jam pengambilan (epoch ms). */
data class TakenPhoto(val bytes: ByteArray, val takenAtMillis: Long)

/** Isi lengkap Berita Acara Serah Terima (BAST) yang dikirim ke Firestore. */
data class HandoverReport(
    /** 1..8 bar. */
    val fuelBars: Int,
    val notes: Map<BodyPart, BodyNote>,
    val photos: Map<HandoverAngle, TakenPhoto>,
    val docs: Set<HandoverDoc>,
    val customerName: String,
    val adminName: String,
    /** PNG tanda tangan. */
    val customerSignature: ByteArray,
    val adminSignature: ByteArray,
    /**
     * "customer" = unit diserahkan ke penyewa (ambil di pool / antar tanpa sopir).
     * "driver"   = diantar + pakai sopir: unit diserahkan ke sopir di pool, sopir langsung berangkat.
     * Pada "driver", [customerSignature] adalah tanda tangan sopir (dokumen tetap bernama sign_customer
     * supaya layar lain yang membaca BAST tidak berubah) dan [receiverName] = nama sopir.
     */
    val handoverTo: String = HandoverRepository.TO_CUSTOMER,
    val receiverName: String? = null
)

/**
 * Serah terima unit (check out) oleh admin. Paket Spark tanpa Storage, jadi setiap foto disimpan
 * sebagai dokumen Base64 tersendiri (maks. 1 MiB per dokumen):
 *   bookings/{id}/handover/info           BBM, kondisi bodi, checklist, nama, waktu
 *   bookings/{id}/handover/photo_{sudut}  foto 4 sudut (front, right, left, rear_cabin)
 *   bookings/{id}/handover/damage_{bagian} foto catatan kerusakan (opsional)
 *   bookings/{id}/handover/sign_customer, sign_admin   tanda tangan (PNG)
 * Semua ditulis dalam satu batch bersama perubahan status pesanan menjadi "ongoing".
 */
object HandoverRepository {

    /** Batas JPEG sebelum Base64 (Base64 membesar ~33%, tetap di bawah 900 KB rules). */
    const val MAX_PHOTO_BYTES = 350_000

    const val FUEL_BARS = 8

    const val TO_CUSTOMER = "customer"
    const val TO_DRIVER = "driver"

    private val db get() = FirebaseFirestore.getInstance()

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun imageDoc(bytes: ByteArray, type: String, takenAt: Long? = null): Map<String, Any?> = mapOf(
        "data" to b64(bytes),
        "contentType" to type,
        "takenAt" to takenAt,
        "createdAt" to FieldValue.serverTimestamp()
    )

    suspend fun submit(bookingId: String, report: HandoverReport) {
        val booking = db.collection("bookings").document(bookingId)
        val current = booking.get().await()
        if (!current.exists()) error("Pesanan tidak ditemukan.")
        val status = current.getString("status")
        if (status != null && status != "confirmed" && status != "pending") {
            error("Pesanan ini sudah diserahterimakan atau tidak aktif.")
        }

        val dir = booking.collection("handover")
        val batch = db.batch()

        batch.set(
            dir.document("info"),
            mapOf(
                "fuelBars" to report.fuelBars,
                "fuelMax" to FUEL_BARS,
                "conditions" to BodyPart.values().associate { part ->
                    part.key to (report.notes[part]?.let { mapOf("ok" to false, "note" to it.text, "photo" to (it.photo != null)) }
                        ?: mapOf("ok" to true))
                },
                "photos" to report.photos.keys.map { it.key },
                "docs" to HandoverDoc.values().associate { it.key to (it in report.docs) },
                "customerName" to report.customerName,
                "handoverTo" to report.handoverTo,
                "receiverName" to (report.receiverName ?: report.customerName),
                "adminName" to report.adminName,
                "adminUid" to AuthRepository.currentUid,
                "createdAt" to FieldValue.serverTimestamp()
            )
        )
        report.photos.forEach { (angle, p) ->
            batch.set(dir.document("photo_${angle.key}"), imageDoc(p.bytes, "image/jpeg", p.takenAtMillis))
        }
        report.notes.forEach { (part, note) ->
            note.photo?.let { batch.set(dir.document("damage_${part.key}"), imageDoc(it, "image/jpeg")) }
        }
        batch.set(dir.document("sign_customer"), imageDoc(report.customerSignature, "image/png"))
        batch.set(dir.document("sign_admin"), imageDoc(report.adminSignature, "image/png"))

        val update = mutableMapOf<String, Any?>(
            "status" to "ongoing",
            "handoverAt" to FieldValue.serverTimestamp(),
            "handoverBy" to AuthRepository.currentUid,
            "handoverFuelBars" to report.fuelBars,
            "handoverNotes" to report.notes.size,
            "handoverTo" to report.handoverTo
        )
        // Sopir langsung berangkat dari pool: layar penyewa menampilkan "sedang menuju lokasi".
        if (report.handoverTo == TO_DRIVER) update["deliveryStatus"] = "on_the_way"
        batch.update(booking, update)
        batch.commit().await()
    }
}

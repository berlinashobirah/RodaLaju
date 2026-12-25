package com.rodalaju.rental.data

import android.util.Base64
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.ceil

/** Tarif tambahan khusus pengembalian yang belum ada di [PricingPolicy]. */
object CheckInPolicy {
    /** Batas waktu kembali pada tanggal kembali (sama dengan Dashboard Admin). */
    const val RETURN_HOUR = 9

    val WIB: ZoneId = ZoneId.of("Asia/Jakarta")

    /** [returnTime] = jam kembali pesanan; bawaan 09:00 untuk pesanan lama yang belum menyimpan jam. */
    fun deadlineMillis(returnDate: LocalDate, returnTime: LocalTime = LocalTime.of(RETURN_HOUR, 0)): Long =
        returnDate.atTime(returnTime).atZone(WIB).toInstant().toEpochMilli()
}

/** Data dari Berita Acara Serah Terima (bookings/{id}/handover/info); null-field = tidak tercatat. */
data class HandoverSnapshot(
    val odometerKm: Long?,
    val fuelBars: Int?,
    /** Catatan kerusakan saat serah terima, key bagian bodi (lihat [BodyPart]) -> teks. */
    val notes: Map<String, String>
)

enum class BodyDamage { NONE, SCRATCH, DENT }

/** Semua masukan admin di layar Pengembalian. */
data class CheckInInput(
    val startKm: Long?,
    val endKm: Long?,
    val startFuel: Int,
    val endFuel: Int,
    val deadlineMillis: Long,
    val returnedAtMillis: Long,
    val damage: BodyDamage,
    val scratchPanels: Int,
    val dentAmount: Long,
    val stain: Boolean,
    val stnkMissing: Boolean,
    val keyMissing: Boolean,
    val toolkitMissing: Boolean
)

data class Settlement(
    /** Menit lewat batas waktu (0 bila tepat waktu). */
    val lateMinutes: Long,
    /** Jam yang ditagih setelah toleransi, dibulatkan ke atas. */
    val lateHours: Long,
    val lateFee: Long,
    val usedKm: Long?,
    val fuelShort: Int,
    val fuelFee: Long,
    val damageFee: Long,
    val cleanFee: Long,
    val lossFee: Long
) {
    val total: Long get() = lateFee + fuelFee + damageFee + cleanFee + lossFee
    /** Tanpa deposit: seluruh biaya tambahan ditagih ke penyewa (status penalty_due). */
    val due: Long get() = total
}

object CheckInCalculator {

    fun compute(i: CheckInInput): Settlement {
        val lateMinutes = ((i.returnedAtMillis - i.deadlineMillis) / 60_000L).coerceAtLeast(0L)
        val billable = lateMinutes - PricingPolicy.LATE_TOLERANCE_HOURS * 60L
        val lateHours = if (billable > 0) ceil(billable / 60.0).toLong() else 0L

        val used = if (i.startKm != null && i.endKm != null && i.endKm >= i.startKm) i.endKm - i.startKm else null

        val short = (i.startFuel - i.endFuel).coerceAtLeast(0)

        val damageFee = when (i.damage) {
            BodyDamage.NONE -> 0L
            BodyDamage.SCRATCH -> PricingPolicy.SCRATCH_PER_PANEL * i.scratchPanels.coerceAtLeast(1)
            BodyDamage.DENT -> i.dentAmount.coerceAtLeast(PricingPolicy.DENT_MIN_PER_PANEL)
        }
        val lossFee = (if (i.stnkMissing) PricingPolicy.LOST_STNK else 0L) +
            (if (i.keyMissing) PricingPolicy.LOST_KEY else 0L)

        return Settlement(
            lateMinutes = lateMinutes,
            lateHours = lateHours,
            lateFee = lateHours * PricingPolicy.LATE_FEE_PER_HOUR,
            usedKm = used,
            fuelShort = short,
            fuelFee = short * PricingPolicy.FUEL_PER_STRIP,
            damageFee = damageFee,
            cleanFee = if (i.stain) PricingPolicy.STAIN_FEE else 0L,
            lossFee = lossFee
        )
    }
}

/** Isi Berita Acara Pengembalian yang dikirim ke Firestore. */
data class CheckInReport(
    val input: CheckInInput,
    val settlement: Settlement,
    val damageNote: String?,
    val odometerPhoto: TakenPhoto?,
    val customerName: String,
    val adminName: String,
    val customerSignature: ByteArray,
    val adminSignature: ByteArray
)

/**
 * Pengembalian unit (check in) oleh admin:
 *   bookings/{id}/checkin/info                      KM, BBM, kondisi, rincian denda, nama
 *   bookings/{id}/checkin/odometer                  foto odometer (opsional, Base64)
 *   bookings/{id}/checkin/sign_customer, sign_admin tanda tangan (PNG Base64)
 * Status pesanan: "completed" bila tidak ada biaya tambahan, "penalty_due" bila ada denda yang harus dilunasi penyewa.
 */
object CheckInRepository {

    private val db get() = FirebaseFirestore.getInstance()

    private fun booking(id: String) = db.collection("bookings").document(id)

    /** Data serah terima; null bila pesanan diserahkan sebelum fitur Serah Terima ada. */
    suspend fun loadHandover(bookingId: String): HandoverSnapshot? {
        val doc = booking(bookingId)
        val info = runCatching { doc.collection("handover").document("info").get().await() }.getOrNull()
        val b = doc.get().await()
        if (info == null || !info.exists()) {
            val km = b.getLong("handoverOdometerKm")
            val fuel = b.getLong("handoverFuelBars")?.toInt()
            if (km == null && fuel == null) return null
            return HandoverSnapshot(km, fuel, emptyMap())
        }
        val notes = (info.get("conditions") as? Map<*, *>).orEmpty().mapNotNull { (k, v) ->
            val note = (v as? Map<*, *>)?.get("note")?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            k.toString() to note
        }.toMap()
        return HandoverSnapshot(
            odometerKm = info.getLong("odometerKm"),
            fuelBars = info.getLong("fuelBars")?.toInt(),
            notes = notes
        )
    }

    /** Nomor HP penyewa dari users/{userId}.phone (admin boleh membaca); null bila kosong. */
    suspend fun customerPhone(bookingId: String): String? = runCatching {
        val uid = booking(bookingId).get().await().getString("userId") ?: return@runCatching null
        db.collection("users").document(uid).get().await().getString("phone")?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun imageDoc(bytes: ByteArray, type: String, takenAt: Long? = null): Map<String, Any?> = mapOf(
        "data" to b64(bytes),
        "contentType" to type,
        "takenAt" to takenAt,
        "createdAt" to FieldValue.serverTimestamp()
    )

    suspend fun submit(bookingId: String, report: CheckInReport, charges: List<Map<String, Any>>) {
        val ref = booking(bookingId)
        val current = ref.get().await()
        if (!current.exists()) error("Pesanan tidak ditemukan.")
        if (current.getString("status") != "ongoing") error("Pesanan ini tidak sedang berjalan.")

        val i = report.input
        val s = report.settlement
        val newStatus = if (s.due > 0) "penalty_due" else "completed"
        val dir = ref.collection("checkin")
        val batch = db.batch()

        batch.set(
            dir.document("info"),
            mapOf(
                "startKm" to i.startKm,
                "endKm" to i.endKm,
                "usedKm" to s.usedKm,
                "fuelStart" to i.startFuel,
                "fuelEnd" to i.endFuel,
                "lateMinutes" to s.lateMinutes,
                "lateHours" to s.lateHours,
                "damage" to i.damage.name.lowercase(),
                "scratchPanels" to i.scratchPanels,
                "dentAmount" to i.dentAmount,
                "damageNote" to report.damageNote,
                "stain" to i.stain,
                "missing" to mapOf("stnk" to i.stnkMissing, "keys" to i.keyMissing, "toolkit" to i.toolkitMissing),
                "charges" to charges,
                "total" to s.total,
                "due" to s.due,
                "customerName" to report.customerName,
                "adminName" to report.adminName,
                "adminUid" to AuthRepository.currentUid,
                "createdAt" to FieldValue.serverTimestamp()
            )
        )
        report.odometerPhoto?.let { batch.set(dir.document("odometer"), imageDoc(it.bytes, "image/jpeg", it.takenAtMillis)) }
        batch.set(dir.document("sign_customer"), imageDoc(report.customerSignature, "image/png"))
        batch.set(dir.document("sign_admin"), imageDoc(report.adminSignature, "image/png"))

        batch.update(
            ref,
            mapOf(
                "status" to newStatus,
                "returnedAt" to FieldValue.serverTimestamp(),
                "returnedBy" to AuthRepository.currentUid,
                "returnOdometerKm" to i.endKm,
                "returnFuelBars" to i.endFuel,
                "penaltyTotal" to s.total,
                "penaltyDue" to s.due,
                "lateMinutes" to s.lateMinutes
            )
        )
        // Ada denda: tahan pemesanan baru penyewa sampai denda lunas (rules membaca penaltyBlocked).
        val customerUid = current.getString("userId")
        if (s.due > 0 && customerUid != null) {
            batch.update(
                db.collection("users").document(customerUid),
                mapOf(
                    "penaltyBlocked" to true,
                    "penaltyBookingId" to bookingId,
                    "penaltyBlockedAt" to FieldValue.serverTimestamp()
                )
            )
        }
        batch.commit().await()
    }
}

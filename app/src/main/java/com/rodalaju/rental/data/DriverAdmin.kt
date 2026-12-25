package com.rodalaju.rental.data

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import java.time.LocalDate

/** Penugasan driver pada satu pesanan (untuk kartu driver & riwayat). */
data class DriverAssignment(
    val bookingId: String,
    val code: String,
    val carName: String,
    val plate: String?,
    val pickup: LocalDate,
    val dropoff: LocalDate,
    val status: OrderStatus
)

/** Driver + data operasional untuk layar Kelola Driver. */
data class AdminDriver(
    val profile: DriverProfile,
    val birthDate: LocalDate?,
    /** drivers/{id}.status mentah ("active" / "leave" / ...). */
    val rawStatus: String?,
    val onLeave: Boolean,
    /** drivers/{id}/private/info.phone (hanya admin). */
    val phone: String?,
    /** Pesanan yang sedang berjalan (ongoing / penalty_due) dengan driver ini; null = tidak sedang bertugas. */
    val current: DriverAssignment?,
    /** Penugasan terdekat berikutnya (confirmed, belum mulai). */
    val next: DriverAssignment?
) {
    val onTrip: Boolean get() = current != null
    val simValid: Boolean
        get() = profile.simVerified && (profile.simExpiry?.let { !it.isBefore(LocalDate.now()) } ?: true)
}

/** Data sensitif drivers/{id}/private/info (hanya admin). */
data class DriverPrivate(
    val nik: String?,
    val phone: String?,
    val address: String?,
    val bankName: String?,
    val bankAccount: String?
)

/** Isian formulir tambah / edit driver. */
data class DriverForm(
    val id: String?,
    val name: String,
    val birthDate: LocalDate?,
    val city: String,
    val simType: String,
    val simExpiry: LocalDate,
    val simVerified: Boolean,
    val skckVerified: Boolean,
    val experienceYears: Int?,
    val specialty: String,
    val certificates: List<String>,
    val status: String,
    val nik: String,
    val phone: String,
    val bankAccount: String
)

/**
 * Kelola driver (admin). Profil publik di drivers/{id} (terbaca penyewa); NIK, nomor HP, dan rekening
 * disimpan di drivers/{id}/private/info yang hanya bisa dibaca / ditulis admin (lihat firestore.rules).
 */
object DriverAdminRepository {

    private val db get() = FirebaseFirestore.getInstance()

    /** Hasil muat terakhir, dipakai formulir edit agar tidak membaca ulang. */
    var cache: List<AdminDriver> = emptyList()
        private set

    fun byId(id: String): AdminDriver? = cache.firstOrNull { it.profile.id == id }

    suspend fun load(): List<AdminDriver> = coroutineScope {
        val driversDef = async { db.collection("drivers").get().await().documents }
        val bookingsDef = async {
            db.collection("bookings")
                .whereIn("status", listOf("confirmed", "ongoing", "penalty_due"))
                .get().await().documents
        }
        val docs = driversDef.await()
        val phones = docs.associate { d ->
            d.id to async {
                runCatching {
                    d.reference.collection("private").document("info").get().await().getString("phone")
                }.getOrNull()?.takeIf { it.isNotBlank() }
            }
        }

        val today = LocalDate.now()
        val byDriver = HashMap<String, MutableList<DriverAssignment>>()
        for (b in bookingsDef.await()) {
            val driverId = b.getString("driverId")?.takeIf { it.isNotBlank() } ?: continue
            val booking = runCatching { OrderRepository.parseBooking(b) }.getOrNull() ?: continue
            val plate = CarRepository.byId(booking.carId)?.plate?.takeIf { it.isNotBlank() }
                ?: OrderRepository.plateOf(booking.carId)
            val status = when (booking.rawStatus) {
                "ongoing" -> OrderStatus.ONGOING
                "penalty_due" -> OrderStatus.PENALTY_DUE
                else -> OrderStatus.CONFIRMED
            }
            byDriver.getOrPut(driverId) { mutableListOf() } += DriverAssignment(
                bookingId = booking.bookingId,
                code = orderCodeFor(booking, null),
                carName = booking.carName,
                plate = plate,
                pickup = booking.pickupDate,
                dropoff = booking.returnDate,
                status = status
            )
        }

        val result = docs.mapNotNull { d ->
            val profile = runCatching { OrderRepository.parseDriver(d) }.getOrNull() ?: return@mapNotNull null
            val list = byDriver[d.id].orEmpty()
            val status = d.getString("status")?.trim()?.lowercase()
            AdminDriver(
                profile = profile,
                birthDate = d.getString("birthDate")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                rawStatus = status,
                onLeave = status in setOf("off", "leave", "izin"),
                phone = phones[d.id]?.await(),
                current = list.filter { it.status != OrderStatus.CONFIRMED }.minByOrNull { it.dropoff },
                next = list.filter { it.status == OrderStatus.CONFIRMED && !it.pickup.isBefore(today) }.minByOrNull { it.pickup }
            )
        }.sortedBy { it.profile.name.lowercase() }
        cache = result
        result
    }

    suspend fun loadPrivate(driverId: String): DriverPrivate? = runCatching {
        val d = db.collection("drivers").document(driverId).collection("private").document("info").get().await()
        if (!d.exists()) return@runCatching null
        DriverPrivate(
            nik = d.getString("nik"),
            phone = d.getString("phone"),
            address = d.getString("address"),
            bankName = d.getString("bankName"),
            bankAccount = d.getString("bankAccount")
        )
    }.getOrNull()

    /** Simpan profil publik + data privat dalam satu batch. Mengembalikan id driver. */
    suspend fun save(form: DriverForm): String {
        val ref = if (form.id != null) db.collection("drivers").document(form.id) else db.collection("drivers").document()
        val public = mutableMapOf<String, Any?>(
            "name" to form.name,
            "city" to form.city.ifBlank { null },
            "simType" to form.simType,
            "simExpiry" to form.simExpiry.toString(),
            "simVerified" to form.simVerified,
            "skckVerified" to form.skckVerified,
            "specialty" to form.specialty.ifBlank { null },
            "certificates" to form.certificates,
            "status" to form.status,
            "birthDate" to form.birthDate?.toString(),
            "experienceYears" to form.experienceYears,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (form.id == null) {
            public["createdAt"] = FieldValue.serverTimestamp()
            public["tripsCompleted"] = 0
            public["reviewCount"] = 0
        }
        val private = mapOf(
            "nik" to form.nik.ifBlank { null },
            "phone" to form.phone.ifBlank { null },
            "bankName" to if (form.bankAccount.isBlank()) null else "BCA",
            "bankAccount" to form.bankAccount.ifBlank { null },
            "updatedAt" to FieldValue.serverTimestamp()
        )
        val batch = db.batch()
        batch.set(ref, public, com.google.firebase.firestore.SetOptions.merge())
        batch.set(ref.collection("private").document("info"), private, com.google.firebase.firestore.SetOptions.merge())
        batch.commit().await()
        return ref.id
    }

    suspend fun setStatus(driverId: String, status: String) {
        db.collection("drivers").document(driverId)
            .update(mapOf("status" to status, "updatedAt" to FieldValue.serverTimestamp())).await()
    }

    /** Riwayat & jadwal penugasan (terbaru dulu, maks. [limit]). */
    suspend fun history(driverId: String, limit: Int = 15): List<DriverAssignment> {
        val docs = db.collection("bookings").whereEqualTo("driverId", driverId).get().await().documents
        return docs.mapNotNull { b ->
            val booking = runCatching { OrderRepository.parseBooking(b) }.getOrNull() ?: return@mapNotNull null
            val status = when (booking.rawStatus) {
                "confirmed" -> OrderStatus.CONFIRMED
                "ongoing" -> OrderStatus.ONGOING
                "penalty_due" -> OrderStatus.PENALTY_DUE
                "completed" -> OrderStatus.COMPLETED
                else -> return@mapNotNull null
            }
            DriverAssignment(
                bookingId = booking.bookingId,
                code = orderCodeFor(booking, null),
                carName = booking.carName,
                plate = null,
                pickup = booking.pickupDate,
                dropoff = booking.returnDate,
                status = status
            )
        }.sortedByDescending { it.pickup }.take(limit)
    }
}

package com.rodalaju.rental.data

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Pesanan + data pendukung untuk tampilan admin. */
data class AdminBooking(
    val booking: BookingData,
    val extras: BookingExtras,
    val payment: PaymentState?,
    val status: OrderStatus,
    /** Pelunasan denda dari penyewa (hanya dibaca untuk pesanan penalty_due). */
    val penaltyPayment: PaymentState? = null
) {
    val customer: String get() = extras.customerName ?: "Penyewa"
    val code: String get() = orderCodeFor(booking, payment)
}

enum class AdminActionType { VERIFY, VERIFY_PENALTY, ASSIGN_DRIVER, RETURN, HANDOVER }

data class AdminAction(val type: AdminActionType, val item: AdminBooking)

data class MonthRevenue(val month: YearMonth, val amount: Long)

data class AdminDashboard(
    val totalCars: Int,
    val availableCars: Int,
    val rented: Int,
    val todayOrders: Int,
    val todayWaiting: Int,
    val revenueThisMonth: Long,
    /** Perubahan dibanding bulan lalu (persen); null bila bulan lalu 0. */
    val revenueChangePercent: Double?,
    val series: List<MonthRevenue>,
    /** Verifikasi pembayaran + penetapan driver. */
    val urgentCount: Int,
    /** Jumlah semua pesanan yang perlu tindakan (sama dengan chip "Perlu Tindakan" di Kelola Pesanan). */
    val actionCount: Int,
    val actions: List<AdminAction>,
    val dueToday: List<AdminBooking>,
    val late: List<AdminBooking>
)

/** Penyewaan yang sedang berjalan untuk satu mobil (dipakai layar Kelola Mobil). */
data class CarRental(val customer: String, val pickup: LocalDate, val dropoff: LocalDate)

/** Penugasan lain milik driver yang bentrok dengan periode pesanan. */
data class DriverConflict(val orderCode: String, val until: LocalDate)

/** Driver + ketersediaannya untuk periode satu pesanan (layar Tugaskan Driver). */
data class DriverCandidate(
    val profile: DriverProfile,
    /** drivers/{id}.status = "off" / "leave" / "izin". */
    val onLeave: Boolean,
    val conflict: DriverConflict?,
    /** Awal penugasan berikutnya setelah periode pesanan ini; null bila tidak ada. */
    val nextBusy: LocalDate?
) {
    val available: Boolean get() = !onLeave && conflict == null
}

data class DriverOption(
    val id: String,
    val name: String,
    val rating: Double?,
    val trips: Int?,
    val specialty: String?
)

/**
 * Semua operasi admin. Akses dibatasi oleh Firestore rules (hanya users/{uid}.role == "admin");
 * pengecekan di aplikasi hanya untuk tampilan.
 */
object AdminRepository {

    private val db get() = FirebaseFirestore.getInstance()
    private val WIB: ZoneId = ZoneId.of("Asia/Jakarta")
    private val PAID = setOf(OrderStatus.CONFIRMED, OrderStatus.ONGOING, OrderStatus.PENALTY_DUE, OrderStatus.COMPLETED)
    private const val HOUR = 3_600_000L

    /** Pesanan berstatus berjalan (ongoing / penalty_due) per id mobil; satu mobil = satu penyewaan terdekat selesai. */
    suspend fun loadActiveRentals(): Map<Int, CarRental> {
        val docs = db.collection("bookings")
            .whereIn("status", listOf("ongoing", "penalty_due"))
            .get().await().documents
        return docs.mapNotNull { d ->
            val booking = runCatching { OrderRepository.parseBooking(d) }.getOrNull() ?: return@mapNotNull null
            booking.carId to CarRental(
                OrderRepository.parseExtras(d).customerName ?: "Penyewa",
                booking.pickupDate, booking.returnDate
            )
        }.groupBy({ it.first }, { it.second })
            .mapValues { (_, list) -> list.minBy { it.dropoff } }
    }

    /** Hingga 300 pesanan terbaru + status turunan. Status pembayaran hanya dibaca untuk pesanan yang masih pending. */
    private suspend fun loadBookings(
        now: Long,
        source: com.google.firebase.firestore.Source = com.google.firebase.firestore.Source.DEFAULT
    ): List<AdminBooking> = coroutineScope {
        val docs = db.collection("bookings")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(300).get(source).await().documents

        docs.map { d ->
            async {
                val booking = runCatching { OrderRepository.parseBooking(d) }.getOrNull() ?: return@async null
                val extras = OrderRepository.parseExtras(d)
                val pending = booking.rawStatus == null || booking.rawStatus == "pending"
                val payment = if (pending) {
                    runCatching {
                        OrderRepository.paymentFrom(d.reference.collection("payment").document("info").get(source).await())
                    }.getOrNull()
                } else null
                val penaltyPayment = if (booking.rawStatus == "penalty_due" && source != com.google.firebase.firestore.Source.CACHE) {
                    runCatching { OrderRepository.loadPenaltyPayment(d.id) }.getOrNull()
                } else null
                AdminBooking(
                    booking, extras, payment,
                    deriveOrderStatus(booking.rawStatus, payment, booking.createdAtMillis, now),
                    penaltyPayment
                )
            }
        }.awaitAll().filterNotNull()
    }

    /** Daftar pesanan untuk layar Kelola Pesanan (terbaru di atas). */
    suspend fun loadOrders(
        now: Long = System.currentTimeMillis(),
        source: com.google.firebase.firestore.Source = com.google.firebase.firestore.Source.DEFAULT
    ): List<AdminBooking> = loadBookings(now, source)

    /** Daftar terakhir, supaya Kelola Pesanan langsung tampil saat dibuka lagi. */
    var lastOrders: List<AdminBooking>? = null

    /** Tindakan admin berikutnya untuk satu pesanan; null bila belum ada yang perlu dilakukan. */
    fun actionOf(item: AdminBooking, today: LocalDate = LocalDate.now(WIB)): AdminActionType? {
        val b = item.booking
        return when {
            item.status == OrderStatus.WAITING_VERIFICATION -> AdminActionType.VERIFY
            item.status == OrderStatus.PENALTY_DUE && item.penaltyPayment?.status == PaymentRepository.STATUS_WAITING ->
                AdminActionType.VERIFY_PENALTY
            item.status == OrderStatus.CONFIRMED && !b.selfDrive && item.extras.driverName == null ->
                AdminActionType.ASSIGN_DRIVER
            item.status == OrderStatus.ONGOING && !b.returnDate.isAfter(today) -> AdminActionType.RETURN
            item.status == OrderStatus.CONFIRMED && !b.pickupDate.isAfter(today) -> AdminActionType.HANDOVER
            else -> null
        }
    }

    /** Ringkasan dari 300 pesanan terbaru. Status pembayaran hanya dibaca untuk pesanan yang masih pending. */
    suspend fun loadDashboard(
        now: Long = System.currentTimeMillis(),
        source: com.google.firebase.firestore.Source = com.google.firebase.firestore.Source.DEFAULT
    ): AdminDashboard = coroutineScope {
        val items = loadBookings(now, source)
        // Simpanan HP masih kosong: jangan tampilkan angka nol palsu.
        if (source == com.google.firebase.firestore.Source.CACHE && items.isEmpty()) error("Cache kosong")

        val today = LocalDate.now(WIB)
        val thisMonth = YearMonth.from(today)
        fun monthOf(item: AdminBooking): YearMonth? = item.booking.createdAtMillis
            ?.let { YearMonth.from(Instant.ofEpochMilli(it).atZone(WIB)) }

        // Pendapatan 6 bulan terakhir (pesanan yang sudah dibayar / dikonfirmasi)
        // Sama persis dengan layar Laporan: omzet kotor = total + denda, dari SEMUA pesanan berbayar
        // (bukan hanya 300 terbaru). Dari simpanan HP / bila gagal, pakai 300 pesanan terbaru.
        val paid = items.filter { it.status in PAID }
        val revenueRows: List<Pair<YearMonth, Long>> =
            (if (source == com.google.firebase.firestore.Source.CACHE) null
            else runCatching { ReportRepository.load() }.getOrNull())
                ?.map { YearMonth.from(it.date) to it.total + it.penalty }
                ?: paid.mapNotNull { item ->
                    monthOf(item)?.let { it to item.booking.total + item.booking.penaltyTotal }
                }
        val series = (5 downTo 0).map { back ->
            val m = thisMonth.minusMonths(back.toLong())
            MonthRevenue(m, revenueRows.filter { it.first == m }.sumOf { it.second })
        }
        val current = series.last().amount
        val previous = series[series.size - 2].amount
        val change = if (previous > 0) (current - previous) * 100.0 / previous else null

        val todayItems = items.filter { item ->
            item.booking.createdAtMillis?.let { Instant.ofEpochMilli(it).atZone(WIB).toLocalDate() == today } == true
        }

        // Pesanan yang perlu tindakan, urut prioritas
        val actions = mutableListOf<AdminAction>()
        items.forEach { item -> actionOf(item, today)?.let { actions += AdminAction(it, item) } }
        actions.sortBy { it.type.ordinal }

        // Unit yang kembali hari ini / terlambat (batas = jam kembali pesanan + toleransi)
        val ongoing = items.filter { it.status == OrderStatus.ONGOING }
        fun returnAt(item: AdminBooking) =
            CheckInPolicy.deadlineMillis(item.booking.returnDate, item.booking.returnTime)
        val late = ongoing.filter { now > returnAt(it) + PricingPolicy.LATE_TOLERANCE_HOURS * HOUR }
        val dueToday = ongoing.filter { it.booking.returnDate == today && it !in late }

        val cars = CarRepository.cars
        // Sama seperti layar Kelola Mobil: tersedia = bukan servis/nonaktif DAN tidak sedang disewa.
        val rentedCarIds = items
            .filter { it.status == OrderStatus.ONGOING || it.status == OrderStatus.PENALTY_DUE }
            .map { it.booking.carId }
            .toSet()
        AdminDashboard(
            totalCars = cars.size,
            availableCars = cars.count {
                it.status != "inactive" && it.status != "service" && it.id !in rentedCarIds
            },
            rented = items.count { it.status == OrderStatus.ONGOING || it.status == OrderStatus.PENALTY_DUE },
            todayOrders = todayItems.size,
            todayWaiting = todayItems.count {
                it.status == OrderStatus.WAITING_VERIFICATION || it.status == OrderStatus.WAITING_PAYMENT
            },
            revenueThisMonth = current,
            revenueChangePercent = change,
            series = series,
            urgentCount = actions.count {
                it.type == AdminActionType.VERIFY || it.type == AdminActionType.VERIFY_PENALTY ||
                    it.type == AdminActionType.ASSIGN_DRIVER
            },
            actionCount = actions.size,
            actions = actions.take(10),
            dueToday = dueToday,
            late = late
        )
    }

    /** Ringkasan terakhir, supaya Dashboard langsung tampil saat dibuka lagi. */
    var lastDashboard: AdminDashboard? = null

    // ---------- Aksi ----------

    private fun booking(id: String) = db.collection("bookings").document(id)

    /** Pembayaran valid: payment/info.status = verified dan pesanan menjadi confirmed. */
    suspend fun verifyPayment(bookingId: String) {
        val ref = booking(bookingId)
        val batch = db.batch()
        batch.update(
            ref.collection("payment").document("info"),
            mapOf("status" to PaymentRepository.STATUS_VERIFIED, "verifiedAt" to FieldValue.serverTimestamp())
        )
        batch.update(
            ref,
            mapOf(
                "status" to "confirmed",
                "paymentVerifiedAt" to FieldValue.serverTimestamp(),
                "verifiedBy" to AuthRepository.currentUid
            )
        )
        batch.commit().await()
    }

    /** Bukti ditolak: penyewa melihat status "Bukti Ditolak" dan dapat mengirim ulang. */
    suspend fun rejectPayment(bookingId: String) {
        booking(bookingId).collection("payment").document("info")
            .update(mapOf("status" to PaymentRepository.STATUS_REJECTED)).await()
    }

    /**
     * Denda terbayar: pembayaran denda menjadi verified, pesanan menjadi completed, dan blokir pemesanan
     * penyewa dibuka (users/{uid}.penaltyBlocked dihapus).
     */
    suspend fun verifyPenaltyPayment(bookingId: String) {
        val ref = booking(bookingId)
        val userId = ref.get().await().getString("userId")
        val batch = db.batch()
        batch.update(
            ref.collection("penalty_payment").document("info"),
            mapOf("status" to PaymentRepository.STATUS_VERIFIED, "verifiedAt" to FieldValue.serverTimestamp())
        )
        batch.update(
            ref,
            mapOf(
                "status" to "completed",
                "penaltyDue" to 0L,
                "penaltyPaidAt" to FieldValue.serverTimestamp(),
                "penaltyVerifiedBy" to AuthRepository.currentUid
            )
        )
        if (userId != null) {
            batch.update(
                db.collection("users").document(userId),
                mapOf(
                    "penaltyBlocked" to FieldValue.delete(),
                    "penaltyBookingId" to FieldValue.delete(),
                    "penaltyBlockedAt" to FieldValue.delete()
                )
            )
        }
        batch.commit().await()
    }

    /** Bukti denda ditolak: penyewa tetap terblokir dan dapat mengirim bukti baru. */
    suspend fun rejectPenaltyPayment(bookingId: String) {
        booking(bookingId).collection("penalty_payment").document("info")
            .update(mapOf("status" to PaymentRepository.STATUS_REJECTED)).await()
    }

    /**
     * Semua driver beserta ketersediaannya untuk periode [target]. Bentrok = driver sudah ditugaskan pada
     * pesanan lain (confirmed / ongoing / penalty_due) yang tanggalnya beririsan (inklusif).
     */
    suspend fun loadDriverCandidates(target: BookingData): List<DriverCandidate> = coroutineScope {
        val driversDef = async { db.collection("drivers").get().await().documents }
        val bookingsDef = async {
            db.collection("bookings")
                .whereIn("status", listOf("confirmed", "ongoing", "penalty_due"))
                .get().await().documents
        }
        val busy = bookingsDef.await().mapNotNull { d ->
            val driverId = d.getString("driverId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (d.id == target.bookingId) return@mapNotNull null
            val b = runCatching { OrderRepository.parseBooking(d) }.getOrNull() ?: return@mapNotNull null
            driverId to b
        }.groupBy({ it.first }, { it.second })

        driversDef.await().mapNotNull { d ->
            val profile = runCatching { OrderRepository.parseDriver(d) }.getOrNull() ?: return@mapNotNull null
            val others = busy[d.id].orEmpty()
            val clash = others
                .filter { !it.pickupDate.isAfter(target.returnDate) && !it.returnDate.isBefore(target.pickupDate) }
                .minByOrNull { it.returnDate }
            val next = others.map { it.pickupDate }.filter { it.isAfter(target.returnDate) }.minOrNull()
            val status = d.getString("status")?.trim()?.lowercase()
            DriverCandidate(
                profile = profile,
                onLeave = status in setOf("off", "leave", "izin"),
                conflict = clash?.let { DriverConflict(orderCodeFor(it, null), it.returnDate) },
                nextBusy = next
            )
        }
    }

    /** Nomor HP driver (drivers/{id}/private/info.phone, hanya terbaca oleh admin); null bila belum diisi. */
    suspend fun driverPhone(driverId: String): String? =
        db.collection("drivers").document(driverId).collection("private").document("info")
            .get().await().getString("phone")?.takeIf { it.isNotBlank() }

    suspend fun loadDrivers(): List<DriverOption> =
        db.collection("drivers").get().await().documents.mapNotNull { d ->
            val name = d.getString("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            DriverOption(
                id = d.id,
                name = name,
                rating = d.getDouble("rating"),
                trips = d.getLong("tripsCompleted")?.toInt(),
                specialty = d.getString("specialty")?.takeIf { it.isNotBlank() }
            )
        }.sortedBy { it.name }

    /** Nomor HP driver dibaca dari drivers/{id}/private/info.phone (hanya admin yang bisa membaca). */
    suspend fun assignDriver(bookingId: String, driver: DriverOption) {
        val phone = runCatching {
            db.collection("drivers").document(driver.id).collection("private").document("info")
                .get().await().getString("phone")
        }.getOrNull()?.takeIf { it.isNotBlank() }
        booking(bookingId).update(
            mapOf(
                "driverId" to driver.id,
                "driverName" to driver.name,
                "driverRating" to driver.rating,
                "driverTrips" to driver.trips,
                "driverNote" to driver.specialty,
                "driverPhone" to phone,
                "driverAssignedAt" to FieldValue.serverTimestamp()
            )
        ).await()
    }

    suspend fun handover(bookingId: String) {
        booking(bookingId).update(
            mapOf("status" to "ongoing", "handoverAt" to FieldValue.serverTimestamp())
        ).await()
    }

    suspend fun receiveReturn(bookingId: String) {
        booking(bookingId).update(
            mapOf("status" to "completed", "returnedAt" to FieldValue.serverTimestamp())
        ).await()
    }
}

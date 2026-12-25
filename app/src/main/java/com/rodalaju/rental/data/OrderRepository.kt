package com.rodalaju.rental.data

import android.util.Base64
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.time.LocalTime

/** Isi dokumen bookings/{id}. */
data class BookingData(
    val bookingId: String,
    val carId: Int,
    val carName: String,
    val pickupDate: LocalDate,
    val returnDate: LocalDate,
    val selfDrive: Boolean,
    val deliverToAddress: Boolean,
    val guarantee: Guarantee?,
    val total: Long,
    val price: PriceBreakdown,
    val createdAtMillis: Long?,
    /** pending, confirmed, ongoing, penalty_due, completed, cancelled, rejected, expired (diubah admin). */
    val rawStatus: String? = null,
    /** Sisa denda yang harus dilunasi (bookings.penaltyDue, diisi saat pengembalian); 0 bila tidak ada. */
    val penaltyDue: Long = 0L,
    /** Total denda & biaya tambahan saat pengembalian (bookings.penaltyTotal); ikut dihitung sebagai pendapatan. */
    val penaltyTotal: Long = 0L,
    /** Jam ambil & kembali (WIB). Pesanan lama tanpa jam = 09:00. */
    val pickupTime: LocalTime = RentalRules.DEFAULT_TIME,
    val returnTime: LocalTime = RentalRules.DEFAULT_TIME
) {
    /**
     * Diantar ke alamat + pakai sopir: sopir langsung berangkat membawa unit dari pool, jadi serah terima
     * (BAST) dilakukan admin -> sopir sebelum berangkat, bukan admin -> penyewa.
     */
    val handoverToDriver: Boolean get() = deliverToAddress && !selfDrive
}

/** Isi dokumen bookings/{id}/payment/info. */
data class PaymentState(
    val method: String?,
    val orderCode: String?,
    val amount: Long?,
    val status: String,
    val vaNumber: String? = null,
    val submittedAtMillis: Long? = null
) {
    val isCash: Boolean get() = method == "cash"
    val isVerified: Boolean get() = status == PaymentRepository.STATUS_VERIFIED
    val isRejected: Boolean get() = status == PaymentRepository.STATUS_REJECTED
}

/**
 * Field tambahan di dokumen bookings/{id} yang DIISI ADMIN (semuanya opsional; bagian layar
 * yang datanya kosong otomatis disembunyikan):
 *  driverId (id dokumen drivers/{id}), driverName, driverPhone, driverRating (angka), driverTrips (angka), driverNote
 *  plate, carColor                                  (jika berbeda dari data mobil di koleksi cars)
 *  paymentVerifiedAt, driverAssignedAt, handoverAt, returnedAt   (Timestamp)
 *  deliveryStatus ("on_the_way" / "arrived"), deliveryEta (teks, mis. "18 menit")
 * address (alamat jemput) disimpan otomatis saat pesanan dibuat.
 */
data class BookingExtras(
    val address: String?,
    /** Nama penyewa (disalin saat pesanan dibuat). */
    val customerName: String?,
    /** Id dokumen drivers/{id}, diisi admin saat penugasan; membuka Profil Driver. */
    val driverId: String?,
    /** Nomor invoice resmi, diterbitkan admin (opsional; jika kosong dibuat otomatis). */
    val invoiceNumber: String?,
    val driverName: String?,
    val driverPhone: String?,
    val driverRating: Double?,
    val driverTrips: Int?,
    val driverNote: String?,
    val plate: String?,
    val carColor: String?,
    val paymentVerifiedAtMillis: Long?,
    val driverAssignedAtMillis: Long?,
    val deliveryStatus: String?,
    val deliveryEta: String?,
    val handoverAtMillis: Long?,
    val returnedAtMillis: Long?,
    val destination: GeoPoint?,
    val route: String?,
    val routeMinutes: Int?
)

/** Satu baris rincian denda dari Berita Acara Pengembalian. */
data class PenaltyCharge(val title: String, val detail: String?, val amount: Long)

/** Pesanan + field tambahan untuk layar Detail Pesanan. */
data class OrderDetail(val booking: BookingData, val extras: BookingExtras)

object OrderRepository {

    private val db get() = FirebaseFirestore.getInstance()

    suspend fun loadBooking(bookingId: String): BookingData {
        val d = db.collection("bookings").document(bookingId).get().await()
        if (!d.exists()) error("Pesanan tidak ditemukan.")
        return parseBooking(d)
    }

    /** Semua pesanan milik pengguna yang login, terbaru di atas. Status pembayaran dibaca paralel. */
    suspend fun loadMyOrders(): List<OrderItem> = coroutineScope {
        val uid = AuthRepository.currentUid ?: error("Belum login")
        // Tanpa orderBy supaya tidak butuh indeks komposit; diurutkan di sini.
        val docs = db.collection("bookings").whereEqualTo("userId", uid).get().await().documents
        val now = System.currentTimeMillis()
        docs.map { d ->
            async {
                val booking = runCatching { parseBooking(d) }.getOrNull() ?: return@async null
                val payment = runCatching {
                    paymentFrom(d.reference.collection("payment").document("info").get().await())
                }.getOrNull()
                val penaltyPayment = if (booking.rawStatus == "penalty_due") {
                    runCatching { loadPenaltyPayment(d.id) }.getOrNull()
                } else null
                OrderItem(
                    booking = booking,
                    payment = payment,
                    penaltyPayment = penaltyPayment,
                    driverName = d.getString("driverName")?.takeIf { it.isNotBlank() },
                    driverPhone = d.getString("driverPhone")?.takeIf { it.isNotBlank() },
                    status = deriveOrderStatus(booking.rawStatus, payment, booking.createdAtMillis, now),
                    extras = parseExtras(d)
                )
            }
        }.awaitAll().filterNotNull().sortedByDescending { it.booking.createdAtMillis ?: Long.MAX_VALUE }
    }

    internal fun parseBooking(d: DocumentSnapshot): BookingData = BookingData(
        bookingId = d.id,
        carId = d.getLong("carId")?.toInt() ?: error("Data pesanan tidak lengkap."),
        carName = d.getString("carName").orEmpty(),
        pickupDate = LocalDate.parse(d.getString("pickupDate") ?: error("Data pesanan tidak lengkap.")),
        returnDate = LocalDate.parse(d.getString("returnDate") ?: error("Data pesanan tidak lengkap.")),
        selfDrive = d.getBoolean("selfDrive") ?: true,
        deliverToAddress = d.getBoolean("deliverToAddress") ?: false,
        guarantee = d.getString("guarantee")?.let { n -> Guarantee.values().firstOrNull { it.name == n } },
        total = d.getLong("total") ?: 0L,
        price = PriceBreakdown(
            days = d.getLong("days")?.toInt() ?: 1,
            rent = d.getLong("rent") ?: 0L,
            driverFee = d.getLong("driverFee") ?: 0L,
            outOfTownFee = d.getLong("outOfTownFee") ?: 0L,
            deliveryFee = d.getLong("deliveryFee") ?: 0L,
            deliveryKm = d.getDouble("deliveryKm"),
            discount = d.getLong("discount") ?: 0L,
            voucherCode = d.getString("voucher")
        ),
        createdAtMillis = d.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time,
        rawStatus = d.getString("status"),
        penaltyDue = d.getLong("penaltyDue") ?: 0L,
        penaltyTotal = d.getLong("penaltyTotal") ?: 0L,
        pickupTime = RentalRules.parseTime(d.getString("pickupTime")),
        returnTime = RentalRules.parseTime(d.getString("returnTime"))
    )

    internal fun paymentFrom(snap: DocumentSnapshot?): PaymentState? =
        snap?.takeIf { it.exists() }?.let {
            PaymentState(
                method = it.getString("method"),
                orderCode = it.getString("orderCode"),
                amount = it.getLong("amount"),
                status = it.getString("status") ?: PaymentRepository.STATUS_WAITING,
                vaNumber = it.getString("vaNumber")?.takeIf { v -> v.isNotBlank() },
                submittedAtMillis = it.getTimestamp("submittedAt")?.toDate()?.time
            )
        }

    /** Plat nomor dari dokumen cars/{carId} bila field-nya ada (plate / plat / platNomor); null jika tidak ada. */
    suspend fun plateOf(carId: Int): String? = runCatching {
        val d = db.collection("cars").document(carId.toString()).get().await()
        listOf("plate", "plat", "platNomor").firstNotNullOfOrNull { d.getString(it)?.takeIf(String::isNotBlank) }
    }.getOrNull()

    /** Pantau status pembayaran secara langsung (admin mengubah status -> layar ikut berubah). */
    fun listenPayment(bookingId: String, onState: (PaymentState?) -> Unit): ListenerRegistration =
        db.collection("bookings").document(bookingId)
            .collection("payment").document("info")
            .addSnapshotListener { snap, error ->
                if (error != null) return@addSnapshotListener
                onState(paymentFrom(snap))
            }

    // ---------- Detail Pesanan ----------

    internal fun parseExtras(d: DocumentSnapshot): BookingExtras {
        fun text(f: String) = d.getString(f)?.takeIf { it.isNotBlank() }
        fun time(f: String) = d.getTimestamp(f)?.toDate()?.time
        return BookingExtras(
            address = text("address"),
            customerName = text("userName"),
            driverId = text("driverId"),
            invoiceNumber = text("invoiceNumber"),
            driverName = text("driverName"),
            driverPhone = text("driverPhone"),
            driverRating = d.getDouble("driverRating"),
            driverTrips = d.getLong("driverTrips")?.toInt(),
            driverNote = text("driverNote"),
            plate = text("plate"),
            carColor = text("carColor"),
            paymentVerifiedAtMillis = time("paymentVerifiedAt"),
            driverAssignedAtMillis = time("driverAssignedAt"),
            deliveryStatus = text("deliveryStatus"),
            deliveryEta = text("deliveryEta"),
            handoverAtMillis = time("handoverAt"),
            returnedAtMillis = time("returnedAt"),
            destination = d.getDouble("destLat")?.let { lat -> d.getDouble("destLng")?.let { GeoPoint(lat, it) } },
            route = text("deliveryRoute"),
            routeMinutes = d.getLong("deliveryMinutes")?.toInt()
        )
    }

    /** Pantau dokumen pesanan secara langsung (admin mengubah status / pengantaran -> layar ikut berubah). */
    fun listenBooking(bookingId: String, onResult: (Result<OrderDetail>) -> Unit): ListenerRegistration =
        db.collection("bookings").document(bookingId).addSnapshotListener { snap, error ->
            when {
                error != null -> onResult(Result.failure(error))
                snap == null || !snap.exists() -> onResult(Result.failure(IllegalStateException("Pesanan tidak ditemukan.")))
                else -> onResult(runCatching { OrderDetail(parseBooking(snap), parseExtras(snap)) })
            }
        }

    /** Plat & warna dari dokumen cars/{carId} (field plate/plat/platNomor dan color/warna), bila ada. */
    suspend fun carPlateAndColor(carId: Int): Pair<String?, String?> = runCatching {
        val d = db.collection("cars").document(carId.toString()).get().await()
        val plate = listOf("plate", "plat", "platNomor").firstNotNullOfOrNull { d.getString(it)?.takeIf(String::isNotBlank) }
        val color = listOf("color", "warna").firstNotNullOfOrNull { d.getString(it)?.takeIf(String::isNotBlank) }
        plate to color
    }.getOrDefault(null to null)

    /** Penyewa membatalkan pesanannya sendiri (rules hanya mengizinkan perubahan field ini). */
    suspend fun cancelOrder(bookingId: String, refundEstimate: Long) {
        db.collection("bookings").document(bookingId).update(
            mapOf(
                "status" to "cancelled",
                "cancelledAt" to FieldValue.serverTimestamp(),
                "cancelledBy" to "customer",
                "refundEstimate" to refundEstimate
            )
        ).await()
        runCatching { CarCalendar.release(bookingId) }
    }

    // ---------- Profil Driver ----------

    /** Baca sekali (tanpa pantau) pesanan + field tambahan. */
    suspend fun loadDetail(bookingId: String): OrderDetail {
        val d = db.collection("bookings").document(bookingId).get().await()
        if (!d.exists()) error("Pesanan tidak ditemukan.")
        return OrderDetail(parseBooking(d), parseExtras(d))
    }

    private fun strings(value: Any?): List<String> =
        (value as? List<*>)?.mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }.orEmpty()

    suspend fun loadDriver(driverId: String): DriverProfile {
        val d = db.collection("drivers").document(driverId).get().await()
        if (!d.exists()) error("Profil driver belum tersedia.")
        return parseDriver(d)
    }

    /** Dokumen drivers/{id} -> profil. Melempar error bila nama kosong. */
    internal fun parseDriver(d: DocumentSnapshot): DriverProfile {
        val birth = d.getString("birthDate")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val age = birth?.let { java.time.Period.between(it, LocalDate.now()).years } ?: d.getLong("age")?.toInt()
        return DriverProfile(
            id = d.id,
            name = d.getString("name").orEmpty().ifBlank { error("Profil driver belum tersedia.") },
            nickname = d.getString("nickname")?.takeIf { it.isNotBlank() },
            age = age,
            gender = d.getString("gender")?.takeIf { it.isNotBlank() },
            city = d.getString("city")?.takeIf { it.isNotBlank() },
            experienceYears = d.getLong("experienceYears")?.toInt(),
            tripsCompleted = d.getLong("tripsCompleted")?.toInt(),
            rating = d.getDouble("rating"),
            reviewCount = d.getLong("reviewCount")?.toInt(),
            specialty = d.getString("specialty")?.takeIf { it.isNotBlank() },
            simType = d.getString("simType")?.takeIf { it.isNotBlank() },
            simExpiry = d.getString("simExpiry")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            simVerified = d.getBoolean("simVerified") == true,
            skckVerified = d.getBoolean("skckVerified") == true,
            certificates = strings(d.get("certificates")),
            bio = d.getString("bio")?.takeIf { it.isNotBlank() },
            languages = strings(d.get("languages")),
            routes = strings(d.get("routes")),
            photo = d.getString("photoBase64")?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }
        )
    }

    /**
     * Ulasan terbaru driver dari dua sumber: subkoleksi drivers/{id}/reviews (diisi admin)
     * dan ulasan penyewa di reviews (driverId = id, visible = true). Gagal baca = daftar kosong.
     */
    suspend fun loadDriverReviews(driverId: String, limit: Long): List<DriverReview> {
        val fromAdmin = runCatching {
            db.collection("drivers").document(driverId).collection("reviews")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(limit)
                .get().await().documents.mapNotNull { r ->
                    val text = r.getString("text").orEmpty()
                    val author = r.getString("authorName").orEmpty()
                    if (author.isBlank() && text.isBlank()) return@mapNotNull null
                    DriverReview(
                        author = author.ifBlank { "Pelanggan" },
                        rating = (r.getLong("rating") ?: 5L).toInt().coerceIn(1, 5),
                        text = text,
                        carName = r.getString("carName")?.takeIf { it.isNotBlank() },
                        createdAtMillis = r.getTimestamp("createdAt")?.toDate()?.time,
                        tags = (r.get("tags") as? List<*>).orEmpty().mapNotNull { it?.toString()?.takeIf { t -> t.isNotBlank() } }
                    )
                }
        }.getOrDefault(emptyList())

        // Dua filter kesamaan: tidak butuh indeks komposit; diurutkan di sini.
        val fromCustomers = runCatching {
            db.collection("reviews")
                .whereEqualTo("driverId", driverId)
                .whereEqualTo("visible", true)
                .limit(100)
                .get().await().documents.mapNotNull { r ->
                    val rating = r.getLong("driverRating") ?: return@mapNotNull null
                    DriverReview(
                        author = r.getString("authorName")?.takeIf { it.isNotBlank() } ?: "Pelanggan",
                        rating = rating.toInt().coerceIn(1, 5),
                        text = r.getString("text").orEmpty(),
                        carName = r.getString("carName")?.takeIf { it.isNotBlank() },
                        createdAtMillis = r.getTimestamp("createdAt")?.toDate()?.time,
                        tags = (r.get("driverTags") as? List<*>).orEmpty().mapNotNull { it?.toString()?.takeIf { t -> t.isNotBlank() } }
                    )
                }
        }.getOrDefault(emptyList())

        return (fromAdmin + fromCustomers)
            .sortedByDescending { it.createdAtMillis ?: 0L }
            .take(limit.toInt())
    }

    suspend fun hasDriverReplacementRequest(bookingId: String): Boolean =
        db.collection("bookings").document(bookingId).collection("requests")
            .document("driver_replacement").get().await().exists()

    /** Penyewa meminta ganti driver; keputusan tetap di admin (satu permintaan per pesanan). */
    suspend fun requestDriverReplacement(bookingId: String, driverId: String?, reason: String) {
        val uid = AuthRepository.currentUid ?: error("Belum login")
        db.collection("bookings").document(bookingId).collection("requests")
            .document("driver_replacement").set(
                mapOf(
                    "userId" to uid,
                    "type" to "driver_replacement",
                    "driverId" to driverId,
                    "reason" to reason,
                    "status" to "open",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
    }

    // ---------- Invoice ----------

    /** Baca sekali dokumen pembayaran bookings/{id}/payment/info (null bila belum ada). */
    suspend fun loadPayment(bookingId: String): PaymentState? =
        paymentFrom(
            db.collection("bookings").document(bookingId)
                .collection("payment").document("info").get().await()
        )

    // ---------- Denda ----------

    /** Baca sekali bookings/{id}/penalty_payment/info (null bila denda belum pernah dibayar). */
    suspend fun loadPenaltyPayment(bookingId: String): PaymentState? =
        paymentFrom(
            db.collection("bookings").document(bookingId)
                .collection("penalty_payment").document("info").get().await()
        )

    /** Pantau pembayaran denda secara langsung (admin memverifikasi -> layar penyewa ikut berubah). */
    fun listenPenaltyPayment(bookingId: String, onState: (PaymentState?) -> Unit): ListenerRegistration =
        db.collection("bookings").document(bookingId)
            .collection("penalty_payment").document("info")
            .addSnapshotListener { snap, error ->
                if (error != null) return@addSnapshotListener
                onState(paymentFrom(snap))
            }

    /** Rincian denda yang dicatat admin saat pengembalian (bookings/{id}/checkin/info.charges). */
    suspend fun loadPenaltyCharges(bookingId: String): List<PenaltyCharge> = runCatching {
        val info = db.collection("bookings").document(bookingId)
            .collection("checkin").document("info").get().await()
        (info.get("charges") as? List<*>).orEmpty().mapNotNull { row ->
            val m = row as? Map<*, *> ?: return@mapNotNull null
            val amount = (m["amount"] as? Number)?.toLong() ?: return@mapNotNull null
            val title = m["title"]?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PenaltyCharge(title, m["detail"]?.toString()?.takeIf { it.isNotBlank() }, amount)
        }
    }.getOrDefault(emptyList())

    /** Nama & nomor HP penyewa dari users/{uid}; email dari akun login. */
    suspend fun loadCustomer(): CustomerInfo {
        val uid = AuthRepository.currentUid
        val doc = if (uid != null) runCatching { db.collection("users").document(uid).get().await() }.getOrNull() else null
        return CustomerInfo(
            name = doc?.getString("name")?.takeIf { it.isNotBlank() } ?: UserSession.name,
            phone = doc?.getString("phone")?.takeIf { it.isNotBlank() },
            email = AuthRepository.currentEmail
        )
    }

    // ---------- Beri Ulasan ----------

    /** Sudah ada ulasan untuk pesanan ini? (satu kali per pesanan) */
    suspend fun hasReview(bookingId: String): Boolean =
        db.collection("reviews").document(bookingId).get().await().exists()

    suspend fun submitReview(booking: BookingData, driverId: String?, authorName: String, form: ReviewForm) {
        val uid = AuthRepository.currentUid ?: error("Belum login")
        val data = hashMapOf<String, Any?>(
            "userId" to uid,
            "bookingId" to booking.bookingId,
            "carId" to booking.carId,
            "carName" to booking.carName,
            "driverId" to driverId,
            "carRating" to form.carRating,
            "carTags" to form.carTags,
            "driverRating" to form.driverRating,
            "driverTags" to form.driverTags,
            "text" to form.text,
            "photos" to form.photos.map { Base64.encodeToString(it, Base64.NO_WRAP) },
            "authorName" to authorName,
            "visible" to true,
            "createdAt" to FieldValue.serverTimestamp()
        )
        db.collection("reviews").document(booking.bookingId).set(data).await()
        ReviewRepository.invalidate(booking.carId)   // daftar ulasan mobil berikutnya ambil data segar
    }
}

package com.rodalaju.rental.data

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.time.LocalDate

/**
 * Tanggal terpakai per mobil: car_calendar/{carId} = { slots: { bookingId: {from, to, userId, holdUntil} }, last }.
 * holdUntil > 0 = belum dibayar, tanggal lepas sendiri setelah waktu itu.
 */
object CarCalendar {

    data class Slot(val from: LocalDate, val to: LocalDate)

    class Taken(slot: Slot) : Exception("Mobil sudah dipesan ${label(slot)}. Pilih tanggal lain.")

    private val db get() = FirebaseFirestore.getInstance()
    private fun doc(carId: Int) = db.collection("car_calendar").document(carId.toString())
    private val format = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale("id", "ID"))

    fun label(s: Slot): String = "${s.from.format(format)} – ${s.to.format(format)}"

    /** Slot yang masih berlaku. Tanggal ambil dan kembali sama-sama dihitung terpakai. */
    fun active(d: DocumentSnapshot): List<Slot> {
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        return (d.get("slots") as? Map<*, *>).orEmpty().values.mapNotNull { v ->
            val m = v as? Map<*, *> ?: return@mapNotNull null
            val hold = (m["holdUntil"] as? Number)?.toLong() ?: 0L
            if (hold in 1 until now) return@mapNotNull null
            val from = runCatching { LocalDate.parse(m["from"] as String) }.getOrNull() ?: return@mapNotNull null
            val to = runCatching { LocalDate.parse(m["to"] as String) }.getOrNull() ?: return@mapNotNull null
            Slot(from, to).takeIf { !to.isBefore(today) }
        }.sortedBy { it.from }
    }

    fun clash(slots: List<Slot>, from: LocalDate, to: LocalDate): Slot? =
        slots.firstOrNull { !from.isAfter(it.to) && !it.from.isAfter(to) }

    suspend fun load(carId: Int): List<Slot> = active(doc(carId).get().await())

    /** Simpan pesanan + kunci tanggal dalam satu transaksi, jadi dua orang tidak bisa mendapat tanggal sama. */
    suspend fun reserve(draft: BookingDraft, data: Map<String, Any?>): String {
        val booking = db.collection("bookings").document()
        val calendar = doc(draft.carId)
        var taken: Slot? = null
        db.runTransaction { tx ->
            val snap = tx.get(calendar)
            taken = clash(active(snap), draft.pickupDate, draft.returnDate)
            if (taken == null) {
                val slot = mapOf(
                    "from" to draft.pickupDate.toString(), "to" to draft.returnDate.toString(),
                    "userId" to data["userId"],
                    "holdUntil" to System.currentTimeMillis() + PaymentInfo.PAYMENT_WINDOW_MS
                )
                if (snap.exists()) tx.update(calendar, "slots.${booking.id}", slot, "last", booking.id)
                else tx.set(calendar, mapOf("slots" to mapOf(booking.id to slot), "last" to booking.id))
                tx.set(booking, data)
            }
        }.await()
        taken?.let { throw Taken(it) }
        return booking.id
    }

    /** Penyewa membatalkan: buka lagi tanggalnya. */
    suspend fun release(bookingId: String) {
        val carId = OrderRepository.loadBooking(bookingId).carId
        doc(carId).update("slots.$bookingId", FieldValue.delete(), "last", bookingId).await()
    }

    /** Bukti bayar terkirim: tanggal tidak lagi lepas otomatis. */
    suspend fun keep(bookingId: String) {
        val carId = OrderRepository.loadBooking(bookingId).carId
        doc(carId).update("slots.$bookingId.holdUntil", 0L, "last", bookingId).await()
    }

    /**
     * Khusus admin: samakan kalender dengan status semua pesanan (termasuk pesanan lama).
     * Dipanggil setiap ada perubahan pesanan selagi layar admin terbuka.
     */
    fun syncWhileOpen(scope: CoroutineScope): ListenerRegistration =
        db.collection("bookings").addSnapshotListener { snap, _ ->
            val docs = snap?.documents ?: return@addSnapshotListener
            scope.launch {
                // Beri jeda agar tidak berebut jaringan dengan pemuatan layar.
                kotlinx.coroutines.delay(3000)
                runCatching { sync(docs) }
            }
        }

    private suspend fun sync(docs: List<DocumentSnapshot>) {
        val today = LocalDate.now()
        docs.mapNotNull { d -> runCatching { OrderRepository.parseBooking(d) }.getOrNull() }
            .filter { !it.returnDate.isBefore(today) }
            .groupBy { it.carId }
            .forEach { (carId, bookings) ->
                val changes = bookings.associate { b ->
                    val payment = if (b.rawStatus == "pending") OrderRepository.loadPayment(b.bookingId) else null
                    val status = deriveOrderStatus(b.rawStatus, payment, b.createdAtMillis, System.currentTimeMillis())
                    val busy = status == OrderStatus.WAITING_PAYMENT || status == OrderStatus.WAITING_VERIFICATION ||
                        status == OrderStatus.CONFIRMED || status == OrderStatus.ONGOING
                    val hold = if (status == OrderStatus.WAITING_PAYMENT) {
                        (b.createdAtMillis ?: System.currentTimeMillis()) + PaymentInfo.PAYMENT_WINDOW_MS
                    } else 0L
                    val userId = docs.first { it.id == b.bookingId }.getString("userId")
                    b.bookingId to if (busy) mapOf(
                        "from" to b.pickupDate.toString(), "to" to b.returnDate.toString(),
                        "userId" to userId, "holdUntil" to hold
                    ) else FieldValue.delete()
                }
                // merge: slot yang baru dibuat penyewa lain tidak ikut tertimpa.
                doc(carId).set(mapOf("slots" to changes), SetOptions.merge()).await()
            }
    }
}

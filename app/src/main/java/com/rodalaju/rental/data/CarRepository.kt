package com.rodalaju.rental.data

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.rodalaju.rental.R
import kotlinx.coroutines.tasks.await

/**
 * Data mobil. Seluruh katalog diambil dari Firestore (koleksi "cars"); tidak ada data mobil di kode.
 * Foto mobil juga di Firestore (lihat CarPhotoRepository).
 */
object CarRepository {

    private val db get() = FirebaseFirestore.getInstance()

    /** Daftar yang dipakai UI. */
    var cars: List<Car> = emptyList()
        private set

    private val favoriteIds = mutableSetOf<Int>()

    fun byId(id: Int): Car? = cars.firstOrNull { it.id == id }

    /** Mobil di kota yang dipilih penyewa (UserLocation.city == null berarti semua lokasi). */
    fun inSelectedCity(car: Car): Boolean =
        car.status != "inactive" &&
            UserLocation.city.let { it == null || car.city.equals(it, ignoreCase = true) }

    /** Jumlah mobil di [city] (null = semua lokasi). */
    fun countInCity(city: String?): Int =
        cars.count { it.status != "inactive" && (city == null || it.city.equals(city, ignoreCase = true)) }

    /**
     * Mobil untuk Beranda di kota terpilih; key == null berarti semua tipe.
     * Bila di kota itu belum ada mobil berlabel populer, tampilkan yang ulasannya terbanyak.
     */
    fun popular(key: String?): List<Car> {
        val base = cars.filter { inSelectedCity(it) && (key == null || it.category == key) }
        return base.filter { it.popular }.ifEmpty { base.sortedByDescending { it.reviews }.take(4) }
    }

    fun isFavorite(id: Int): Boolean = id in favoriteIds

    // ---------- Firestore: mobil ----------

    /** Ambil semua mobil dari Firestore (koleksi "cars"). */
    suspend fun load() {
        val snap = db.collection("cars").get().await()
        cars = snap.documents.mapNotNull { carFromDoc(it) }.sortedBy { it.id }
    }

    private fun resOf(name: String?, fallback: Int): Int = DrawableNames.resOf(name, fallback)

    private fun carFromDoc(d: DocumentSnapshot): Car? {
        val id = (d.getLong("id") ?: d.id.toLongOrNull() ?: return null).toInt()
        return Car(
            id = id,
            name = d.getString("name") ?: return null,
            category = d.getString("category").orEmpty(),
            badgeLabel = d.getString("badgeLabel").orEmpty(),
            badgeIcon = resOf(d.getString("badgeIcon"), R.drawable.ic_star),
            badgeStyle = runCatching { BadgeStyle.valueOf(d.getString("badgeStyle").orEmpty()) }
                .getOrDefault(BadgeStyle.DARK),
            year = d.getLong("year")?.toInt() ?: 0,
            rating = d.getDouble("rating") ?: 0.0,
            reviews = d.getLong("reviews")?.toInt() ?: 0,
            transmission = d.getString("transmission").orEmpty(),
            seats = d.getLong("seats")?.toInt() ?: 5,
            fuel = d.getString("fuel").orEmpty(),
            pricePerDay = d.getLong("pricePerDay") ?: 0L,
            image = CarImage.of(d.getString("thumb")),
            popular = d.getBoolean("popular") == true,
            subtitle = d.getString("subtitle").orEmpty(),
            overlayTag = d.getString("overlayTag").orEmpty(),
            location = d.getString("location").orEmpty(),
            hostLabel = d.getString("hostLabel").orEmpty(),
            hostVerified = d.getBoolean("hostVerified") ?: true,
            priceNote = d.getString("priceNote").orEmpty(),
            priceNoteStyle = runCatching { NoteStyle.valueOf(d.getString("priceNoteStyle").orEmpty()) }
                .getOrDefault(NoteStyle.MUTED),
            available = d.getBoolean("available") ?: true,
            availableNote = d.getString("availableNote").orEmpty(),
            lastSpecIcon = resOf(d.getString("lastSpecIcon"), R.drawable.ic_calendar_today),
            lastSpecLabel = d.getString("lastSpecLabel"),
            variant = d.getString("variant").orEmpty(),
            plate = d.getString("plate").orEmpty(),
            color = d.getString("color").orEmpty(),
            status = d.getString("status")?.takeIf { it in STATUSES } ?: "active"
        )
    }

    // ---------- Admin: tambah / ubah mobil ----------

    val STATUSES = setOf("active", "service", "inactive")

    /** Data isian form admin. [id] == null berarti mobil baru. */
    data class CarForm(
        val id: Int?,
        val name: String,
        val variant: String,
        val plate: String,
        val color: String,
        val year: Int,
        val category: String,
        val transmission: String,
        val seats: Int,
        val fuel: String,
        val pricePerDay: Long,
        val status: String,
        val location: String
    )

    /** Simpan ke Firestore (hanya admin yang diizinkan Rules). Mobil baru mendapat id berikutnya. */
    suspend fun saveCar(f: CarForm, photos: List<ByteArray>, thumb: ByteArray?): Int {
        val id = f.id ?: ((cars.maxOfOrNull { it.id } ?: 0) + 1)
        val data = mutableMapOf<String, Any?>(
            "id" to id, "name" to f.name, "variant" to f.variant, "plate" to f.plate, "color" to f.color,
            "year" to f.year, "category" to f.category, "transmission" to f.transmission, "seats" to f.seats,
            "fuel" to f.fuel, "pricePerDay" to f.pricePerDay,
            "status" to f.status, "available" to (f.status == "active"), "location" to f.location,
            "subtitle" to if (f.variant.isBlank()) "${f.year}" else "Varian ${f.variant} \u2022 ${f.year}"
        )
        if (f.id == null) {
            val (badge, icon, style) = when {
                f.fuel == "Hybrid" -> Triple("Hybrid", "ic_bolt", "DARK")
                f.year >= 2024 -> Triple("Terbaru", "ic_star", "AMBER")
                f.category == "SUV" -> Triple("Tangguh", "ic_verified", "DARK")
                f.category == "Hatchback" -> Triple("Hemat", "ic_bolt", "DARK")
                else -> Triple("Keluarga", "ic_verified", "DARK")
            }
            data += mapOf(
                "badgeLabel" to badge, "badgeIcon" to icon, "badgeStyle" to style,
                "popular" to false, "overlayTag" to "Unit Siap Sewa", "hostLabel" to "Mitra Resmi",
                "hostVerified" to true, "priceNote" to "", "priceNoteStyle" to "MUTED",
                "availableNote" to "", "lastSpecIcon" to "ic_calendar_today",
                "rating" to 0.0, "reviews" to 0
            )
        }
        db.collection("cars").document(id.toString()).set(data, SetOptions.merge()).await()
        if (thumb != null) CarPhotoRepository.replace(id, photos, thumb)
        refreshOne(id)
        return id
    }

    /** Ubah status unit: active (tersedia), service, atau inactive (disembunyikan dari penyewa). */
    suspend fun setStatus(id: Int, status: String) {
        require(status in STATUSES)
        db.collection("cars").document(id.toString())
            .set(mapOf("status" to status, "available" to (status == "active")), SetOptions.merge()).await()
        refreshOne(id)
    }

    /** Baca ulang satu dokumen mobil; rating & jumlah ulasan lokal (dari koleksi reviews) dipertahankan. */
    private suspend fun refreshOne(id: Int) {
        val fresh = carFromDoc(db.collection("cars").document(id.toString()).get().await()) ?: return
        val old = cars.firstOrNull { it.id == id }
        val merged = if (old != null) fresh.copy(reviews = old.reviews, rating = old.rating)
        else fresh.copy(reviews = 0, rating = 0.0)
        cars = (cars.filter { it.id != id } + merged).sortedBy { it.id }
    }

    // ---------- Rating & jumlah ulasan (dihitung dari koleksi reviews) ----------

    /** Terapkan statistik ulasan ke semua mobil. Mobil tanpa ulasan menjadi 0 ulasan. */
    fun applyReviewStats(stats: Map<Int, ReviewStats>) {
        cars = cars.map { car ->
            val s = stats[car.id]
            car.copy(reviews = s?.count ?: 0, rating = s?.average ?: 0.0)
        }
    }

    /** Terapkan statistik ulasan untuk satu mobil (mis. setelah daftar ulasannya dimuat ulang). */
    fun applyReviewStats(carId: Int, stats: ReviewStats) {
        cars = cars.map { if (it.id == carId) it.copy(reviews = stats.count, rating = stats.average) else it }
    }

    // ---------- Firestore: favorit (users/{uid}/favorites/{carId}) ----------

    suspend fun loadFavorites() {
        val uid = AuthRepository.currentUid ?: return
        val ids = db.collection("users").document(uid).collection("favorites")
            .get().await().documents.mapNotNull { it.id.toIntOrNull() }
        favoriteIds.clear()
        favoriteIds.addAll(ids)
    }

    fun clearFavorites() = favoriteIds.clear()

    /** @return status favorit setelah di-toggle (tersimpan juga ke Firestore) */
    fun toggleFavorite(id: Int): Boolean {
        val nowFav = if (favoriteIds.remove(id)) false else favoriteIds.add(id)
        val uid = AuthRepository.currentUid
        if (uid != null) {
            val ref = db.collection("users").document(uid).collection("favorites").document(id.toString())
            if (nowFav) {
                ref.set(mapOf("carId" to id, "createdAt" to FieldValue.serverTimestamp()))
            } else {
                ref.delete()
            }
        }
        return nowFav
    }

    // ---------- Pencarian & filter (Daftar Mobil) ----------

    fun matchesQuick(car: Car, quick: QuickFilter): Boolean = when (quick) {
        QuickFilter.ALL -> true
        QuickFilter.AVAILABLE -> car.available
        QuickFilter.SUV -> car.category == "SUV"
        QuickFilter.MPV -> car.category == "MPV"
        QuickFilter.MATIC -> car.transmission == "Matic"
        QuickFilter.MANUAL -> car.transmission == "Manual"
    }

    fun matchesFilter(car: Car, f: FilterState): Boolean {
        if (car.pricePerDay > f.maxPrice) return false
        if (f.transmission != null && car.transmission != f.transmission) return false
        if (f.fuels.isNotEmpty() && car.fuel !in f.fuels) return false
        val seatOk = when (f.seats) {
            null -> true
            SeatGroup.S45 -> car.seats in 4..5
            SeatGroup.S7 -> car.seats == 7
            SeatGroup.S8PLUS -> car.seats >= 8
        }
        return seatOk
    }

    fun quickCount(quick: QuickFilter): Int = cars.count { inSelectedCity(it) && matchesQuick(it, quick) }

    fun countFor(f: FilterState): Int = cars.count { inSelectedCity(it) && matchesFilter(it, f) }

    fun search(query: String, quick: QuickFilter, filter: FilterState, sort: SortOption): List<Car> {
        val q = query.trim().lowercase()
        val result = cars.filter { car ->
            inSelectedCity(car) && matchesQuick(car, quick) && matchesFilter(car, filter) &&
                (q.isEmpty() || car.name.lowercase().contains(q) ||
                    car.subtitle.lowercase().contains(q) || car.category.lowercase().contains(q))
        }
        return when (sort) {
            SortOption.POPULAR -> result.sortedByDescending { it.reviews }
            SortOption.PRICE -> result.sortedBy { it.pricePerDay }
            SortOption.RATING -> result.sortedByDescending { it.rating }
            SortOption.YEAR -> result.sortedByDescending { it.year }
        }
    }
}

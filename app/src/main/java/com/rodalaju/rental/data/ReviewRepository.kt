package com.rodalaju.rental.data

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/** Satu ulasan penyewa untuk sebuah mobil (dokumen reviews/{bookingId}). */
data class CarReview(
    val id: String,
    val author: String,
    val rating: Int,
    val text: String,
    val tags: List<String>,
    val createdAtMillis: Long?,
    /** Foto ulasan (JPEG Base64, maks 3), sama seperti yang dikirim dari form ulasan. */
    val photos: List<String> = emptyList()
)

/** Jumlah ulasan & rata-rata bintang satu mobil (dihitung dari koleksi reviews). */
data class ReviewStats(val count: Int, val average: Double)

/** Ulasan mobil dari Firestore. Hanya ulasan dengan visible = true (admin bisa menyembunyikan). */
object ReviewRepository {
    private val db get() = FirebaseFirestore.getInstance()

    private const val CACHE_MS = 60_000L
    private val cache = mutableMapOf<Int, Pair<Long, List<CarReview>>>()

    /**
     * Semua ulasan mobil [carId], terbaru di atas. Dua filter kesamaan (carId + visible) tidak
     * butuh indeks komposit; urutan dilakukan di sini. Hasil disimpan 1 menit supaya kartu ulasan
     * di Detail Mobil dan halaman Semua Ulasan tidak mengunduh dua kali.
     * Melempar exception bila gagal dibaca (agar layar bisa menampilkan tombol "Coba lagi").
     */
    suspend fun loadCarReviews(carId: Int, forceRefresh: Boolean = false): List<CarReview> {
        val hit = cache[carId]
        val now = System.currentTimeMillis()
        if (!forceRefresh && hit != null && now - hit.first < CACHE_MS) return hit.second

        val docs = db.collection("reviews")
            .whereEqualTo("carId", carId)
            .whereEqualTo("visible", true)
            .limit(200)
            .get().await().documents

        val list = docs.mapNotNull { d ->
            val rating = d.getLong("carRating")?.toInt() ?: return@mapNotNull null
            CarReview(
                id = d.id,
                author = d.getString("authorName")?.takeIf { it.isNotBlank() } ?: "Pelanggan",
                rating = rating.coerceIn(1, 5),
                text = d.getString("text").orEmpty().trim(),
                tags = (d.get("carTags") as? List<*>)?.filterIsInstance<String>().orEmpty(),
                createdAtMillis = d.getTimestamp("createdAt")?.toDate()?.time,
                photos = (d.get("photos") as? List<*>)?.filterIsInstance<String>()
                    ?.filter { it.isNotBlank() }?.take(REVIEW_MAX_PHOTOS).orEmpty()
            )
        }.sortedByDescending { it.createdAtMillis ?: 0L }

        cache[carId] = now to list
        // Samakan angka rating & jumlah ulasan mobil ini dengan ulasan yang benar-benar ada
        CarRepository.applyReviewStats(carId, statsOf(list.map { it.rating }))
        return list
    }

    /**
     * Rating & jumlah ulasan SEMUA mobil sekaligus, dihitung dari ulasan yang tampil (visible = true).
     * Dipakai saat login supaya Beranda, Daftar Mobil, Favorit, dan Detail Mobil menampilkan angka asli.
     * Melempar exception bila gagal dibaca.
     */
    suspend fun loadAllStats(): Map<Int, ReviewStats> {
        val docs = db.collection("reviews")
            .whereEqualTo("visible", true)
            .limit(1000)
            .get().await().documents
        return docs.mapNotNull { d ->
            val carId = d.getLong("carId")?.toInt() ?: return@mapNotNull null
            val rating = d.getLong("carRating")?.toInt() ?: return@mapNotNull null
            carId to rating.coerceIn(1, 5)
        }.groupBy({ it.first }, { it.second })
            .mapValues { (_, ratings) -> statsOf(ratings) }
    }

    private fun statsOf(ratings: List<Int>): ReviewStats =
        if (ratings.isEmpty()) ReviewStats(0, 0.0)
        else ReviewStats(ratings.size, Math.round(ratings.average() * 10) / 10.0)

    /** Dipanggil setelah pengguna mengirim ulasan baru agar daftar berikutnya mengambil data segar. */
    fun invalidate(carId: Int) {
        cache.remove(carId)
    }
}

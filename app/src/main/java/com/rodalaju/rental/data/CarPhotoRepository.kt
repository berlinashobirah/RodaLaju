package com.rodalaju.rental.data

import android.util.Base64
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/**
 * Foto mobil disimpan seperti e-KTP/SIM (Base64 di Firestore):
 *   cars/{id}/photos/{0..5} field "data"; cars/{id} field "thumb" untuk kartu daftar.
 */
object CarPhotoRepository {
    const val MAX_PHOTOS = 6
    const val MAX_PHOTO_BYTES = 200_000
    const val MAX_THUMB_BYTES = 40_000

    private fun car(id: Int) = FirebaseFirestore.getInstance().collection("cars").document(id.toString())

    private fun encode(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)

    suspend fun load(id: Int): List<CarImage> =
        car(id).collection("photos").get().await().documents
            .sortedBy { it.id }
            .map { CarImage.of(it.getString("data")) }

    /** Ganti semua foto mobil; foto pertama menjadi sampul. */
    suspend fun replace(id: Int, photos: List<ByteArray>, thumb: ByteArray) {
        val batch = FirebaseFirestore.getInstance().batch()
        for (i in 0 until MAX_PHOTOS) {
            val ref = car(id).collection("photos").document(i.toString())
            if (i < photos.size) batch.set(ref, mapOf("data" to encode(photos[i]))) else batch.delete(ref)
        }
        batch.update(car(id), "thumb", encode(thumb))
        batch.commit().await()
    }
}

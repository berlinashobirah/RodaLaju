package com.rodalaju.rental.data

/**
 * Isi dokumen reviews/{bookingId} (satu ulasan per pesanan, dokumen perancangan bagian 10.7):
 *  userId, bookingId, carId, carName, driverId (opsional), carRating (1-5), carTags (array teks),
 *  driverRating (1-5, opsional), driverTags (array teks), text (maks 500), photos (maks 3, JPEG Base64),
 *  authorName, visible (admin dapat menyembunyikan), createdAt.
 */
class ReviewForm(
    val carRating: Int,
    val carTags: List<String>,
    val driverRating: Int?,
    val driverTags: List<String>,
    val text: String,
    val photos: List<ByteArray>
)

/** Batas ukuran per foto ulasan (3 foto + teks harus muat < 1 MiB per dokumen Firestore). */
const val REVIEW_PHOTO_MAX_BYTES = 180_000
const val REVIEW_MAX_PHOTOS = 3
const val REVIEW_MAX_CHARS = 500

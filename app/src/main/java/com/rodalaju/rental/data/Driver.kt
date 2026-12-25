package com.rodalaju.rental.data

import java.time.LocalDate

/**
 * Isi dokumen drivers/{driverId} (diisi admin). Semua opsional kecuali name; bagian layar yang kosong disembunyikan.
 *  name, nickname, birthDate (yyyy-MM-dd) atau age, gender, city (domisili)
 *  experienceYears, tripsCompleted, rating (angka), reviewCount, specialty
 *  simType ("A"), simExpiry (yyyy-MM-dd), simVerified (Boolean), skckVerified (Boolean)
 *  certificates (array teks), bio, languages (array teks), routes (array teks)
 *  photoBase64 (foto JPEG, sama seperti foto dokumen)
 */
data class DriverProfile(
    val id: String,
    val name: String,
    val nickname: String?,
    val age: Int?,
    val gender: String?,
    val city: String?,
    val experienceYears: Int?,
    val tripsCompleted: Int?,
    val rating: Double?,
    val reviewCount: Int?,
    val specialty: String?,
    val simType: String?,
    val simExpiry: LocalDate?,
    val simVerified: Boolean,
    val skckVerified: Boolean,
    val certificates: List<String>,
    val bio: String?,
    val languages: List<String>,
    val routes: List<String>,
    val photo: ByteArray?
)

/** Isi dokumen drivers/{driverId}/reviews/{id}: authorName, rating (1-5), text, carName, createdAt, tags (opsional, array teks). */
data class DriverReview(
    val author: String,
    val rating: Int,
    val text: String,
    val carName: String?,
    val createdAtMillis: Long?,
    /** Label singkat (mis. "Sangat Tepat Waktu"); dari drivers/{id}/reviews.tags atau reviews.driverTags. */
    val tags: List<String> = emptyList()
)

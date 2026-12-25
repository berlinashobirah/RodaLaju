package com.rodalaju.rental.data

import androidx.annotation.DrawableRes
import com.rodalaju.rental.R

enum class BadgeStyle { DARK, AMBER }

/** Gaya teks catatan harga pada kartu daftar mobil. */
enum class NoteStyle { GREEN, MUTED }

data class Car(
    val id: Int,
    val name: String,
    /** Kunci filter: SUV, MPV, Sedan, Hatchback, HiAce */
    val category: String,
    val badgeLabel: String,
    @DrawableRes val badgeIcon: Int,
    val badgeStyle: BadgeStyle,
    val year: Int,
    val rating: Double,
    val reviews: Int,
    /** "Matic" atau "Manual" */
    val transmission: String,
    val seats: Int,
    /** Bensin, Diesel, atau Hybrid */
    val fuel: String,
    val pricePerDay: Long,
    val image: CarImage,
    /** Tampil di Beranda ("Mobil Populer") */
    val popular: Boolean = false,
    // --- khusus kartu Daftar Mobil ---
    val subtitle: String = "",
    val overlayTag: String = "",
    val location: String = "",
    val hostLabel: String = "",
    val hostVerified: Boolean = true,
    val priceNote: String = "",
    val priceNoteStyle: NoteStyle = NoteStyle.MUTED,
    val available: Boolean = true,
    val availableNote: String = "",
    @DrawableRes val lastSpecIcon: Int = R.drawable.ic_calendar_today,
    val lastSpecLabel: String? = null,
    /** Varian/tipe, mis. "G", "VRZ" (opsional) */
    val variant: String = "",
    // --- diatur admin (Kelola Mobil) ---
    val plate: String = "",
    val color: String = "",
    /** active | service | inactive */
    val status: String = "active"
) {
    val transmissionLong: String get() = if (transmission == "Matic") "Otomatis" else transmission
    val lastSpec: String get() = lastSpecLabel ?: year.toString()
}

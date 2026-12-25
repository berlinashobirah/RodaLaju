package com.rodalaju.rental.data

enum class QuickFilter { ALL, AVAILABLE, SUV, MPV, MATIC, MANUAL }

enum class SortOption { POPULAR, PRICE, RATING, YEAR }

enum class SeatGroup { S45, S7, S8PLUS }

/** Filter dari bottom sheet "Filter Pencarian". */
data class FilterState(
    val maxPrice: Long = MAX_PRICE,
    /** null = semua, atau "Matic" / "Manual" */
    val transmission: String? = null,
    /** kosong = semua; isi: "Bensin", "Diesel", "Hybrid" */
    val fuels: Set<String> = emptySet(),
    val seats: SeatGroup? = null
) {
    /** Jumlah filter aktif (untuk badge di tombol filter). */
    val activeCount: Int
        get() = (if (maxPrice < MAX_PRICE) 1 else 0) +
            (if (transmission != null) 1 else 0) +
            (if (fuels.isNotEmpty()) 1 else 0) +
            (if (seats != null) 1 else 0)

    companion object {
        const val MIN_PRICE = 300_000L
        const val MAX_PRICE = 2_500_000L
    }
}

package com.rodalaju.rental.data

/**
 * Aturan tarif sesuai "Dokumen Perancangan Aplikasi RodaLaju (Revisi)" bagian 3.3 (tanpa deposit).
 * Tarif driver, luar kota, BBM, dan denda keterlambatan dapat diubah admin (Laporan & Tarif -> Tarif & Denda)
 * dan dibaca dari [PricingConfig]; tarif lain (kerusakan, kehilangan, dll.) tetap konstanta di sini.
 */
object PricingPolicy {
    /** Sopir dalam kota (12 jam). */
    val DRIVER_IN_TOWN_PER_DAY: Long get() = PricingConfig.current.driverInTownPerDay

    /** Sopir luar kota. */
    val DRIVER_OUT_TOWN_PER_DAY: Long get() = PricingConfig.current.driverOutTownPerDay

    /** Tambahan biaya luar kota untuk Lepas Kunci: persen dari biaya sewa mobil. */
    const val OUT_OF_TOWN_PERCENT = 35

    // ---- Biaya tambahan saat pengembalian (dokumen bagian 5.3 - 5.6); ditampilkan di Syarat & Ketentuan ----
    /** BBM kurang: selisih harga BBM + biaya layanan ini. */
    const val FUEL_SERVICE_FEE = 25_000L

    /** Alternatif sederhana: per strip indikator BBM yang kurang. */
    val FUEL_PER_STRIP: Long get() = PricingConfig.current.fuelPerStrip

    /** Noda jok / karpet yang sulit dibersihkan. */
    const val STAIN_FEE = 50_000L

    const val SCRATCH_PER_PANEL = 300_000L
    const val DENT_MIN_PER_PANEL = 500_000L
    const val LOST_KEY = 1_500_000L
    const val LOST_STNK = 500_000L
    const val LOST_PLATE = 1_000_000L

    /** Masa toleransi keterlambatan pengembalian (jam), bagian 5.1. */
    val LATE_TOLERANCE_HOURS: Int get() = PricingConfig.current.lateToleranceHours

    /** Denda keterlambatan per jam setelah masa toleransi. */
    val LATE_FEE_PER_HOUR: Long get() = PricingConfig.current.lateFeePerHour
}

/** Kebijakan pembatalan, bagian 5.7 dokumen perancangan. */
object CancellationPolicy {
    const val ADMIN_FEE = 25_000L

    enum class Tier { UNPAID, OVER_48H, BETWEEN_24_48H, UNDER_24H }

    /** @param minutesBeforePickup selisih sekarang -> waktu ambil (boleh negatif bila sudah lewat). */
    fun tier(minutesBeforePickup: Long, hasPaid: Boolean): Tier = when {
        !hasPaid -> Tier.UNPAID
        minutesBeforePickup > 48 * 60 -> Tier.OVER_48H
        minutesBeforePickup >= 24 * 60 -> Tier.BETWEEN_24_48H
        else -> Tier.UNDER_24H
    }

    /** Estimasi dana kembali: >48 jam = 100% - biaya admin, 24-48 jam = 50%, selain itu 0. */
    fun refund(total: Long, tier: Tier): Long = when (tier) {
        Tier.OVER_48H -> (total - ADMIN_FEE).coerceAtLeast(0L)
        Tier.BETWEEN_24_48H -> total * 50 / 100
        else -> 0L
    }
}

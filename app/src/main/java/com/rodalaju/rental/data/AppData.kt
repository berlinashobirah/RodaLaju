package com.rodalaju.rental.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

object AppData {
    /** Batas tunggu: koneksi lambat/putus tidak boleh menahan layar lebih lama dari ini. */
    private const val PRELOAD_TIMEOUT_MS = 10_000L

    /**
     * Muat data bersama setelah login. Daftar mobil, favorit & statistik ulasan diunduh BERSAMAAN (dulu berurutan),
     * dan dibatasi waktu. Gagal/timeout tidak fatal, tetapi daftar mobil akan kosong sampai data berhasil dimuat.
     */
    suspend fun preload() {
        withTimeoutOrNull(PRELOAD_TIMEOUT_MS) {
            coroutineScope {
                val cars = async { runCatching { CarRepository.load() } }
                val favorites = async { runCatching { CarRepository.loadFavorites() } }
                val reviewStats = async { runCatching { ReviewRepository.loadAllStats() } }
                val pricing = async { runCatching { PricingConfig.load() } }   // tarif & denda yang diatur admin
                pricing.await()
                cars.await()
                favorites.await()
                // Dipasang SETELAH daftar mobil selesai dimuat agar tidak tertimpa angka lama
                reviewStats.await().getOrNull()?.let { CarRepository.applyReviewStats(it) }
            }
        }
    }
}

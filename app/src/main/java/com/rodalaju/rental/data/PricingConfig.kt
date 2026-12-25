package com.rodalaju.rental.data

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/** Tarif & denda yang bisa diubah admin (layar Laporan & Tarif -> tab Tarif & Denda). */
data class PricingValues(
    val driverInTownPerDay: Long,
    val driverOutTownPerDay: Long,
    /** Masa toleransi keterlambatan (jam) sebelum denda dihitung. */
    val lateToleranceHours: Int,
    val lateFeePerHour: Long,
    val fuelPerStrip: Long,
    /** Biaya antar unit per km (jarak jalan showroom -> alamat). */
    val deliveryFeePerKm: Long
) {
    /** null bila semua isian wajar; selain itu pesan kesalahan. */
    fun problem(): String? = when {
        driverInTownPerDay !in 0..5_000_000 || driverOutTownPerDay !in 0..5_000_000 -> "Tarif driver harus Rp0 - Rp5.000.000."
        lateToleranceHours !in 0..12 -> "Toleransi keterlambatan harus 0 - 12 jam."
        lateFeePerHour !in 0..5_000_000 -> "Denda per jam harus Rp0 - Rp5.000.000."
        fuelPerStrip !in 0..5_000_000 -> "Biaya BBM per strip harus Rp0 - Rp5.000.000."
        deliveryFeePerKm !in 0..1_000_000 -> "Biaya antar per km harus Rp0 - Rp1.000.000."
        else -> null
    }
}

/**
 * Tarif aktif. Disimpan di Firestore settings/pricing (semua pengguna login boleh membaca, hanya admin
 * yang menulis). Dimuat saat aplikasi dibuka ([AppData.preload]); bila gagal dimuat, dipakai [DEFAULTS].
 * [PricingPolicy] dan [CheckInPolicy] membaca nilai dari sini, jadi semua layar ikut berubah.
 */
object PricingConfig {

    val DEFAULTS = PricingValues(
        driverInTownPerDay = 150_000L,
        driverOutTownPerDay = 250_000L,
        lateToleranceHours = 1,
        lateFeePerHour = 50_000L,
        fuelPerStrip = 20_000L,
        deliveryFeePerKm = 20_000L
    )

    @Volatile
    var current: PricingValues = DEFAULTS
        private set

    private val doc get() = FirebaseFirestore.getInstance().collection("settings").document("pricing")

    suspend fun load() {
        val d = doc.get().await()
        if (!d.exists()) {
            current = DEFAULTS
            return
        }
        val base = DEFAULTS
        val loaded = PricingValues(
            driverInTownPerDay = d.getLong("driverInTownPerDay") ?: base.driverInTownPerDay,
            driverOutTownPerDay = d.getLong("driverOutTownPerDay") ?: base.driverOutTownPerDay,
            lateToleranceHours = d.getLong("lateToleranceHours")?.toInt() ?: base.lateToleranceHours,
            lateFeePerHour = d.getLong("lateFeePerHour") ?: base.lateFeePerHour,
            fuelPerStrip = d.getLong("fuelPerStrip") ?: base.fuelPerStrip,
            deliveryFeePerKm = d.getLong("deliveryFeePerKm") ?: base.deliveryFeePerKm
        )
        // Dokumen yang tidak wajar diabaikan agar harga tidak rusak.
        current = if (loaded.problem() == null) loaded else base
    }

    /** Simpan (hanya admin yang lolos Security Rules). */
    suspend fun save(values: PricingValues) {
        values.problem()?.let { error(it) }
        doc.set(
            mapOf(
                "driverInTownPerDay" to values.driverInTownPerDay,
                "driverOutTownPerDay" to values.driverOutTownPerDay,
                "lateToleranceHours" to values.lateToleranceHours,
                "lateFeePerHour" to values.lateFeePerHour,
                "fuelPerStrip" to values.fuelPerStrip,
                "deliveryFeePerKm" to values.deliveryFeePerKm,
                "updatedAt" to FieldValue.serverTimestamp(),
                "updatedBy" to AuthRepository.currentUid
            )
        ).await()
        current = values
    }
}

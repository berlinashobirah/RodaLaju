package com.rodalaju.rental.data

import androidx.annotation.DrawableRes
import com.rodalaju.rental.R

data class Facility(@DrawableRes val icon: Int, val title: String, val desc: String)

/** Informasi tambahan untuk halaman Detail Mobil. Dihitung dari data mobil di database. */
data class CarDetailInfo(
    val chipLabel: String,
    @DrawableRes val chipIcon: Int,
    val fullName: String,
    val trips: Int,
    val area: String,
    val transmissionDetail: String,
    val fuelDetail: String,
    val facilities: List<Facility>,
    val description1: String,
    val description2: String
)

object CarDetails {

    private val basicFacilities = listOf(
        Facility(R.drawable.ic_ac_unit, "AC Dingin", "Kabin sejuk dan nyaman untuk perjalanan dalam maupun luar kota"),
        Facility(R.drawable.ic_verified, "Pengecekan Sebelum Serah Terima", "Unit diperiksa kondisinya sebelum diserahkan kepada penyewa"),
        Facility(R.drawable.ic_medical_services, "Emergency Kit & Kotak P3K", "Perlengkapan darurat tersedia di dalam unit")
    )

    /** Info detail otomatis untuk armada yang belum punya data detail khusus (semua armada dari database). */
    private fun generated(car: Car): CarDetailInfo {
        val fullName = if (car.variant.isEmpty()) car.name else "${car.name} ${car.variant}"
        return CarDetailInfo(
            chipLabel = "${car.category} ${car.fuel}",
            chipIcon = R.drawable.ic_verified,
            fullName = fullName,
            trips = car.reviews,
            area = car.location,
            transmissionDetail = car.transmission,
            fuelDetail = car.fuel,
            facilities = basicFacilities,
            description1 = "$fullName tahun ${car.year} dengan kapasitas ${car.seats} penumpang dan transmisi ${car.transmission.lowercase()}.",
            description2 = "Unit diperiksa sebelum diserahterimakan dan siap untuk keperluan keluarga, dinas, maupun perjalanan luar kota."
        )
    }

    fun of(carId: Int): CarDetailInfo? {
        return CarRepository.byId(carId)?.let { generated(it) }
    }
}

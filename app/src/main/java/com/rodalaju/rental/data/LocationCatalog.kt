package com.rodalaju.rental.data

import android.location.Location

/** Satu titik pool / area layanan: "Kecamatan, Kota" + koordinat perkiraan pusat area. */
data class ServiceArea(val district: String, val city: String, val lat: Double, val lng: Double) {
    val label: String get() = "$district, $city"
}

/**
 * Daftar area layanan RodaLaju. Dipakai untuk:
 *  - lokasi tiap mobil (field "location" di Firestore, mis. "Kemang, Jakarta Selatan")
 *  - pilihan kota di bottom sheet Pilih Lokasi
 *  - mencari kota terdekat dari GPS HP
 * Koordinat adalah perkiraan pusat area (boleh disesuaikan).
 */
object LocationCatalog {

    val areas: List<ServiceArea> = listOf(
        ServiceArea("Kemang", "Jakarta Selatan", -6.2607, 106.8137),
        ServiceArea("Cilandak", "Jakarta Selatan", -6.2913, 106.7999),
        ServiceArea("Menteng", "Jakarta Pusat", -6.1963, 106.8309),
        ServiceArea("Tanah Abang", "Jakarta Pusat", -6.2016, 106.8137),
        ServiceArea("Kebon Jeruk", "Jakarta Barat", -6.1925, 106.7699),
        ServiceArea("Karawaci", "Tangerang", -6.2244, 106.6077),
        ServiceArea("Cipondoh", "Tangerang", -6.1846, 106.6798),
        ServiceArea("Harapan Indah", "Bekasi", -6.1885, 106.9798),
        ServiceArea("Jatiasih", "Bekasi", -6.3000, 106.9600),
        ServiceArea("Margonda", "Depok", -6.3725, 106.8323),
        ServiceArea("Cinere", "Depok", -6.3330, 106.7840),
        ServiceArea("Pajajaran", "Bogor", -6.5950, 106.8060),
        ServiceArea("Sentul", "Bogor", -6.5650, 106.8590),
        ServiceArea("Dago", "Bandung", -6.8846, 107.6136),
        ServiceArea("Buah Batu", "Bandung", -6.9480, 107.6340)
    )

    /** Kota layanan (urutan sesuai daftar area). */
    val cities: List<String> = areas.map { it.city }.distinct()

    /** Area bawaan untuk mobil [carId] (dipakai saat menyusun data awal Firestore). */
    fun areaForCar(carId: Int): ServiceArea = areas[(carId - 1).mod(areas.size)]

    /** Cari area dari teks lokasi mobil, mis. "Kemang, Jakarta Selatan". */
    fun areaOf(location: String): ServiceArea? =
        areas.firstOrNull { it.label.equals(location.trim(), ignoreCase = true) }

    /** Area terdekat dari koordinat HP beserta jaraknya (km). */
    fun nearest(lat: Double, lng: Double): Pair<ServiceArea, Double> =
        areas.map { it to distanceKm(lat, lng, it.lat, it.lng) }.minBy { it.second }

    fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val out = FloatArray(1)
        Location.distanceBetween(lat1, lng1, lat2, lng2, out)
        return out[0] / 1000.0
    }
}

/** Titik showroom RodaLaju di satu kota: asal pengantaran unit dan dasar hitungan jarak/biaya antar. */
data class Showroom(val city: String, val name: String, val address: String, val lat: Double, val lng: Double)

/**
 * Satu showroom per kota layanan. Biaya "Antar ke Alamat" = tarif per km x jarak jalan dari showroom di kota
 * mobil ke alamat penyewa.
 *
 * TODO: koordinat di bawah masih perkiraan (pusat area). Ganti dengan titik showroom yang sebenarnya
 * (Google Maps -> tekan lama pada titik showroom -> salin koordinat).
 */
object ShowroomCatalog {

    val showrooms: List<Showroom> = listOf(
        Showroom("Jakarta Selatan", "Showroom RodaLaju Kemang", "Kemang, Jakarta Selatan", -6.2607, 106.8137),
        Showroom("Jakarta Pusat", "Showroom RodaLaju Menteng", "Menteng, Jakarta Pusat", -6.1963, 106.8309),
        Showroom("Jakarta Barat", "Showroom RodaLaju Kebon Jeruk", "Kebon Jeruk, Jakarta Barat", -6.1925, 106.7699),
        Showroom("Tangerang", "Showroom RodaLaju Karawaci", "Karawaci, Tangerang", -6.2244, 106.6077),
        Showroom("Bekasi", "Showroom RodaLaju Harapan Indah", "Harapan Indah, Bekasi", -6.1885, 106.9798),
        Showroom("Depok", "Showroom RodaLaju Margonda", "Margonda, Depok", -6.3725, 106.8323),
        Showroom("Bogor", "Showroom RodaLaju Pajajaran", "Pajajaran, Bogor", -6.5950, 106.8060),
        Showroom("Bandung", "Showroom RodaLaju Dago", "Dago, Bandung", -6.8846, 107.6136)
    )

    fun forCity(city: String): Showroom? = showrooms.firstOrNull { it.city.equals(city.trim(), ignoreCase = true) }

    /** Showroom di kota mobil; bila kotanya belum punya showroom, dipakai showroom terdekat dari lokasi mobil. */
    fun forCar(car: Car): Showroom {
        forCity(car.city)?.let { return it }
        val area = LocationCatalog.areaOf(car.location)
        return if (area != null) {
            showrooms.minBy { LocationCatalog.distanceKm(area.lat, area.lng, it.lat, it.lng) }
        } else showrooms.first()
    }
}

/** Kota dari lokasi mobil: bagian setelah koma terakhir ("Kemang, Jakarta Selatan" -> "Jakarta Selatan"). */
val Car.city: String get() = location.substringAfterLast(",").trim()

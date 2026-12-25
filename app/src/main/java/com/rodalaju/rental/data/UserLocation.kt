package com.rodalaju.rental.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Lokasi pilihan penyewa (disimpan di HP lewat SharedPreferences, bukan database).
 *  - [city] null berarti "Semua Lokasi"
 *  - [lat]/[lng] terisi setelah lokasi HP berhasil dideteksi (dipakai untuk menampilkan jarak)
 * Panggil [init] sekali di MainActivity.
 */
object UserLocation {

    private const val PREFS = "rodalaju_location"
    private const val KEY_CITY = "city"
    private const val KEY_LAT = "lat"
    private const val KEY_LNG = "lng"

    private var prefs: SharedPreferences? = null

    var city: String? = null
        private set
    var lat: Double? = null
        private set
    var lng: Double? = null
        private set

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        city = p.getString(KEY_CITY, null)?.takeIf { it in LocationCatalog.cities }
        if (p.contains(KEY_LAT) && p.contains(KEY_LNG)) {
            lat = p.getString(KEY_LAT, null)?.toDoubleOrNull()
            lng = p.getString(KEY_LNG, null)?.toDoubleOrNull()
        }
    }

    /** Pilih kota secara manual (null = Semua Lokasi). */
    fun choose(city: String?) {
        this.city = city
        prefs?.edit()?.putString(KEY_CITY, city)?.apply()
    }

    /** Simpan hasil deteksi GPS beserta kota layanan terdekat. */
    fun setDetected(lat: Double, lng: Double, city: String) {
        this.lat = lat
        this.lng = lng
        this.city = city
        prefs?.edit()
            ?.putString(KEY_CITY, city)
            ?.putString(KEY_LAT, lat.toString())
            ?.putString(KEY_LNG, lng.toString())
            ?.apply()
    }

    /** Jarak (km) dari lokasi HP ke area mobil, atau null bila lokasi HP belum dideteksi. */
    fun distanceKmTo(car: Car): Double? {
        val myLat = lat ?: return null
        val myLng = lng ?: return null
        val area = LocationCatalog.areaOf(car.location) ?: return null
        return LocationCatalog.distanceKm(myLat, myLng, area.lat, area.lng)
    }
}

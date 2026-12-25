package com.rodalaju.rental.data

import android.content.Context
import android.location.Geocoder
import android.location.Location
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.ceil

/** Tarif pengantaran unit. Titik asal pengantaran = showroom di kota mobil ([ShowroomCatalog]). */
object DeliveryPricing {
    /**
     * Cara menghitung biaya antar:
     *  true  = tarif per km x jarak jalan showroom -> alamat, setelah penyewa menekan "Cek Jarak"
     *  false = tarif tetap [FIXED_FEE] per titik (tanpa cek jarak)
     */
    const val PER_KM_PRICING = true

    /** Tarif tetap per titik; hanya dipakai bila [PER_KM_PRICING] = false. */
    const val FIXED_FEE = 50_000L

    /** Biaya antar per km; dapat diubah admin di Laporan & Tarif -> Tarif & Denda. */
    val FEE_PER_KM: Long get() = PricingConfig.current.deliveryFeePerKm

    /** Jarak yang ditagihkan, dibulatkan ke atas, minimal 1 km. */
    fun billedKm(km: Double): Int = ceil(km).toInt().coerceAtLeast(1)

    fun fee(km: Double): Long = billedKm(km) * FEE_PER_KM
}

data class DistanceResult(
    /** Jarak tempuh mobil (km), belum dibulatkan. */
    val km: Double,
    /** true bila rute jalan tidak tersedia sehingga dipakai perkiraan (garis lurus x 1,3). */
    val approximate: Boolean,
    val dest: GeoPoint,
    /** Rute jalan (encoded polyline); null bila hanya perkiraan. */
    val route: String?,
    /** Lama perjalanan mobil (menit). */
    val minutes: Int
)

data class GeoPoint(val lat: Double, val lng: Double)

/** Format encoded polyline (presisi 5) yang dipakai OSRM. */
object Polyline {
    fun decode(s: String): List<GeoPoint> {
        val out = mutableListOf<GeoPoint>()
        var i = 0
        var lat = 0
        var lng = 0
        fun next(): Int {
            var shift = 0
            var result = 0
            do {
                val b = s[i++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20)
            return if (result and 1 != 0) (result shr 1).inv() else result shr 1
        }
        while (i < s.length) {
            lat += next()
            lng += next()
            out += GeoPoint(lat / 1e5, lng / 1e5)
        }
        return out
    }
}

/**
 * Menghitung jarak showroom -> alamat tujuan:
 *  1. alamat -> koordinat: Geocoder bawaan Android, cadangan OpenStreetMap Nominatim
 *  2. koordinat -> jarak jalan: OSRM (gratis, tanpa API key); cadangan garis lurus x 1,3
 * Panggil dari coroutine; berjalan di Dispatchers.IO.
 */
object DistanceChecker {

    /**
     * @param origin showroom asal pengantaran (kota mobil).
     * @return null jika alamat tidak ditemukan.
     */
    suspend fun check(context: Context, address: String, origin: Showroom): DistanceResult? = withContext(Dispatchers.IO) {
        // Coba alamat apa adanya; bila tidak ketemu, tambahkan nama kota showroom supaya tidak ambigu.
        fun find(q: String) = geocodePlatform(context, q) ?: geocodeNominatim(q)
        val dest = find(address) ?: find("$address, ${origin.city}") ?: return@withContext null
        route(origin, dest)
    }

    /** Titik yang diketuk di peta -> rute dari showroom. */
    suspend fun checkPoint(dest: GeoPoint, origin: Showroom): DistanceResult =
        withContext(Dispatchers.IO) { route(origin, dest) }

    /** Koordinat -> teks alamat; bila gagal, koordinatnya sendiri. */
    suspend fun addressOf(context: Context, p: GeoPoint): String = withContext(Dispatchers.IO) {
        runCatching {
            @Suppress("DEPRECATION")
            Geocoder(context, Locale("id", "ID")).getFromLocation(p.lat, p.lng, 1)?.firstOrNull()?.getAddressLine(0)
        }.getOrNull() ?: String.format(Locale.US, "%.6f, %.6f", p.lat, p.lng)
    }

    private fun route(origin: Showroom, dest: GeoPoint): DistanceResult {
        val from = GeoPoint(origin.lat, origin.lng)
        return runCatching {
            val body = httpGet(
                "https://router.project-osrm.org/route/v1/driving/" +
                    "${from.lng},${from.lat};${dest.lng},${dest.lat}?overview=full&geometries=polyline"
            )
            val r = JSONObject(body).getJSONArray("routes").getJSONObject(0)
            DistanceResult(
                r.getDouble("distance") / 1000.0, false, dest, r.getString("geometry"),
                ceil(r.getDouble("duration") / 60.0).toInt().coerceAtLeast(1)
            )
        }.getOrElse {
            val km = straightKm(from, dest) * 1.3
            // Perkiraan kecepatan dalam kota 25 km/jam.
            DistanceResult(km, true, dest, null, ceil(km / 25.0 * 60).toInt().coerceAtLeast(1))
        }
    }

    private fun geocodePlatform(context: Context, query: String): GeoPoint? = runCatching {
        if (!Geocoder.isPresent()) return@runCatching null
        // Kotak pencarian se-Indonesia supaya hasil tidak melompat ke negara lain.
        @Suppress("DEPRECATION")
        Geocoder(context, Locale("id", "ID"))
            .getFromLocationName(query, 1, -11.0, 95.0, 6.5, 141.5)
            ?.firstOrNull()?.let { GeoPoint(it.latitude, it.longitude) }
    }.getOrNull()

    private fun geocodeNominatim(query: String): GeoPoint? = runCatching {
        val q = URLEncoder.encode(query, "UTF-8")
        val body = httpGet("https://nominatim.openstreetmap.org/search?format=json&limit=1&countrycodes=id&q=$q")
        val arr = JSONArray(body)
        if (arr.length() == 0) null
        else arr.getJSONObject(0).let { GeoPoint(it.getString("lat").toDouble(), it.getString("lon").toDouble()) }
    }.getOrNull()

    private fun straightKm(a: GeoPoint, b: GeoPoint): Double {
        val out = FloatArray(1)
        Location.distanceBetween(a.lat, a.lng, b.lat, b.lng, out)
        return out[0] / 1000.0
    }

    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("User-Agent", "RodaLaju-Android/1.0")
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}

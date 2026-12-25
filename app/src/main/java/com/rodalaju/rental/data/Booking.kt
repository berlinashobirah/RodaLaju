package com.rodalaju.rental.data

import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

enum class Guarantee { KTP_SIM, MOTORCYCLE, CORPORATE }

/** Voucher yang dikenal aplikasi (tanpa server). */
enum class Voucher(val code: String, val percent: Int) {
    ROADTRIP25("ROADTRIP25", 25);

    companion object {
        fun fromCode(code: String): Voucher? =
            values().firstOrNull { it.code.equals(code.trim(), ignoreCase = true) }
    }
}

/** Rincian harga satu pesanan (dipakai Form, Pembayaran, dan Pesanan Berhasil agar angkanya selalu sama). */
data class PriceBreakdown(
    val days: Int,
    val rent: Long,
    val driverFee: Long,
    /** Tambahan luar kota (Lepas Kunci): 35% dari biaya sewa. */
    val outOfTownFee: Long,
    val deliveryFee: Long,
    /** Jarak pengantaran hasil pengecekan; null jika diambil di pool / belum dicek. */
    val deliveryKm: Double?,
    val discount: Long,
    val voucherCode: String?
) {
    val pricePerDay: Long get() = if (days > 0) rent / days else rent
    val subtotal: Long get() = rent + driverFee + outOfTownFee + deliveryFee - discount

    /** Tidak ada deposit / biaya keamanan: total = subtotal. */
    val total: Long get() = subtotal
}

/** Draf pesanan yang dibawa dari Form Pemesanan ke Jaminan (disimpan di memori). */
class BookingDraft(val carId: Int, var pickupDate: LocalDate, var returnDate: LocalDate) {

    /** Jam ambil (WIB). Jam kembali = jam ambil, karena sewa dihitung per 24 jam. */
    var pickupTime: LocalTime = RentalRules.DEFAULT_TIME
    val returnTime: LocalTime get() = pickupTime

    var selfDrive: Boolean = true
    var deliverToAddress: Boolean = false
    var address: String = ""
    var outOfTown: Boolean = false

    /** Hasil cek jarak pool -> alamat (km jalan), berlaku untuk [deliveryCheckedAddress]. */
    var deliveryKm: Double? = null
    var deliveryCheckedAddress: String = ""
    var deliveryApproximate: Boolean = false
    var deliveryDest: GeoPoint? = null
    var deliveryRoute: String? = null
    var deliveryMinutes: Int? = null

    /** Kode promo bersifat opsional: tidak terpasang sampai penyewa memasukkannya. */
    var voucher: Voucher? = null
    var guarantee: Guarantee? = Guarantee.KTP_SIM

    val car: Car get() = CarRepository.byId(carId)!!

    /** Jumlah hari penuh (minimal 1). Contoh 14 -> 16 Des = 2 hari (48 jam). */
    val days: Int get() = ChronoUnit.DAYS.between(pickupDate, returnDate).toInt().coerceAtLeast(1)

    val rent: Long get() = car.pricePerDay * days
    /** Sopir: Rp150.000/hari dalam kota, Rp250.000/hari luar kota. */
    val driverFee: Long
        get() = when {
            selfDrive -> 0L
            outOfTown -> PricingPolicy.DRIVER_OUT_TOWN_PER_DAY * days
            else -> PricingPolicy.DRIVER_IN_TOWN_PER_DAY * days
        }

    /** Luar kota + Lepas Kunci: tambahan 35% dari biaya sewa mobil. */
    val outOfTownFee: Long get() = if (outOfTown && selfDrive) rent * PricingPolicy.OUT_OF_TOWN_PERCENT / 100 else 0L

    /** Biaya antar: tarif tetap (dokumen) atau per km setelah cek jarak, lihat [DeliveryPricing.PER_KM_PRICING]. */
    val deliveryFee: Long
        get() = when {
            !deliverToAddress -> 0L
            DeliveryPricing.PER_KM_PRICING -> deliveryKm?.let { DeliveryPricing.fee(it) } ?: 0L
            else -> DeliveryPricing.FIXED_FEE
        }

    /** Pada mode tarif tetap tidak perlu cek jarak; pada mode per km jarak wajib dicek untuk alamat ini. */
    fun deliveryChecked(currentAddress: String): Boolean =
        !DeliveryPricing.PER_KM_PRICING ||
            (deliveryKm != null && deliveryCheckedAddress == currentAddress.trim())

    /** Promo = persen x subtotal sebelum diskon (sewa + sopir + luar kota + antar). */
    val discount: Long
        get() = voucher?.let { (rent + driverFee + outOfTownFee + deliveryFee) * it.percent / 100 } ?: 0L
    val subtotal: Long get() = rent + driverFee + outOfTownFee + deliveryFee - discount

    val total: Long get() = subtotal

    val breakdown: PriceBreakdown
        get() = PriceBreakdown(
            days, rent, driverFee, outOfTownFee, deliveryFee,
            if (deliverToAddress && DeliveryPricing.PER_KM_PRICING) deliveryKm else null,
            discount, voucher?.code
        )

}

object BookingSession {
    var draft: BookingDraft? = null

    /** Mulai draf baru: ambil besok, kembali 2 hari kemudian. */
    fun start(carId: Int): BookingDraft {
        val tomorrow = LocalDate.now().plusDays(1)
        return BookingDraft(carId, tomorrow, tomorrow.plusDays(2)).also { draft = it }
    }
}

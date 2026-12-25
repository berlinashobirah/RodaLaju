package com.rodalaju.rental.data

import android.os.Bundle
import androidx.core.os.bundleOf
import java.time.LocalDate
import java.time.LocalTime

/**
 * Ringkasan pesanan yang dibawa lewat argumen navigasi: Jaminan -> Pembayaran -> Pesanan Berhasil.
 * Dibawa lewat Bundle (bukan memori global) supaya tetap ada walau aplikasi dimatikan sistem.
 */
data class OrderSummary(
    val bookingId: String,
    val createdAtMillis: Long,
    val price: PriceBreakdown,
    val carId: Int,
    val pickupDate: LocalDate,
    val returnDate: LocalDate,
    val selfDrive: Boolean,
    val deliverToAddress: Boolean,
    val guarantee: Guarantee?,
    /** Diisi saat bukti pembayaran terkirim: va_bca, va_mandiri, va_bri, qris, cash. */
    val methodKey: String? = null,
    /** true = layar Pembayaran dipakai untuk melunasi denda ([penaltyAmount]), bukan tagihan sewa. */
    val isPenalty: Boolean = false,
    val penaltyAmount: Long = 0L,
    val pickupTime: LocalTime = RentalRules.DEFAULT_TIME,
    val returnTime: LocalTime = RentalRules.DEFAULT_TIME
) {
    val total: Long get() = if (isPenalty) penaltyAmount else price.total
    val orderCode: String get() = PaymentInfo.orderCode(bookingId, createdAtMillis)

    fun toBundle(): Bundle = bundleOf(
        BOOKING_ID to bookingId,
        CREATED_AT to createdAtMillis,
        TOTAL to total,
        DAYS to price.days,
        RENT to price.rent,
        DRIVER to price.driverFee,
        OUT_OF_TOWN to price.outOfTownFee,
        DELIVERY to price.deliveryFee,
        DELIVERY_KM to (price.deliveryKm ?: -1.0),
        DISCOUNT to price.discount,
        VOUCHER to price.voucherCode,
        CAR_ID to carId,
        PICKUP to pickupDate.toString(),
        RETURN to returnDate.toString(),
        PICKUP_TIME to RentalRules.timeText(pickupTime),
        RETURN_TIME to RentalRules.timeText(returnTime),
        SELF_DRIVE to selfDrive,
        DELIVER to deliverToAddress,
        GUARANTEE to guarantee?.name,
        METHOD to methodKey,
        IS_PENALTY to isPenalty,
        PENALTY_AMOUNT to penaltyAmount
    )

    companion object {
        // Nama kunci sama dengan <argument> di nav_graph.xml
        const val BOOKING_ID = "bookingId"
        const val CREATED_AT = "createdAtMillis"
        const val TOTAL = "total"
        private const val DAYS = "days"
        private const val RENT = "rent"
        private const val DRIVER = "driverFee"
        private const val OUT_OF_TOWN = "outOfTownFee"
        private const val DELIVERY = "deliveryFee"
        private const val DELIVERY_KM = "deliveryKm"
        private const val DISCOUNT = "discount"
        private const val VOUCHER = "voucher"
        private const val CAR_ID = "carId"
        private const val PICKUP = "pickupDate"
        private const val RETURN = "returnDate"
        private const val PICKUP_TIME = "pickupTime"
        private const val RETURN_TIME = "returnTime"
        private const val SELF_DRIVE = "selfDrive"
        private const val DELIVER = "deliverToAddress"
        private const val GUARANTEE = "guarantee"
        private const val METHOD = "methodKey"
        private const val IS_PENALTY = "isPenalty"
        private const val PENALTY_AMOUNT = "penaltyAmount"

        fun from(draft: BookingDraft, bookingId: String, createdAtMillis: Long) = OrderSummary(
            bookingId = bookingId,
            createdAtMillis = createdAtMillis,
            price = draft.breakdown,
            carId = draft.carId,
            pickupDate = draft.pickupDate,
            returnDate = draft.returnDate,
            selfDrive = draft.selfDrive,
            deliverToAddress = draft.deliverToAddress,
            guarantee = draft.guarantee,
            pickupTime = draft.pickupTime,
            returnTime = draft.returnTime
        )

        /** Dari pesanan yang sudah tersimpan di Firestore (mis. melanjutkan pembayaran dari Riwayat Pesanan). */
        fun fromBooking(b: BookingData) = OrderSummary(
            bookingId = b.bookingId,
            createdAtMillis = b.createdAtMillis ?: System.currentTimeMillis(),
            price = b.price,
            carId = b.carId,
            pickupDate = b.pickupDate,
            returnDate = b.returnDate,
            selfDrive = b.selfDrive,
            deliverToAddress = b.deliverToAddress,
            guarantee = b.guarantee,
            pickupTime = b.pickupTime,
            returnTime = b.returnTime
        )

        /** Bundle untuk melunasi denda pesanan [b] di layar Pembayaran. */
        fun penaltyBundle(b: BookingData): Bundle =
            fromBooking(b).copy(isPenalty = true, penaltyAmount = b.penaltyDue).toBundle()

        /** @return null jika argumen tidak lengkap. */
        fun fromBundle(b: Bundle): OrderSummary? = runCatching {
            OrderSummary(
                bookingId = b.getString(BOOKING_ID)!!,
                createdAtMillis = b.getLong(CREATED_AT),
                price = PriceBreakdown(
                    days = b.getInt(DAYS, 1),
                    rent = b.getLong(RENT),
                    driverFee = b.getLong(DRIVER),
                    outOfTownFee = b.getLong(OUT_OF_TOWN),
                    deliveryFee = b.getLong(DELIVERY),
                    deliveryKm = b.getDouble(DELIVERY_KM, -1.0).takeIf { it >= 0 },
                    discount = b.getLong(DISCOUNT),
                    voucherCode = b.getString(VOUCHER)
                ),
                carId = b.getInt(CAR_ID, -1).also { require(it >= 0) },
                pickupDate = LocalDate.parse(b.getString(PICKUP)!!),
                returnDate = LocalDate.parse(b.getString(RETURN)!!),
                pickupTime = RentalRules.parseTime(b.getString(PICKUP_TIME)),
                returnTime = RentalRules.parseTime(b.getString(RETURN_TIME)),
                selfDrive = b.getBoolean(SELF_DRIVE, true),
                deliverToAddress = b.getBoolean(DELIVER, false),
                guarantee = b.getString(GUARANTEE)?.let { name -> Guarantee.values().firstOrNull { it.name == name } },
                methodKey = b.getString(METHOD),
                isPenalty = b.getBoolean(IS_PENALTY, false),
                penaltyAmount = b.getLong(PENALTY_AMOUNT, 0L)
            )
        }.getOrNull()
    }
}

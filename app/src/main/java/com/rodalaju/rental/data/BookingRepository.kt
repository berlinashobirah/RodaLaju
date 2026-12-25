package com.rodalaju.rental.data

import com.google.firebase.firestore.FieldValue

object BookingRepository {
    /** Simpan pesanan ke koleksi "bookings". @return id dokumen pesanan. */
    suspend fun save(draft: BookingDraft): String {
        val uid = AuthRepository.currentUid ?: error("Belum login")
        val data = hashMapOf<String, Any?>(
            "userId" to uid,
            "userName" to UserSession.name,
            "carId" to draft.carId,
            "carName" to draft.car.name,
            "pickupDate" to draft.pickupDate.toString(),   // yyyy-MM-dd
            "returnDate" to draft.returnDate.toString(),
            "pickupTime" to RentalRules.timeText(draft.pickupTime),   // HH:mm WIB
            "returnTime" to RentalRules.timeText(draft.returnTime),
            "days" to draft.days,
            "selfDrive" to draft.selfDrive,
            "deliverToAddress" to draft.deliverToAddress,
            "address" to draft.address,
            "outOfTown" to draft.outOfTown,
            "voucher" to draft.voucher?.code,
            "guarantee" to draft.guarantee?.name,
            "pricePerDay" to draft.car.pricePerDay,
            "deliveryKm" to (if (draft.deliverToAddress) draft.deliveryKm else null),
            "destLat" to draft.deliveryDest?.lat?.takeIf { draft.deliverToAddress },
            "destLng" to draft.deliveryDest?.lng?.takeIf { draft.deliverToAddress },
            "deliveryRoute" to draft.deliveryRoute?.takeIf { draft.deliverToAddress },
            "deliveryMinutes" to draft.deliveryMinutes?.takeIf { draft.deliverToAddress },
            "rent" to draft.rent,
            "driverFee" to draft.driverFee,
            "outOfTownFee" to draft.outOfTownFee,
            "deliveryFee" to draft.deliveryFee,
            "discount" to draft.discount,
            "total" to draft.total,
            "status" to "pending",
            "createdAt" to FieldValue.serverTimestamp()
        )
        return CarCalendar.reserve(draft, data)
    }
}

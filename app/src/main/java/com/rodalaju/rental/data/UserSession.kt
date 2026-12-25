package com.rodalaju.rental.data

import java.time.LocalDate

/** Sesi pengguna di memori. Diisi dari Firestore oleh AuthRepository.loadProfile(). */
object UserSession {
    var name: String = "Pengguna"
    var role: String = "customer"

    /** Dokumen yang sudah diunggah di layar Upload Dokumen. */
    var ktpUploaded: Boolean = false
    var simUploaded: Boolean = false

    /** Status KTP dari admin: "verified" / "rejected" / null (belum diperiksa). */
    var ktpStatus: String? = null

    /** Status SIM dari admin: "verified" / "rejected" / null (belum diperiksa). */
    var simStatus: String? = null

    /** Masa berlaku SIM A (diisi admin); null = tidak diketahui. */
    var simExpiry: LocalDate? = null

    fun clear() {
        name = "Pengguna"
        role = "customer"
        ktpUploaded = false
        simUploaded = false
        ktpStatus = null
        simStatus = null
        simExpiry = null
    }
}

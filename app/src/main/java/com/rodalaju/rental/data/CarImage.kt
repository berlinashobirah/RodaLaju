package com.rodalaju.rental.data

import android.util.Base64

/** Foto mobil dari Firestore. [key] dipakai sebagai kunci cache gambar. */
class CarImage(val key: String, val bytes: ByteArray?) {
    override fun equals(other: Any?) = other is CarImage && other.key == key
    override fun hashCode() = key.hashCode()

    companion object {
        fun of(base64: String?) = if (base64.isNullOrEmpty()) CarImage("empty", null)
        else CarImage("car-${base64.length}-${base64.hashCode()}", Base64.decode(base64, Base64.NO_WRAP))
    }
}

package com.rodalaju.rental.ui.common

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.firestore.FirebaseFirestoreException

/** Pesan error Firebase dalam bahasa Indonesia. */
fun friendlyError(e: Throwable): String = when (e) {
    is FirebaseAuthWeakPasswordException -> "Kata sandi terlalu lemah."   // harus sebelum InvalidCredentials
    is FirebaseAuthInvalidCredentialsException -> "Email atau kata sandi salah."
    is FirebaseAuthInvalidUserException -> "Akun tidak ditemukan atau dinonaktifkan."
    is FirebaseAuthUserCollisionException -> "Email sudah terdaftar. Silakan masuk."
    is FirebaseTooManyRequestsException -> "Terlalu banyak percobaan. Coba lagi nanti."
    is FirebaseNetworkException -> "Tidak ada koneksi internet."
    is FirebaseFirestoreException ->
        if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED)
            "Akses ditolak oleh server." else "Gagal mengakses data."
    else -> e.localizedMessage ?: "Terjadi kesalahan."
}

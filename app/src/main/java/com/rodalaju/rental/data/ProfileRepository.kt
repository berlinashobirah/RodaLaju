package com.rodalaju.rental.data

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/** Data profil penyewa dari users/{uid}. */
object ProfileRepository {

    /** Validasi dokumen perancangan: HP 10-13 digit. */
    fun isValidPhone(phone: String): Boolean = phone.filter { it.isDigit() }.length in 10..13

    /** Ubah nama & nomor HP (hanya dua field ini; email & peran tidak bisa diubah dari sini). */
    suspend fun update(name: String, phone: String) {
        val uid = AuthRepository.currentUid ?: error("Belum login")
        FirebaseFirestore.getInstance().collection("users").document(uid)
            .update(mapOf("name" to name, "phone" to phone)).await()
        UserSession.name = name
    }
}

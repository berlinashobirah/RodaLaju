package com.rodalaju.rental.data

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

data class UserProfile(
    val uid: String,
    val name: String,
    val email: String,
    val phone: String,
    val role: String
)

/** Login, register, dan profil pengguna (Firebase Authentication + Firestore koleksi "users"). */
object AuthRepository {
    private val auth get() = FirebaseAuth.getInstance()
    private val db get() = FirebaseFirestore.getInstance()

    val currentUid: String? get() = auth.currentUser?.uid
    val currentEmail: String? get() = auth.currentUser?.email
    val isLoggedIn: Boolean get() = auth.currentUser != null

    suspend fun register(name: String, email: String, phone: String, password: String) {
        val result = auth.createUserWithEmailAndPassword(email, password).await()
        val user = result.user ?: error("Gagal membuat akun")
        try {
            val data = hashMapOf<String, Any>(
                "name" to name,
                "email" to email,
                "phone" to phone,
                "role" to "customer",          // wajib "customer": dikunci oleh Security Rules
                "ktpUploaded" to false,
                "simUploaded" to false,
                "createdAt" to FieldValue.serverTimestamp()
            )
            db.collection("users").document(user.uid).set(data).await()
        } catch (e: Exception) {
            runCatching { user.delete().await() }   // batalkan akun yatim jika profil gagal disimpan
            throw e
        }
        UserSession.name = name
        UserSession.role = "customer"
    }

    suspend fun login(email: String, password: String): UserProfile {
        auth.signInWithEmailAndPassword(email, password).await()
        return loadProfile()
    }

    suspend fun loadProfile(): UserProfile {
        val user = auth.currentUser ?: error("Belum login")
        val doc = db.collection("users").document(user.uid).get().await()
        val profile = UserProfile(
            uid = user.uid,
            name = doc.getString("name") ?: "Pengguna",
            email = user.email.orEmpty(),
            phone = doc.getString("phone").orEmpty(),
            role = doc.getString("role") ?: "customer"
        )
        UserSession.name = profile.name
        UserSession.role = profile.role
        UserSession.ktpUploaded = doc.getBoolean("ktpUploaded") == true
        UserSession.simUploaded = doc.getBoolean("simUploaded") == true
        return profile
    }

    suspend fun sendPasswordReset(email: String) {
        auth.sendPasswordResetEmail(email).await()
    }

    fun logout() {
        auth.signOut()
        UserSession.clear()
        CarRepository.clearFavorites()
    }
}

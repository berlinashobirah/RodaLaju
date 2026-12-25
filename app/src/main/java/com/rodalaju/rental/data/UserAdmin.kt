package com.rodalaju.rental.data

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import java.time.LocalDate

enum class UserTier { NEW, SILVER, GOLD }

/** Satu pelanggan untuk layar Kelola Pengguna (users/{uid} + ringkasan bookings miliknya). */
data class AdminUser(
    val uid: String,
    val name: String,
    val email: String,
    val phone: String,
    val createdAtMillis: Long?,
    val ktpUploaded: Boolean,
    val simUploaded: Boolean,
    /** "verified" / "rejected" / null (belum diperiksa). */
    val ktpStatus: String?,
    val simStatus: String?,
    val simExpiry: LocalDate?,
    val blocked: Boolean,
    val blockReason: String?,
    val completedTrips: Int,
    val activeTrips: Int,
    val totalSpent: Long
) {
    /** Kode singkat pelanggan, mis. RL-A1B2C. */
    val code: String get() = "RL-" + uid.take(5).uppercase()

    /** Ada dokumen yang sudah diunggah tetapi belum diperiksa admin. */
    val needsReview: Boolean
        get() = !blocked && ((ktpUploaded && ktpStatus == null) || (simUploaded && simStatus == null))

    val verified: Boolean
        get() = ktpStatus == "verified" && (!simUploaded || simStatus == "verified")

    val simExpired: Boolean
        get() = simExpiry?.isBefore(LocalDate.now()) == true

    val tier: UserTier
        get() = when {
            completedTrips >= 10 -> UserTier.GOLD
            completedTrips >= 5 -> UserTier.SILVER
            else -> UserTier.NEW
        }
}

private class UserStat {
    var completed = 0
    var active = 0
    var spent = 0L
}

/**
 * Kelola pengguna (admin). Membaca users + bookings, memverifikasi / menolak KTP & SIM,
 * memblokir pengguna, dan membuat akun manual. Hanya akun role admin yang lolos Security Rules.
 *
 * Field tambahan di users/{uid} (hanya admin yang boleh menulis, lihat firebase/firestore.rules):
 *   blocked (Boolean), blockReason (String), blockedAt (Timestamp).
 */
object UserAdminRepository {

    private val db get() = FirebaseFirestore.getInstance()

    private const val SECONDARY_APP = "admin-create-account"

    var cache: List<AdminUser> = emptyList()
        private set

    suspend fun load(): List<AdminUser> = coroutineScope {
        val usersDef = async { db.collection("users").get().await().documents }
        val bookingsDef = async { db.collection("bookings").get().await().documents }

        val stats = HashMap<String, UserStat>()
        for (b in bookingsDef.await()) {
            val uid = b.getString("userId") ?: continue
            val stat = stats.getOrPut(uid) { UserStat() }
            when (b.getString("status")) {
                "completed" -> {
                    stat.completed += 1
                    stat.spent += b.getLong("total") ?: 0L
                }
                "confirmed", "ongoing", "penalty_due" -> stat.active += 1
            }
        }

        val result = usersDef.await().mapNotNull { d ->
            val role = d.getString("role") ?: "customer"
            if (role == "admin") return@mapNotNull null
            val stat = stats[d.id]
            AdminUser(
                uid = d.id,
                name = d.getString("name")?.takeIf { it.isNotBlank() } ?: "Pengguna",
                email = d.getString("email").orEmpty(),
                phone = d.getString("phone").orEmpty(),
                createdAtMillis = d.getTimestamp("createdAt")?.toDate()?.time,
                ktpUploaded = d.getBoolean("ktpUploaded") == true,
                simUploaded = d.getBoolean("simUploaded") == true,
                ktpStatus = d.getString("ktpStatus"),
                simStatus = d.getString("simStatus"),
                simExpiry = d.getString("simExpiry")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                blocked = d.getBoolean("blocked") == true,
                blockReason = d.getString("blockReason")?.takeIf { it.isNotBlank() },
                completedTrips = stat?.completed ?: 0,
                activeTrips = stat?.active ?: 0,
                totalSpent = stat?.spent ?: 0L
            )
        }.sortedBy { it.name.lowercase() }
        cache = result
        result
    }

    /** Setujui dokumen. [simExpiry] wajib bila [sim] = true (dipakai aturan Lepas Kunci). */
    suspend fun approve(uid: String, ktp: Boolean, sim: Boolean, simExpiry: LocalDate?) {
        val update = hashMapOf<String, Any>()
        if (ktp) update["ktpStatus"] = "verified"
        if (sim) {
            update["simStatus"] = "verified"
            if (simExpiry != null) update["simExpiry"] = simExpiry.toString()
        }
        if (update.isNotEmpty()) userRef(uid).update(update).await()
    }

    /** Tolak dokumen; penyewa diminta mengunggah ulang dari menu Dokumen Saya. */
    suspend fun reject(uid: String, ktp: Boolean, sim: Boolean) {
        val update = hashMapOf<String, Any>()
        if (ktp) update["ktpStatus"] = "rejected"
        if (sim) {
            update["simStatus"] = "rejected"
            update["simExpiry"] = FieldValue.delete()
        }
        if (update.isNotEmpty()) userRef(uid).update(update).await()
    }

    /** Kosongkan status verifikasi agar pengguna masuk lagi ke antrean "Perlu Verifikasi". */
    suspend fun resetReview(uid: String) {
        userRef(uid).update(
            mapOf(
                "ktpStatus" to FieldValue.delete(),
                "simStatus" to FieldValue.delete(),
                "simExpiry" to FieldValue.delete()
            )
        ).await()
    }

    suspend fun setBlocked(uid: String, blocked: Boolean, reason: String?) {
        val update = if (blocked) {
            hashMapOf<String, Any>(
                "blocked" to true,
                "blockReason" to (reason ?: ""),
                "blockedAt" to FieldValue.serverTimestamp()
            )
        } else {
            hashMapOf<String, Any>(
                "blocked" to false,
                "blockReason" to FieldValue.delete(),
                "blockedAt" to FieldValue.delete()
            )
        }
        userRef(uid).update(update).await()
    }

    /**
     * Buat akun pelanggan baru tanpa mengeluarkan admin dari sesinya: akun dibuat lewat instance
     * FirebaseApp kedua, sehingga sesi admin di instance utama tidak berubah.
     * @return uid akun baru.
     */
    suspend fun createAccount(context: Context, name: String, email: String, phone: String, password: String): String {
        val primary = FirebaseApp.getInstance()
        val app = try {
            FirebaseApp.getInstance(SECONDARY_APP)
        } catch (e: IllegalStateException) {
            FirebaseApp.initializeApp(context.applicationContext, primary.options, SECONDARY_APP)
        }
        val auth = FirebaseAuth.getInstance(app)
        val store = FirebaseFirestore.getInstance(app)
        try {
            val user = auth.createUserWithEmailAndPassword(email, password).await().user
                ?: error("Gagal membuat akun")
            try {
                store.collection("users").document(user.uid).set(
                    hashMapOf<String, Any>(
                        "name" to name,
                        "email" to email,
                        "phone" to phone,
                        "role" to "customer",
                        "ktpUploaded" to false,
                        "simUploaded" to false,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } catch (e: Exception) {
                runCatching { user.delete().await() }   // jangan tinggalkan akun tanpa profil
                throw e
            }
            return user.uid
        } finally {
            auth.signOut()
        }
    }

    private fun userRef(uid: String) = db.collection("users").document(uid)
}

package com.rodalaju.rental.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/**
 * Foto e-KTP / SIM disimpan di Firestore (paket Spark, tanpa Storage):
 *   users/{uid}/documents/ktp  atau  users/{uid}/documents/sim
 *   field: data (JPEG dalam Base64), contentType, updatedAt
 * Satu dokumen Firestore maksimal 1 MiB, jadi foto wajib dikompres kecil.
 */
object DocumentRepository {

    /** Batas ukuran JPEG sebelum diubah ke Base64 (Base64 membesar sekitar 33%). */
    const val MAX_UPLOAD_BYTES = 450_000

    private val db get() = FirebaseFirestore.getInstance()

    /** type: "ktp" atau "sim". */
    suspend fun upload(uid: String, type: String, bytes: ByteArray) {
        require(bytes.size <= MAX_UPLOAD_BYTES) { "Foto terlalu besar, pilih foto lain." }
        val userRef = db.collection("users").document(uid)

        userRef.collection("documents").document(type).set(
            mapOf(
                "data" to Base64.encodeToString(bytes, Base64.NO_WRAP),
                "contentType" to "image/jpeg",
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        // Unggah ulang menghapus status lama (mis. "rejected") agar diperiksa admin lagi.
        val update = hashMapOf<String, Any>("${type}Uploaded" to true)
        update["${type}Status"] = FieldValue.delete()
        if (type == "sim") update["simExpiry"] = FieldValue.delete()
        userRef.update(update).await()

        if (type == "ktp") {
            UserSession.ktpUploaded = true
            UserSession.ktpStatus = null
        } else {
            UserSession.simUploaded = true
            UserSession.simStatus = null
            UserSession.simExpiry = null
        }
    }

    /** Ambil foto yang tersimpan. @return null jika belum pernah diunggah. */
    suspend fun load(uid: String, type: String): Bitmap? {
        val doc = db.collection("users").document(uid)
            .collection("documents").document(type).get().await()
        val encoded = doc.getString("data") ?: return null
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}

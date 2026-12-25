package com.rodalaju.rental.data

import android.content.Context
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.tasks.await

enum class NotifCategory(val key: String) {
    TRANSACTION("transaction"),
    REMINDER("reminder"),
    PROMO("promo");

    companion object {
        fun from(key: String?): NotifCategory = values().firstOrNull { it.key == key } ?: PROMO
    }
}

enum class NotifIcon { CAR, TIMER, STAR, SHIELD, INFO }

/** Satu notifikasi di menu Notifikasi. [id] stabil supaya status "dibaca" bisa diingat. */
data class AppNotification(
    val id: String,
    val category: NotifCategory,
    val icon: NotifIcon,
    val title: String,
    val body: String,
    val pill: String?,
    val timeMillis: Long,
    /** Bila ada, mengetuk notifikasi membuka Detail Pesanan. */
    val bookingId: String? = null,
    /** Kode promo; mengetuk notifikasi menyalinnya. */
    val code: String? = null
)

/** Status "sudah dibaca" disimpan di perangkat, per akun. */
object NotificationStore {
    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("notifications_${AuthRepository.currentUid ?: "anon"}", Context.MODE_PRIVATE)

    fun readIds(ctx: Context): Set<String> =
        HashSet(prefs(ctx).getStringSet("read", emptySet()) ?: emptySet())

    fun markRead(ctx: Context, ids: Collection<String>) {
        val set = readIds(ctx).toMutableSet().apply { addAll(ids) }
        prefs(ctx).edit().putStringSet("read", set).apply()
    }
}

object NotificationRepository {

    /**
     * Pengumuman dari admin: koleksi announcements/{id}
     *  title, body, category ("promo" / "transaction" / "reminder"), pill (teks kecil), code (kode promo),
     *  active (Boolean, false = disembunyikan), createdAt (Timestamp).
     */
    suspend fun loadAnnouncements(): List<AppNotification> =
        FirebaseFirestore.getInstance().collection("announcements")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(20)
            .get().await().documents.mapNotNull { d ->
                if (d.getBoolean("active") == false) return@mapNotNull null
                val title = d.getString("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val category = NotifCategory.from(d.getString("category"))
                AppNotification(
                    id = "ann:${d.id}",
                    category = category,
                    icon = when (category) {
                        NotifCategory.PROMO -> NotifIcon.STAR
                        NotifCategory.REMINDER -> NotifIcon.TIMER
                        NotifCategory.TRANSACTION -> NotifIcon.CAR
                    },
                    title = title,
                    body = d.getString("body").orEmpty(),
                    pill = d.getString("pill")?.takeIf { it.isNotBlank() },
                    timeMillis = d.getTimestamp("createdAt")?.toDate()?.time ?: 0L,
                    code = d.getString("code")?.takeIf { it.isNotBlank() }
                )
            }
}

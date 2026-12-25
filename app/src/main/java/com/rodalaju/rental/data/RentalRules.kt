package com.rodalaju.rental.data

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Aturan sewa dari "Dokumen Perancangan Aplikasi RodaLaju (Revisi)", bagian 3.2 dan 7.1. */
object RentalRules {

    /** Maksimal sewa per pemesanan. */
    const val MAX_DAYS = 30

    /** Jam ambil bawaan (dan jam untuk pesanan lama yang belum menyimpan jam). */
    val DEFAULT_TIME: LocalTime = LocalTime.of(9, 0)

    /**
     * Jeda minimal dari sekarang ke jam ambil bila sewa dimulai hari ini (menit).
     * 0 = jam ambil cukup lebih besar dari jam sekarang. Naikkan bila perlu waktu siap-siap unit.
     */
    const val MIN_LEAD_MINUTES = 0L

    private val HH_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun nowWib(): LocalDateTime = LocalDateTime.now(CheckInPolicy.WIB)
    fun todayWib(): LocalDate = LocalDate.now(CheckInPolicy.WIB)

    /** Jam "HH:mm" untuk disimpan / ditampilkan. */
    fun timeText(t: LocalTime): String = t.format(HH_MM)

    /** Membaca jam tersimpan; kosong / rusak = [DEFAULT_TIME] (pesanan lama). */
    fun parseTime(s: String?): LocalTime =
        s?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: DEFAULT_TIME

    /** Waktu ambil harus di masa depan: untuk hari ini, jamnya harus lebih dari jam sekarang. */
    fun isPickupValid(date: LocalDate, time: LocalTime, now: LocalDateTime = nowWib()): Boolean =
        LocalDateTime.of(date, time).isAfter(now.plusMinutes(MIN_LEAD_MINUTES))

    /**
     * Jam ambil paling awal untuk HARI INI (dibulatkan ke atas, kelipatan 5 menit).
     * null bila hari ini sudah tidak ada jam yang tersisa.
     */
    fun earliestPickupToday(now: LocalDateTime = nowWib()): LocalTime? {
        val base = now.plusMinutes(MIN_LEAD_MINUTES + 1).withSecond(0).withNano(0)
        val rounded = base.plusMinutes(((5 - base.minute % 5) % 5).toLong())
        return if (rounded.toLocalDate() == now.toLocalDate()) rounded.toLocalTime() else null
    }

    /**
     * true  = Lepas Kunci hanya untuk SIM A yang sudah DIVERIFIKASI admin (users/{uid}.simStatus == "verified").
     * false = cukup SIM A sudah diunggah dan tidak ditolak admin (dipakai selama panel admin belum ada).
     */
    const val REQUIRE_SIM_VERIFIED = false

    enum class SelfDriveBlock { NO_SIM, REJECTED, NOT_VERIFIED, EXPIRED }

    /**
     * Alasan Lepas Kunci tidak boleh dipilih, atau null jika boleh.
     * Tanpa SIM A yang sah, penyewa wajib memakai layanan Dengan Sopir.
     */
    fun selfDriveBlock(returnDate: LocalDate): SelfDriveBlock? {
        if (!UserSession.simUploaded) return SelfDriveBlock.NO_SIM
        if (UserSession.simStatus == "rejected") return SelfDriveBlock.REJECTED
        if (REQUIRE_SIM_VERIFIED && UserSession.simStatus != "verified") return SelfDriveBlock.NOT_VERIFIED
        val expiry = UserSession.simExpiry
        if (expiry != null && expiry.isBefore(returnDate)) return SelfDriveBlock.EXPIRED
        return null
    }
}

/** Menyegarkan status SIM dari Firestore (admin dapat mengubahnya kapan saja setelah login). */
object SimRepository {
    /**
     * Membaca users/{uid}: ktpUploaded, simUploaded (Boolean), ktpStatus ("verified" / "rejected"), simStatus ("verified" / "rejected", opsional),
     * simExpiry (String yyyy-MM-dd, opsional). Gagal baca = pakai nilai terakhir.
     */
    suspend fun refresh() {
        val uid = AuthRepository.currentUid ?: return
        runCatching {
            val doc = FirebaseFirestore.getInstance().collection("users").document(uid).get().await()
            doc.getString("role")?.let { UserSession.role = it }
            UserSession.ktpUploaded = doc.getBoolean("ktpUploaded") == true
            UserSession.simUploaded = doc.getBoolean("simUploaded") == true
            UserSession.ktpStatus = doc.getString("ktpStatus")
            UserSession.simStatus = doc.getString("simStatus")
            UserSession.simExpiry = doc.getString("simExpiry")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        }
    }
}

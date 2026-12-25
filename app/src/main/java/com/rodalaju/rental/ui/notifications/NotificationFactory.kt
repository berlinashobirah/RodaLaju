package com.rodalaju.rental.ui.notifications

import android.content.Context
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AppNotification
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.CheckInPolicy
import com.rodalaju.rental.data.NotifCategory
import com.rodalaju.rental.data.NotifIcon
import com.rodalaju.rental.data.OrderItem
import com.rodalaju.rental.data.OrderStatus
import com.rodalaju.rental.data.PricingPolicy
import com.rodalaju.rental.data.RentalRules
import com.rodalaju.rental.ui.common.toRupiah
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Membuat notifikasi dari data pesanan di Firestore (tanpa server push):
 *  - perubahan status pesanan (satu per pesanan, sesuai status terakhir)
 *  - pengingat pengembalian H-1, H-2 jam, dan terlambat (hanya saat unit sedang dipakai)
 * Id memuat status/jenis, jadi status baru = notifikasi baru (belum dibaca).
 */
object NotificationFactory {

    private val WIB: ZoneId = ZoneId.of("Asia/Jakarta")
    private val DATE_FORMAT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale("id", "ID"))
    private const val HOUR = 3_600_000L
    private const val MAX_AGE = 30L * 24 * HOUR
    private const val MAX_ITEMS = 40

    fun fromOrders(ctx: Context, orders: List<OrderItem>, now: Long): List<AppNotification> {
        val out = mutableListOf<AppNotification>()
        orders.forEach { item ->
            val b = item.booking
            val x = item.extras
            val code = item.orderCode
            val carName = CarRepository.byId(b.carId)?.name ?: b.carName
            val created = b.createdAtMillis ?: now
            val returnAt = CheckInPolicy.deadlineMillis(b.returnDate, b.returnTime)
            val base = "order:${b.bookingId}"

            fun add(
                suffix: String, category: NotifCategory, icon: NotifIcon,
                title: Int, body: String, pill: String?, time: Long
            ) {
                out += AppNotification(
                    id = "$base:$suffix", category = category, icon = icon,
                    title = ctx.getString(title), body = body, pill = pill,
                    timeMillis = time, bookingId = b.bookingId
                )
            }

            // ---- Status pesanan ----
            when (item.status) {
                OrderStatus.WAITING_PAYMENT -> add(
                    "wp", NotifCategory.TRANSACTION, NotifIcon.CAR, R.string.nf_wp_title,
                    ctx.getString(R.string.nf_wp_body, code), ctx.getString(R.string.nf_wp_pill), created
                )
                OrderStatus.WAITING_VERIFICATION -> add(
                    "wv", NotifCategory.TRANSACTION, NotifIcon.CAR, R.string.nf_wv_title,
                    ctx.getString(R.string.nf_wv_body, code), ctx.getString(R.string.nf_wv_pill),
                    item.payment?.submittedAtMillis ?: created
                )
                OrderStatus.CONFIRMED -> add(
                    "cf", NotifCategory.TRANSACTION, NotifIcon.CAR, R.string.nf_cf_title,
                    if (!b.selfDrive && item.driverName != null) {
                        ctx.getString(R.string.nf_cf_body_driver, code, item.driverName)
                    } else {
                        ctx.getString(R.string.nf_cf_body, code)
                    },
                    ctx.getString(R.string.nf_cf_pill),
                    x.paymentVerifiedAtMillis ?: x.driverAssignedAtMillis ?: created
                )
                OrderStatus.ONGOING -> add(
                    "on", NotifCategory.TRANSACTION, NotifIcon.CAR, R.string.nf_on_title,
                    ctx.getString(R.string.nf_on_body, code, carName), ctx.getString(R.string.nf_on_pill),
                    x.handoverAtMillis ?: created
                )
                OrderStatus.PENALTY_DUE -> add(
                    "pd", NotifCategory.TRANSACTION, NotifIcon.INFO, R.string.nf_pd_title,
                    ctx.getString(R.string.nf_pd_body, code), ctx.getString(R.string.nf_pd_pill), returnAt
                )
                OrderStatus.COMPLETED -> add(
                    "cm", NotifCategory.TRANSACTION, NotifIcon.SHIELD, R.string.nf_cm_title,
                    ctx.getString(R.string.nf_cm_body, code, carName), ctx.getString(R.string.nf_cm_pill),
                    x.returnedAtMillis ?: returnAt
                )
                OrderStatus.CANCELLED -> add(
                    "cx", NotifCategory.TRANSACTION, NotifIcon.INFO, R.string.nf_cx_title,
                    ctx.getString(R.string.nf_cx_body, code), ctx.getString(R.string.nf_cx_pill), created
                )
                OrderStatus.REJECTED -> add(
                    "rj", NotifCategory.TRANSACTION, NotifIcon.INFO, R.string.nf_rj_title,
                    ctx.getString(R.string.nf_rj_body, code), ctx.getString(R.string.nf_rj_pill), created
                )
                OrderStatus.EXPIRED -> add(
                    "ex", NotifCategory.TRANSACTION, NotifIcon.INFO, R.string.nf_ex_title,
                    ctx.getString(R.string.nf_ex_body, code), ctx.getString(R.string.nf_ex_pill), created
                )
            }

            // ---- Pengingat pengembalian (unit sedang dipakai) ----
            if (item.status == OrderStatus.ONGOING) {
                val left = returnAt - now
                val returnDay = b.returnDate.format(DATE_FORMAT)
                val returnClock = RentalRules.timeText(b.returnTime)
                val returnBody = ctx.getString(R.string.nf_return_body, code, carName, returnDay, returnClock)
                val pill = ctx.getString(R.string.nf_return_pill, returnClock)
                when {
                    left in 1..(2 * HOUR) -> add(
                        "h2", NotifCategory.REMINDER, NotifIcon.TIMER, R.string.nf_h2_title,
                        returnBody, pill, returnAt - 2 * HOUR
                    )
                    left in (2 * HOUR + 1)..(24 * HOUR) -> add(
                        "h1", NotifCategory.REMINDER, NotifIcon.TIMER, R.string.nf_h1_title,
                        returnBody, pill, returnAt - 24 * HOUR
                    )
                    left <= 0 -> add(
                        "late", NotifCategory.REMINDER, NotifIcon.TIMER, R.string.nf_late_title,
                        ctx.getString(
                            R.string.nf_late_body, code,
                            PricingPolicy.LATE_TOLERANCE_HOURS, PricingPolicy.LATE_FEE_PER_HOUR.toRupiah()
                        ),
                        ctx.getString(R.string.nf_late_pill, PricingPolicy.LATE_FEE_PER_HOUR.toRupiah()),
                        returnAt
                    )
                }
            }
        }
        // Notifikasi lama (> 30 hari) tidak ditampilkan; maksimal 40 terbaru.
        return out.filter { now - it.timeMillis <= MAX_AGE }
            .sortedByDescending { it.timeMillis }
            .take(MAX_ITEMS)
    }
}

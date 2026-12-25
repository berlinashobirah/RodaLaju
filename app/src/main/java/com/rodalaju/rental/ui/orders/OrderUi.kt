package com.rodalaju.rental.ui.orders

import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import com.rodalaju.rental.R
import com.rodalaju.rental.data.OrderItem
import com.rodalaju.rental.data.OrderStatus

/** Teks & warna status pesanan, dipakai daftar Pesanan dan halaman Detail Pesanan. */
object OrderUi {

    data class Style(@StringRes val label: Int, @ColorRes val bg: Int, @ColorRes val fg: Int)

    fun style(status: OrderStatus): Style = when (status) {
        OrderStatus.WAITING_PAYMENT ->
            Style(R.string.orders_status_waiting_payment, R.color.error_container, R.color.on_error_container)
        OrderStatus.WAITING_VERIFICATION ->
            Style(R.string.orders_status_waiting_verification, R.color.surface_container_highest, R.color.on_surface_variant)
        OrderStatus.CONFIRMED ->
            Style(R.string.orders_status_confirmed, R.color.primary_fixed, R.color.on_primary_fixed)
        OrderStatus.ONGOING ->
            Style(R.string.orders_status_ongoing, R.color.secondary_fixed, R.color.on_secondary_fixed)
        OrderStatus.PENALTY_DUE ->
            Style(R.string.orders_status_penalty_due, R.color.error_container, R.color.on_error_container)
        OrderStatus.COMPLETED ->
            Style(R.string.orders_status_completed, R.color.surface_container_highest, R.color.on_surface_variant)
        OrderStatus.CANCELLED ->
            Style(R.string.orders_status_cancelled, R.color.surface_container_highest, R.color.on_surface_variant)
        OrderStatus.REJECTED ->
            Style(R.string.orders_status_rejected, R.color.error_container, R.color.on_error_container)
        OrderStatus.EXPIRED ->
            Style(R.string.orders_status_expired, R.color.surface_container_highest, R.color.on_surface_variant)
    }

    data class PayStyle(@StringRes val label: Int, @ColorRes val bg: Int, @ColorRes val fg: Int, val showCheck: Boolean)

    /** Label status pembayaran pada kartu pesanan aktif. */
    fun payStyle(item: OrderItem): PayStyle {
        val payment = item.payment
        return when {
            // Sewa sudah lunas, tetapi denda pengembalian belum: jangan tampil "Lunas".
            item.status == OrderStatus.PENALTY_DUE && item.penaltyAwaitingVerification ->
                PayStyle(R.string.orders_pay_penalty_waiting, R.color.surface_container_high, R.color.on_surface_variant, false)
            item.status == OrderStatus.PENALTY_DUE ->
                PayStyle(R.string.orders_pay_penalty_unpaid, R.color.error_container, R.color.on_error_container, false)
            item.isPaid -> PayStyle(R.string.orders_pay_paid, R.color.primary_fixed, R.color.on_primary_fixed, true)
            payment != null && payment.isCash ->
                PayStyle(R.string.orders_pay_cash, R.color.surface_container_high, R.color.on_surface_variant, false)
            payment != null ->
                PayStyle(R.string.orders_pay_waiting, R.color.surface_container_high, R.color.on_surface_variant, false)
            else -> PayStyle(R.string.orders_pay_unpaid, R.color.error_container, R.color.on_error_container, false)
        }
    }
}

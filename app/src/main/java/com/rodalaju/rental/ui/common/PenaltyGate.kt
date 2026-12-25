package com.rodalaju.rental.ui.common

import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.rodalaju.rental.R
import com.rodalaju.rental.data.OrderSummary
import com.rodalaju.rental.data.PenaltyGuard
import com.rodalaju.rental.data.UnpaidPenalty
import kotlinx.coroutines.launch

/**
 * Gerbang pemesanan: [onClear] hanya dijalankan bila penyewa tidak punya denda yang belum lunas;
 * bila terkunci, [onBlocked] dijalankan (mis. mengaktifkan lagi tombol) lalu dialog tampil.
 * Bila ada, pemesanan dikunci sementara dan muncul dialog yang mengarahkan ke menu pembayaran denda
 * (atau ke detail pesanan bila bukti pelunasannya sedang diperiksa admin).
 *
 * Dipasang di setiap pintu masuk pemesanan: Detail Mobil, Favorit, "Sewa Lagi" di Pesanan & Detail Pesanan,
 * dan tombol Lanjut di Form Pemesanan.
 */
fun Fragment.guardPenalty(onBlocked: () -> Unit = {}, onClear: () -> Unit) {
    viewLifecycleOwner.lifecycleScope.launch {
        val unpaid = PenaltyGuard.findUnpaid()
        if (view == null) return@launch   // layar sudah ditutup selagi menunggu
        if (unpaid == null) {
            onClear()
        } else {
            onBlocked()
            showPenaltyBlockDialog(unpaid)
        }
    }
}

private fun Fragment.showPenaltyBlockDialog(unpaid: UnpaidPenalty) {
    val nav = findNavController()
    val dialog = MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.pen_block_title)
        .setNegativeButton(R.string.pen_block_close, null)

    if (unpaid.awaitingVerification) {
        dialog.setMessage(getString(R.string.pen_block_msg_waiting, unpaid.amount.toRupiah(), unpaid.orderCode))
            .setPositiveButton(R.string.pen_block_view) { _, _ ->
                nav.navigate(
                    R.id.action_global_order_detail,
                    bundleOf(OrderSummary.BOOKING_ID to unpaid.booking.bookingId)
                )
            }
    } else {
        dialog.setMessage(getString(R.string.pen_block_msg, unpaid.orderCode, unpaid.amount.toRupiah()))
            .setPositiveButton(R.string.pen_block_pay) { _, _ ->
                nav.navigate(R.id.action_global_penalty_payment, OrderSummary.penaltyBundle(unpaid.booking))
            }
    }
    dialog.show()
}

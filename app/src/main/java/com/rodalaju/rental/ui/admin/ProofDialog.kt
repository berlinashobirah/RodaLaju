package com.rodalaju.rental.ui.admin

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.util.Base64
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.firestore.FirebaseFirestore
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AdminBooking
import com.rodalaju.rental.data.Bank
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Pop up pemeriksaan sebelum admin memverifikasi pembayaran: menampilkan kode, penyewa, metode, nominal,
 * dan foto bukti (bookings/{id}/payment/proof atau penalty_payment/proof). Admin memilih Valid / Tolak / Batal.
 */
object ProofDialog {

    fun show(
        fragment: Fragment,
        item: AdminBooking,
        penalty: Boolean,
        onVerify: () -> Unit,
        onReject: () -> Unit
    ) {
        val ctx = fragment.requireContext()
        val b = item.booking
        fun px(dp: Int) = (dp * ctx.resources.displayMetrics.density).toInt()
        fun label(text: CharSequence, size: Float, colorRes: Int, bold: Boolean = false) = TextView(ctx).apply {
            this.text = text
            textSize = size
            setTextColor(ContextCompat.getColor(ctx, colorRes))
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

        val method = if (penalty) item.penaltyPayment?.method else item.payment?.method
        val amount = if (penalty) {
            b.penaltyDue.takeIf { it > 0 } ?: item.penaltyPayment?.amount ?: 0L
        } else {
            item.payment?.amount ?: b.total
        }
        val methodLabel = Bank.values().firstOrNull { it.methodKey == method }?.fullName ?: when (method) {
            "qris" -> ctx.getString(R.string.success_method_qris)
            "cash" -> ctx.getString(R.string.success_method_cash)
            else -> "-"
        }

        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(24), px(8), px(24), px(8))
        }
        content.addView(label(item.code, 16f, R.color.on_surface, bold = true))
        content.addView(label(item.customer, 13f, R.color.on_surface_variant))
        content.addView(label("$methodLabel • ${amount.toRupiah()}", 14f, R.color.on_surface, bold = true).apply {
            setPadding(0, px(8), 0, px(12))
        })
        val status = label(ctx.getString(R.string.ap_loading), 13f, R.color.on_surface_variant)
        val image = ImageView(ctx).apply {
            adjustViewBounds = true
            maxHeight = px(360)
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = android.view.View.GONE
        }
        content.addView(image)
        content.addView(status.apply { setPadding(0, px(8), 0, 0) })

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(if (penalty) R.string.ap_title_penalty else R.string.ap_title_payment)
            .setView(ScrollView(ctx).apply { addView(content) })
            .setNegativeButton(R.string.ad_cancel, null)
            .setNeutralButton(R.string.ad_btn_reject) { _, _ -> onReject() }
            .setPositiveButton(R.string.ap_btn_valid) { _, _ -> onVerify() }
            .show()

        val job = fragment.viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (!penalty && method == "cash") {
                    status.setText(R.string.ap_cash)
                    return@launch
                }
                val ref = FirebaseFirestore.getInstance().collection("bookings").document(b.bookingId)
                    .collection(if (penalty) "penalty_payment" else "payment").document("proof")
                val data = ref.get().await().getString("data")
                val bitmap: Bitmap? = data?.let {
                    withContext(Dispatchers.Default) {
                        val bytes = Base64.decode(it, Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                }
                if (bitmap == null) {
                    status.setText(R.string.ap_none)
                } else {
                    image.setImageBitmap(bitmap)
                    image.visibility = android.view.View.VISIBLE
                    image.setOnClickListener { showFull(fragment, bitmap) }
                    status.setText(R.string.ap_hint)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.setText(R.string.ap_failed)
            }
        }
        dialog.setOnDismissListener { job.cancel() }
    }

    private fun showFull(fragment: Fragment, bitmap: Bitmap) {
        val ctx = fragment.requireContext()
        val d = Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val iv = ImageView(ctx).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            setOnClickListener { d.dismiss() }
        }
        d.setContentView(iv)
        d.show()
    }
}

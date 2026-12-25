package com.rodalaju.rental.ui.booking

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.firebase.firestore.ListenerRegistration
import com.rodalaju.rental.R
import com.rodalaju.rental.data.Bank
import com.rodalaju.rental.data.BookingData
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.Guarantee
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.OrderSummary
import com.rodalaju.rental.data.deriveOrderStatus
import com.rodalaju.rental.data.PaymentInfo
import com.rodalaju.rental.data.PaymentState
import com.rodalaju.rental.data.RentalRules
import com.rodalaju.rental.databinding.FragmentOrderSuccessBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.fillCostRows
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.showTemporarily
import com.rodalaju.rental.ui.common.toRupiah
import com.rodalaju.rental.ui.main.MainActivity
import com.rodalaju.rental.ui.orders.OrderUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.rodalaju.rental.ui.common.loadCarImage

/**
 * Pesanan Berhasil. Semua isi dibaca dari Firestore:
 *  - bookings/{id}                 -> mobil, jadwal, layanan, jaminan, total
 *  - bookings/{id}/payment/info    -> metode, kode pesanan, status (dipantau langsung)
 *  - cars/{carId}.plate            -> plat nomor (jika field-nya ada)
 */
class OrderSuccessFragment : Fragment() {

    private var _binding: FragmentOrderSuccessBinding? = null
    private val binding get() = _binding!!
    private val animators = mutableListOf<Animator>()

    private var bookingId: String? = null
    private var booking: BookingData? = null
    private var plate: String? = null
    private var payment: PaymentState? = null
    private var orderCode: String = ""
    private var animationsStarted = false

    /** true bila dibuka dari Riwayat Pesanan (tanpa perayaan, tombol Kembali). */
    private var detailMode = false
    private var registration: ListenerRegistration? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentOrderSuccessBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        bookingId = requireArguments().getString(OrderSummary.BOOKING_ID)
        if (bookingId == null) {
            goHome()
            return
        }

        detailMode = requireArguments().getBoolean(ARG_DETAIL_MODE, false)

        with(binding) {
            celebration.isVisible = !detailMode
            tvDetailTitle.isVisible = detailMode
            btnDetail.isVisible = !detailMode
            if (detailMode) btnHome.setText(R.string.success_btn_back)

            btnCopy.setOnClickListener { copy() }
            btnDetail.setOnClickListener { openOrders() }
            btnHome.setOnClickListener {
                if (detailMode) findNavController().popBackStack() else goHome()
            }
            btnHelp.setOnClickListener { openWhatsApp() }
            btnRetry.setOnClickListener { load() }
            tvHelp.text = helpText()
        }
        load()
    }

    override fun onStart() {
        super.onStart()
        val id = bookingId ?: return
        registration = OrderRepository.listenPayment(id) { state ->
            if (_binding == null) return@listenPayment
            payment = state
            render()
        }
    }

    override fun onStop() {
        registration?.remove()
        registration = null
        super.onStop()
    }

    // ---------- Muat dari Firestore ----------

    private fun load() {
        val id = bookingId ?: return
        binding.errorBox.isVisible = false
        binding.progress.isVisible = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val data = OrderRepository.loadBooking(id)
                plate = OrderRepository.plateOf(data.carId)
                booking = data
                binding.progress.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                render()
                if (!animationsStarted && !detailMode) {
                    animationsStarted = true
                    startAnimations()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.progress.isVisible = false
                binding.tvError.text = friendlyError(e)
                binding.errorBox.isVisible = true
            }
        }
    }

    // ---------- Tampilan ----------

    private fun render() {
        val b = booking ?: return
        val pay = payment
        val car = CarRepository.byId(b.carId)
        val cash = pay?.isCash == true
        val status = deriveOrderStatus(b.rawStatus, pay, b.createdAtMillis, System.currentTimeMillis())
        val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale("id", "ID"))
        fun LocalDate.label(): String = format(dateFormat)

        orderCode = pay?.orderCode
            ?: b.createdAtMillis?.let { PaymentInfo.orderCode(b.bookingId, it) }
            ?: b.bookingId.take(6).uppercase()

        with(binding) {
            tvOrderCode.text = orderCode

            // Pesan & status mengikuti isi Firestore
            tvMessage.setText(
                when {
                    pay?.isVerified == true -> R.string.success_msg_verified
                    pay?.isRejected == true -> R.string.success_msg_rejected
                    cash -> R.string.success_msg_cash
                    else -> R.string.success_msg_transfer
                }
            )
            tvStatusPill.setText(
                when {
                    pay?.isVerified == true -> R.string.success_status_verified
                    pay?.isRejected == true -> R.string.success_status_rejected
                    cash -> R.string.success_status_cash
                    else -> R.string.success_status_verifying
                }
            )
            // Dari Riwayat Pesanan, status mengikuti status pesanan (Selesai, Dibatalkan, dst.).
            if (detailMode) tvStatusPill.setText(OrderUi.style(status).label)
            nextStepsCard.isVisible = status.isActive

            tvPayStatus.setText(
                when {
                    pay?.isVerified == true -> R.string.success_pay_paid
                    pay?.isRejected == true -> R.string.success_pay_rejected
                    pay == null -> R.string.success_pay_waiting
                    cash -> R.string.success_pay_cash
                    else -> R.string.success_pay_verifying
                }
            )
            tvMethod.text = methodLabel(pay?.method)
            tvMethod.isVisible = pay?.method != null
            icMethod.isVisible = pay?.method != null && !cash

            // Mobil
            car?.let {
                carImage.loadCarImage(it.image)
                tvCarFuel.text = it.fuel
                tvCarFuel.isVisible = it.fuel.isNotBlank()
                tvCarYear.text = "• ${it.year}"
                tvCarTransmission.text = it.transmission
                tvCarSeats.text = getString(R.string.success_seats, it.seats)
            }
            tvCarCategory.text = plate ?: car?.category.orEmpty()
            tvCarCategory.isVisible = tvCarCategory.text.isNotBlank()
            tvCarName.text = car?.name ?: b.carName

            // Rincian pesanan
            tvPeriodFrom.text = getString(R.string.success_period_from, b.pickupDate.label(), RentalRules.timeText(b.pickupTime))
            tvPeriodTo.text = getString(R.string.success_period_to, b.returnDate.label(), RentalRules.timeText(b.returnTime))
            tvService.text = getString(
                R.string.success_service_join,
                getString(if (b.selfDrive) R.string.service_self else R.string.service_driver),
                getString(if (b.deliverToAddress) R.string.success_loc_deliver else R.string.success_loc_pool)
            )
            tvGuarantee.setText(
                when (b.guarantee) {
                    Guarantee.MOTORCYCLE -> R.string.g2_title
                    Guarantee.CORPORATE -> R.string.g3_title
                    else -> R.string.g1_title
                }
            )
            costContainer.fillCostRows(b.price)
            tvTotal.text = b.total.toRupiah()

            // Langkah selanjutnya
            val name = car?.name ?: b.carName
            tvEta.setText(if (cash) R.string.success_eta_cash else R.string.success_eta_transfer)
            step1Title.setText(if (cash) R.string.success_step1_cash_title else R.string.success_step1_transfer_title)
            step1Desc.setText(if (cash) R.string.success_step1_cash_desc else R.string.success_step1_transfer_desc)
            if (b.deliverToAddress) {
                step2Title.setText(R.string.success_step2_deliver_title)
                step2Desc.text = getString(R.string.success_step2_deliver_desc, name)
            } else {
                step2Title.setText(R.string.success_step2_pool_title)
                step2Desc.text = getString(R.string.success_step2_pool_desc, name)
            }
            step3Title.setText(if (b.selfDrive) R.string.success_step3_self_title else R.string.success_step3_driver_title)
            step3Desc.setText(if (b.selfDrive) R.string.success_step3_self_desc else R.string.success_step3_driver_desc)
        }
    }

    private fun methodLabel(key: String?): String {
        Bank.values().firstOrNull { it.methodKey == key }?.let { return it.fullName }
        return when (key) {
            "cash" -> getString(R.string.success_method_cash)
            "qris" -> getString(R.string.success_method_qris)
            else -> ""
        }
    }

    /** "Butuh bantuan mendesak? " + "WhatsApp CS RodaLaju" (tebal, bergaris bawah, warna secondary). */
    private fun helpText(): CharSequence {
        val prefix = getString(R.string.success_help_prefix)
        val link = getString(R.string.success_help_link)
        return SpannableStringBuilder(prefix).apply {
            val start = length
            append(link)
            val flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            setSpan(ForegroundColorSpan(color(R.color.secondary)), start, length, flags)
            setSpan(StyleSpan(Typeface.BOLD), start, length, flags)
            setSpan(UnderlineSpan(), start, length, flags)
        }
    }

    // ---------- Aksi ----------

    private fun showToast(message: Int) {
        binding.tvToast.setText(message)
        binding.copyToast.showTemporarily(fromTranslationY = dp(8), durationMs = 2400L)
    }

    private fun copy() {
        if (orderCode.isEmpty()) return
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("RodaLaju", orderCode))
        showToast(R.string.success_copied)
    }

    private fun goHome() {
        findNavController().popBackStack(R.id.nav_home, false)
    }

    /** Pindah ke tab Pesanan (menutup layar ini; back dari sana kembali ke Beranda). */
    private fun openOrders() {
        (requireActivity() as MainActivity).openTab(R.id.nav_orders)
    }

    private fun openWhatsApp() {
        val text = Uri.encode(getString(R.string.success_wa_text, orderCode))
        val uri = Uri.parse("https://wa.me/${PaymentInfo.CS_WHATSAPP}?text=$text")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: ActivityNotFoundException) {
            showToast(R.string.success_wa_error)
        }
    }

    // ---------- Animasi dekoratif (ping, loncat, kedip) ----------

    private fun startAnimations() {
        startLoop(
            ObjectAnimator.ofPropertyValuesHolder(
                binding.pingRing,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.35f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.35f),
                PropertyValuesHolder.ofFloat(View.ALPHA, 0.5f, 0f)
            ).apply { duration = 1600L; interpolator = DecelerateInterpolator() }
        )
        startLoop(
            ObjectAnimator.ofFloat(binding.dotBounce, View.TRANSLATION_Y, 0f, -dp(6), 0f)
                .apply { duration = 1000L; interpolator = AccelerateDecelerateInterpolator() }
        )
        startLoop(
            ObjectAnimator.ofFloat(binding.dotPulse, View.ALPHA, 1f, 0.25f, 1f)
                .apply { duration = 1600L }
        )
    }

    private fun startLoop(animator: ObjectAnimator) {
        animator.repeatCount = ObjectAnimator.INFINITE
        animators += animator
        animator.start()
    }

    companion object {
        /** Kunci argumen: true = tampilkan sebagai Detail Pesanan. */
        const val ARG_DETAIL_MODE = "detailMode"
    }

    override fun onDestroyView() {
        animators.forEach { it.cancel() }
        animators.clear()
        animationsStarted = false
        _binding = null
        super.onDestroyView()
    }
}

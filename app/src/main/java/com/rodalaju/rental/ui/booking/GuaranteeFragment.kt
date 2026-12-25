package com.rodalaju.rental.ui.booking

import androidx.navigation.fragment.findNavController
import android.view.ViewGroup
import android.view.LayoutInflater
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.BookingDraft
import com.rodalaju.rental.data.BookingRepository
import com.rodalaju.rental.data.CarCalendar
import com.rodalaju.rental.data.BookingSession
import com.rodalaju.rental.data.Guarantee
import com.rodalaju.rental.data.OrderSummary
import com.rodalaju.rental.databinding.FragmentGuaranteeBinding
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.launch

/**
 * Pilih Jaminan: 3 metode, persetujuan, lalu simpan pesanan dan lanjut ke Pembayaran.
 * Memilih KTP + SIM asli memunculkan peringatan bahwa dokumen ditahan fisik; pesanan baru dibuat jika disetujui.
 */
class GuaranteeFragment : Fragment() {

    private var _binding: FragmentGuaranteeBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentGuaranteeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val draft = BookingSession.draft
        if (draft == null) {
            findNavController().popBackStack()
            return
        }

        with(binding) {
            btnBack.setOnClickListener { findNavController().navigateUp() }

            tvTotal.text = draft.total.toRupiah()

            optG1.setOnClickListener { select(Guarantee.KTP_SIM) }
            optG2.setOnClickListener { select(Guarantee.MOTORCYCLE) }
            optG3.setOnClickListener { select(Guarantee.CORPORATE) }

            btnNext.setOnClickListener { next() }
        }
        select(draft.guarantee ?: Guarantee.KTP_SIM)
    }

    private fun select(option: Guarantee) {
        BookingSession.draft?.guarantee = option
        choose(binding.optG1, binding.radioG1, binding.radioG1Check, option == Guarantee.KTP_SIM)
        choose(binding.optG2, binding.radioG2, binding.radioG2Check, option == Guarantee.MOTORCYCLE)
        choose(binding.optG3, binding.radioG3, binding.radioG3Check, option == Guarantee.CORPORATE)
    }

    private fun choose(card: View, radio: FrameLayout, check: ImageView, selected: Boolean) {
        card.setBackgroundResource(if (selected) R.drawable.bg_option_selected else R.drawable.bg_option_unselected)
        radio.setBackgroundResource(if (selected) R.drawable.bg_circle_navy else R.drawable.bg_radio_off)
        check.visibility = if (selected) View.VISIBLE else View.GONE
    }

    private fun next() {
        if (!binding.cbConsent.isChecked) {
            Snackbar.make(binding.root, R.string.guarantee_consent_required, Snackbar.LENGTH_SHORT).show()
            return
        }
        val draft = BookingSession.draft ?: return

        if (draft.guarantee == Guarantee.KTP_SIM) {
            // KTP asli ditahan fisik: pesanan baru dibuat setelah penyewa menyetujui.
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.guarantee_ktp_alert_title)
                .setMessage(R.string.guarantee_ktp_alert_message)
                .setNegativeButton(R.string.guarantee_ktp_alert_cancel, null)
                .setPositiveButton(R.string.guarantee_ktp_alert_agree) { _, _ -> createOrder(draft) }
                .show()
        } else {
            createOrder(draft)
        }
    }

    private fun createOrder(draft: BookingDraft) {
        if (_binding == null) return

        with(binding.btnNext) {
            isEnabled = false
            icon = null
            setText(R.string.guarantee_processing)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                // Cek dulu agar pesan bentrok tidak terbungkus galat Firestore.
                CarCalendar.clash(CarCalendar.load(draft.carId), draft.pickupDate, draft.returnDate)
                    ?.let { throw CarCalendar.Taken(it) }
                val id = BookingRepository.save(draft)
                val summary = OrderSummary.from(draft, id, System.currentTimeMillis())
                BookingSession.draft = null
                findNavController().navigate(R.id.action_guarantee_to_payment, summary.toBundle())
            } catch (e: Exception) {
                with(binding.btnNext) {
                    isEnabled = true
                    setIconResource(R.drawable.ic_arrow_forward)
                    setText(R.string.guarantee_next)
                }
                Snackbar.make(binding.root, if (e is CarCalendar.Taken) e.message.orEmpty() else friendlyError(e), Snackbar.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

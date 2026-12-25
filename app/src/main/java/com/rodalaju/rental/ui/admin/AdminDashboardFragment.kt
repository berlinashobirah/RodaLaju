package com.rodalaju.rental.ui.admin

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AdminAction
import com.rodalaju.rental.data.AdminActionType
import com.rodalaju.rental.data.AdminBooking
import com.rodalaju.rental.data.AdminDashboard
import com.rodalaju.rental.data.AdminRepository
import com.rodalaju.rental.data.Bank
import com.rodalaju.rental.data.PaymentInfo
import com.rodalaju.rental.data.PricingPolicy
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.databinding.FragmentAdminDashboardBinding
import com.rodalaju.rental.databinding.ItemAdminAlertBinding
import com.rodalaju.rental.databinding.ItemAdminOrderBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.openWhatsApp
import com.rodalaju.rental.ui.common.showTemporarily
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Dashboard Admin (code_7889ea.html). Semua angka dihitung dari data Firestore; tombol aksi menulis
 * ke Firestore dan hasilnya langsung terbaca di aplikasi penyewa. Akses dibatasi oleh Firestore rules.
 */
class AdminDashboardFragment : Fragment() {

    private var _binding: FragmentAdminDashboardBinding? = null
    private val binding get() = _binding!!
    private var hasData = false
    private var busy = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAdminDashboardBinding.inflate(inflater, container, false)
        return binding.root
    }

    private var calendarSync: com.google.firebase.firestore.ListenerRegistration? = null

    override fun onStart() {
        super.onStart()
        if (com.rodalaju.rental.data.UserSession.role == "admin") {
            calendarSync = com.rodalaju.rental.data.CarCalendar.syncWhileOpen(viewLifecycleOwner.lifecycleScope)
        }
    }

    override fun onStop() {
        calendarSync?.remove()
        super.onStop()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (UserSession.role != "admin") {
            Toast.makeText(requireContext(), R.string.ad_denied, Toast.LENGTH_SHORT).show()
            findNavController().popBackStack()
            return
        }
        with(binding) {
            btnBack.setOnClickListener { findNavController().popBackStack(R.id.adminDashboardFragment, true) }
            btnRefresh.setOnClickListener { load(spinner = false) }
            btnRetry.setOnClickListener { load(spinner = true) }
            btnHelp.setOnClickListener { contactDispatch() }
            cardKpiTotal.setOnClickListener { findNavController().navigate(R.id.action_admin_to_cars) }
            cardRevenue.setOnClickListener { findNavController().navigate(R.id.action_admin_to_reports) }
            cardKpiRented.setOnClickListener {
                findNavController().navigate(
                    R.id.action_admin_to_orders,
                    android.os.Bundle().apply { putString("filter", "ONGOING") }
                )
            }
            tvDate.text = LocalDate.now(WIB).format(DATE_FORMAT)
            tvGreeting.text = getString(R.string.ad_greeting, UserSession.name)
        }
        load(spinner = true)
    }

    /** Kembali dari layar lain (mis. Tugaskan Driver): segarkan data tanpa spinner. */
    override fun onResume() {
        super.onResume()
        if (hasData) load(spinner = false)
    }

    // ---------- Muat ----------

    private fun load(spinner: Boolean) {
        if (spinner) {
            binding.errorBox.isVisible = false
            binding.progress.isVisible = true
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (spinner) {
                    // Tampilkan dulu data tersimpan, lalu segarkan dari server di belakang.
                    val saved = AdminRepository.lastDashboard ?: runCatching {
                        AdminRepository.loadDashboard(source = com.google.firebase.firestore.Source.CACHE)
                    }.getOrNull()
                    if (saved != null) {
                        hasData = true
                        binding.progress.isVisible = false
                        binding.scroll.visibility = View.VISIBLE
                        render(saved)
                    }
                }
                val dashboard = AdminRepository.loadDashboard()
                AdminRepository.lastDashboard = dashboard
                hasData = true
                binding.progress.isVisible = false
                binding.errorBox.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                render(dashboard)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.progress.isVisible = false
                if (!hasData) {
                    binding.tvError.text = friendlyError(e)
                    binding.errorBox.isVisible = true
                } else {
                    showToast(friendlyError(e))
                }
            }
        }
    }

    // ---------- Tampilan ----------

    private fun render(d: AdminDashboard) {
        with(binding) {
            tvKpiTotal.text = d.totalCars.toString()
            tvKpiAvail.text = d.availableCars.toString()
            tvKpiRented.text = d.rented.toString()
            tvKpiToday.text = d.todayOrders.toString()
            tvKpiTodaySub.text = when {
                d.todayOrders == 0 -> getString(R.string.ad_kpi_today_none)
                d.todayWaiting > 0 -> getString(R.string.ad_kpi_today_sub, d.todayWaiting)
                else -> getString(R.string.ad_kpi_today_done)
            }

            tvRevenue.text = d.revenueThisMonth.toRupiah()
            val change = d.revenueChangePercent
            revenueChangeRow.isVisible = change != null
            if (change != null) {
                tvRevenueChange.text = String.format(ID, "%+.1f%%", change)
                val negative = change < 0
                tvRevenueChange.backgroundTintList = ColorStateList.valueOf(
                    color(if (negative) R.color.error_container else R.color.secondary_container)
                )
                tvRevenueChange.setTextColor(
                    color(if (negative) R.color.on_error_container else R.color.on_secondary_container)
                )
                val prev = d.series[d.series.size - 2].month.month.getDisplayName(TextStyle.SHORT, ID)
                tvRevenueVs.text = getString(R.string.ad_revenue_vs, prev)
            }

            tvUrgentTitle.text =
                if (d.urgentCount > 0) getString(R.string.ad_urgent_title, d.urgentCount)
                else getString(R.string.ad_urgent_none)
        }
        renderChart(d)
        renderAlerts(d)
        renderOrders(d.actions, d.actionCount)
    }

    private fun renderChart(d: AdminDashboard) {
        val first = d.series.first().month
        val last = d.series.last().month
        binding.tvChartSub.text = getString(
            R.string.ad_chart_sub,
            first.month.getDisplayName(TextStyle.SHORT, ID),
            "${last.month.getDisplayName(TextStyle.SHORT, ID)} ${last.year}"
        )
        binding.chart.setData(d.series.map { it.month.month.getDisplayName(TextStyle.SHORT, ID) to it.amount })
        val peak = d.series.maxOf { it.amount }
        binding.chartPeak.isVisible = peak > 0
        binding.tvChartPeak.text = "Rp " + compact(peak)
    }

    private fun compact(v: Long): String =
        if (v >= 1_000_000) String.format(ID, "%.1f Jt", v / 1_000_000.0) else v.toRupiah().removePrefix("Rp ")

    private fun renderAlerts(d: AdminDashboard) {
        val container = binding.alertContainer
        container.removeAllViews()
        var count = 0
        fun add(
            items: List<AdminBooking>, titleRes: Int, tagRes: Int, footText: String,
            box: Int, icon: Int, tagBg: Int, tagFg: Int
        ) {
            if (items.isEmpty()) return
            val row = ItemAdminAlertBinding.inflate(layoutInflater, container, false)
            row.alertIconBox.backgroundTintList = ColorStateList.valueOf(color(box))
            row.alertIcon.imageTintList = ColorStateList.valueOf(color(icon))
            row.tvAlertTitle.text = getString(titleRes, items.size)
            row.tvAlertTag.setText(tagRes)
            row.tvAlertTag.backgroundTintList = ColorStateList.valueOf(color(tagBg))
            row.tvAlertTag.setTextColor(color(tagFg))
            row.tvAlertBody.text = items.take(3).joinToString(" • ") {
                getString(R.string.ad_alert_item, it.booking.carName, it.customer)
            }
            row.tvAlertFoot.text = footText
            container.addView(row.root)
            count++
        }
        add(
            d.late, R.string.ad_alert_late_title, R.string.ad_alert_late_tag,
            getString(R.string.ad_alert_foot_late, PricingPolicy.LATE_FEE_PER_HOUR.toRupiah()),
            R.color.error_container, R.color.on_error_container, R.color.error_container, R.color.on_error_container
        )
        add(
            d.dueToday, R.string.ad_alert_due_title, R.string.ad_alert_due_tag,
            getString(R.string.ad_alert_foot_due, PricingPolicy.LATE_TOLERANCE_HOURS),
            R.color.secondary_fixed, R.color.on_secondary_fixed, R.color.secondary_container, R.color.on_secondary_container
        )
        binding.alertsSection.isVisible = count > 0
        binding.tvAlertsCount.text = getString(R.string.ad_alerts_count, count)
    }

    private fun renderOrders(actions: List<AdminAction>, total: Int) {
        val container = binding.orderContainer
        container.removeAllViews()
        binding.tvOrdersCount.text = getString(R.string.ad_orders_count, total)
        binding.tvOrdersEmpty.isVisible = actions.isEmpty()
        actions.forEach { container.addView(orderCard(it).root) }
    }

    private fun orderCard(action: AdminAction): ItemAdminOrderBinding {
        val item = action.item
        val b = item.booking
        val row = ItemAdminOrderBinding.inflate(layoutInflater, binding.orderContainer, false)

        row.tvCode.text = item.code
        row.tvTime.text = timeText(b.createdAtMillis)
        row.tvInitials.text = initials(item.customer)
        row.tvCustomer.text = item.customer
        row.tvCarService.text = getString(
            R.string.ad_car_service, b.carName,
            getString(if (b.selfDrive) R.string.service_self else R.string.service_driver)
        )
        row.tvAmount.text = b.total.toRupiah()

        // Label & warna status
        val (chipText, chipBg, chipFg) = when (action.type) {
            AdminActionType.VERIFY -> Triple(R.string.ad_chip_verify, R.color.secondary_fixed, R.color.on_secondary_fixed)
            AdminActionType.VERIFY_PENALTY -> Triple(R.string.ad_chip_verify_penalty, R.color.error_container, R.color.on_error_container)
            AdminActionType.ASSIGN_DRIVER -> Triple(R.string.ad_chip_assign, R.color.error_container, R.color.on_error_container)
            AdminActionType.HANDOVER -> Triple(R.string.ad_chip_handover, R.color.primary_fixed, R.color.on_primary_fixed)
            AdminActionType.RETURN -> Triple(R.string.ad_chip_return, R.color.secondary_fixed, R.color.on_secondary_fixed)
        }
        row.chip.backgroundTintList = ColorStateList.valueOf(color(chipBg))
        row.chipDot.backgroundTintList = ColorStateList.valueOf(color(chipFg))
        row.tvChip.setText(chipText)
        row.tvChip.setTextColor(color(chipFg))

        // Info baris bawah + tombol
        val pickup = if (b.deliverToAddress) {
            getString(R.string.ad_info_pickup_deliver, item.extras.address ?: "-")
        } else {
            getString(R.string.ad_info_pickup_pool)
        }
        row.tvAmountSub.text = getString(R.string.ad_days, b.price.days)
        when (action.type) {
            AdminActionType.VERIFY -> {
                val method = item.payment?.method
                row.tvAmountSub.text = Bank.values().firstOrNull { it.methodKey == method }?.fullName
                    ?: if (method == "qris") getString(R.string.success_method_qris) else getString(R.string.success_method_cash)
                row.icInfo.setImageResource(R.drawable.ic_receipt_long)
                row.tvInfo.setText(if (method == "cash") R.string.ad_info_no_proof else R.string.ad_info_proof)
                row.tvPrimary.setText(R.string.ad_btn_verify)
                row.btnPrimary.setOnClickListener { confirmVerify(item) }
                row.btnSecondary.isVisible = true
                row.tvSecondary.setText(R.string.ad_btn_reject)
                row.btnSecondary.setOnClickListener { confirmReject(item) }
            }
            AdminActionType.VERIFY_PENALTY -> {
                val due = (b.penaltyDue.takeIf { it > 0 } ?: item.penaltyPayment?.amount ?: 0L)
                row.tvAmount.text = due.toRupiah()
                row.tvAmountSub.text = getString(R.string.pen_status_unpaid)
                row.icInfo.setImageResource(R.drawable.ic_receipt_long)
                row.tvInfo.text = getString(R.string.ad_info_penalty_proof, due.toRupiah())
                row.tvPrimary.setText(R.string.ad_btn_verify_penalty)
                row.btnPrimary.setOnClickListener { confirmVerifyPenalty(item) }
                row.btnSecondary.isVisible = true
                row.tvSecondary.setText(R.string.ad_btn_reject)
                row.btnSecondary.setOnClickListener { confirmRejectPenalty(item) }
            }
            AdminActionType.ASSIGN_DRIVER -> {
                row.icInfo.setImageResource(R.drawable.ic_location_on)
                row.tvInfo.text = pickup
                row.icPrimary.setImageResource(R.drawable.ic_person)
                row.tvPrimary.setText(R.string.ad_btn_assign)
                row.btnPrimary.setOnClickListener { pickDriver(item) }
            }
            AdminActionType.HANDOVER -> {
                row.icInfo.setImageResource(R.drawable.ic_location_on)
                row.tvInfo.text = item.extras.driverName?.let { getString(R.string.ad_info_driver, it) } ?: pickup
                row.tvPrimary.setText(R.string.ad_btn_handover)
                row.btnPrimary.setOnClickListener { openHandover(item) }
            }
            AdminActionType.RETURN -> {
                row.icInfo.setImageResource(R.drawable.ic_schedule)
                row.tvInfo.text = getString(R.string.ad_info_return_date, b.returnDate.format(SHORT_DATE))
                row.tvPrimary.setText(R.string.ad_btn_return)
                row.btnPrimary.setOnClickListener { openCheckIn(item) }
            }
        }
        return row
    }

    private fun timeText(millis: Long?): String {
        if (millis == null) return "-"
        val dt = Instant.ofEpochMilli(millis).atZone(WIB)
        return if (dt.toLocalDate() == LocalDate.now(WIB)) {
            getString(R.string.ad_time_today, dt.format(HOUR_MINUTE))
        } else {
            getString(R.string.ad_time_other, dt.format(DATE_TIME))
        }
    }

    private fun initials(name: String): String =
        name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2)
            .joinToString("") { it.first().uppercase() }.ifEmpty { "?" }

    // ---------- Aksi ----------

    private fun confirmVerify(item: AdminBooking) {
        // Pop up bukti pembayaran dulu; admin memilih Valid / Tolak / Batal.
        ProofDialog.show(
            fragment = this, item = item, penalty = false,
            onVerify = { execute(R.string.ad_done_verify) { AdminRepository.verifyPayment(item.booking.bookingId) } },
            onReject = { confirmReject(item) }
        )
    }

    private fun confirmVerifyPenalty(item: AdminBooking) {
        ProofDialog.show(
            fragment = this, item = item, penalty = true,
            onVerify = { execute(R.string.ad_done_verify_penalty) { AdminRepository.verifyPenaltyPayment(item.booking.bookingId) } },
            onReject = { confirmRejectPenalty(item) }
        )
    }

    private fun confirmRejectPenalty(item: AdminBooking) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ad_confirm_reject_penalty_title)
            .setMessage(R.string.ad_confirm_reject_penalty_msg)
            .setNegativeButton(R.string.ad_cancel, null)
            .setPositiveButton(R.string.ad_confirm_yes) { _, _ ->
                execute(R.string.ad_done_reject_penalty) { AdminRepository.rejectPenaltyPayment(item.booking.bookingId) }
            }
            .show()
    }

    private fun confirmReject(item: AdminBooking) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ad_confirm_reject_title)
            .setMessage(R.string.ad_confirm_reject_msg)
            .setNegativeButton(R.string.ad_cancel, null)
            .setPositiveButton(R.string.ad_confirm_yes) { _, _ ->
                execute(R.string.ad_done_reject) { AdminRepository.rejectPayment(item.booking.bookingId) }
            }
            .show()
    }

    private fun confirmSimple(
        title: Int, message: Int, item: AdminBooking, done: Int, block: suspend () -> Unit
    ) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(getString(message, item.code))
            .setNegativeButton(R.string.ad_cancel, null)
            .setPositiveButton(R.string.ad_confirm_yes) { _, _ -> execute(done, block) }
            .show()
    }

    /** Buka layar Pengembalian (hitung denda, deposit, tanda tangan) untuk pesanan ini. */
    private fun openCheckIn(item: AdminBooking) {
        findNavController().navigate(
            R.id.action_global_checkin,
            Bundle().apply { putString("bookingId", item.booking.bookingId) }
        )
    }

    /** Buka layar Serah Terima (inspeksi + tanda tangan) untuk pesanan ini. */
    private fun openHandover(item: AdminBooking) {
        findNavController().navigate(
            R.id.action_global_handover,
            Bundle().apply { putString("bookingId", item.booking.bookingId) }
        )
    }

    /** Buka layar Tugaskan Driver untuk pesanan ini. */
    private fun pickDriver(item: AdminBooking) {
        findNavController().navigate(
            R.id.action_global_assign_driver,
            Bundle().apply { putString("bookingId", item.booking.bookingId) }
        )
    }

    private fun execute(done: Int, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                block()
                showToast(getString(done))
                load(spinner = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(friendlyError(e))
            } finally {
                busy = false
            }
        }
    }

    private fun contactDispatch() {
        if (!requireContext().openWhatsApp(PaymentInfo.CS_WHATSAPP, getString(R.string.ad_help_text))) {
            showToast(getString(R.string.ad_wa_error))
        }
    }

    private fun showToast(message: String) {
        if (_binding == null) return
        binding.tvToast.text = message
        binding.toast.showTemporarily(fromTranslationY = dp(8), durationMs = 2400L)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        val WIB: ZoneId = ZoneId.of("Asia/Jakarta")
        val ID: Locale = Locale("id", "ID")
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", ID)
        val SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", ID)
        val HOUR_MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM, HH:mm", ID)
    }
}

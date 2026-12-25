package com.rodalaju.rental.ui.admin

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AppData
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.FinancialReport
import com.rodalaju.rental.data.PricingConfig
import com.rodalaju.rental.data.PricingValues
import com.rodalaju.rental.data.ReportBooking
import com.rodalaju.rental.data.ReportCalculator
import com.rodalaju.rental.data.ReportPeriod
import com.rodalaju.rental.data.ReportRepository
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.databinding.FragmentAdminReportsBinding
import com.rodalaju.rental.databinding.ItemReportCarBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.loadCarImageOrClear
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Laporan & Tarif (admin).
 *  - Tab Laporan Finansial: omzet, rincian pendapatan, armada terfavorit per periode; ekspor CSV (Excel) dan PDF.
 *    Dihitung dari bookings berstatus dibayar (sama dengan Dashboard).
 *  - Tab Tarif & Denda: mengubah tarif driver, luar kota, BBM, over KM, dan denda keterlambatan
 *    (settings/pricing). Perubahan dipakai [com.rodalaju.rental.data.PricingPolicy] di semua layar.
 */
class AdminReportsFragment : Fragment() {

    private var _binding: FragmentAdminReportsBinding? = null
    private val binding get() = _binding!!

    private var showRates = false
    private var bookings: List<ReportBooking>? = null
    private var period: ReportPeriod? = null
    private var report: FinancialReport? = null
    private var busy = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentAdminReportsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (UserSession.role != "admin") {
            Toast.makeText(requireContext(), R.string.ad_denied, Toast.LENGTH_SHORT).show()
            findNavController().popBackStack()
            return
        }
        with(binding) {
            btnBack.setOnClickListener { findNavController().popBackStack() }
            btnRefresh.setOnClickListener { load(spinner = false) }
            btnRetry.setOnClickListener { load(spinner = true) }
            tabReport.setOnClickListener { selectTab(rates = false) }
            tabRates.setOnClickListener { selectTab(rates = true) }
            rowPeriod.setOnClickListener { pickPeriod() }
            btnCsv.setOnClickListener { export(pdf = false) }
            btnPdf.setOnClickListener { export(pdf = true) }
            btnSave.setOnClickListener { confirmSave() }
            btnDefaults.setOnClickListener {
                fillRates(PricingConfig.DEFAULTS)
                toast(getString(R.string.rp_defaults_done))
            }
        }
        applyPreset(PRESET_MONTH)
        fillRates(PricingConfig.current)
        selectTab(rates = false)
        load(spinner = true)
    }

    // ---------- Tab ----------

    private fun selectTab(rates: Boolean) {
        showRates = rates
        binding.scrollReport.visibility = if (!rates && bookings != null) View.VISIBLE else View.INVISIBLE
        binding.scrollRates.isVisible = rates
        binding.saveBar.isVisible = rates
        styleTab(binding.tabReport, !rates)
        styleTab(binding.tabRates, rates)
        updateOverlays()
    }

    private fun styleTab(tab: TextView, selected: Boolean) {
        tab.setBackgroundResource(if (selected) R.drawable.bg_card_white_12 else 0)
        tab.setTextColor(color(if (selected) R.color.primary else R.color.on_surface_variant))
        tab.compoundDrawableTintList = ColorStateList.valueOf(
            color(if (selected) R.color.secondary else R.color.on_surface_variant)
        )
        tab.elevation = if (selected) 2f else 0f
    }

    /** Spinner / pesan gagal hanya relevan untuk tab Laporan (tab Tarif memakai data yang sudah ada). */
    private fun updateOverlays() {
        if (showRates) {
            binding.progress.isVisible = false
            binding.errorBox.isVisible = false
        }
    }

    // ---------- Muat laporan ----------

    private fun load(spinner: Boolean) {
        if (spinner && !showRates) {
            binding.errorBox.isVisible = false
            binding.progress.isVisible = true
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (CarRepository.cars.isEmpty()) AppData.preload()   // foto & nama armada
                runCatching { PricingConfig.load() }
                val data = ReportRepository.load()
                if (bookings == null) fillRates(PricingConfig.current)   // jangan timpa isian yang sedang diedit
                bookings = data
                binding.progress.isVisible = false
                binding.errorBox.isVisible = false
                selectTab(showRates)
                render()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _binding?.let { b ->
                    b.progress.isVisible = false
                    if (bookings == null) {
                        b.errorBox.isVisible = !showRates
                    } else {
                        toast(friendlyError(e))
                    }
                }
            }
        }
    }

    // ---------- Periode ----------

    private fun applyPreset(preset: Int) {
        val today = ReportRepository.today()
        period = when (preset) {
            PRESET_LAST -> {
                val first = today.withDayOfMonth(1).minusMonths(1)
                ReportPeriod(first, first.withDayOfMonth(first.lengthOfMonth()), getString(R.string.rp_p_last))
            }
            PRESET_30 -> ReportPeriod(today.minusDays(29), today, getString(R.string.rp_p_30))
            PRESET_YEAR -> ReportPeriod(today.withDayOfYear(1), today, getString(R.string.rp_p_year))
            else -> ReportPeriod(today.withDayOfMonth(1), today, getString(R.string.rp_p_month))
        }
        render()
    }

    private fun pickPeriod() {
        val labels = arrayOf(
            getString(R.string.rp_p_month), getString(R.string.rp_p_last), getString(R.string.rp_p_30),
            getString(R.string.rp_p_year), getString(R.string.rp_p_custom)
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.rp_period_pick)
            .setItems(labels) { _, which ->
                if (which == PRESET_CUSTOM) pickCustomRange() else applyPreset(which)
            }
            .show()
    }

    private fun pickCustomRange() {
        val picker = MaterialDatePicker.Builder.dateRangePicker()
            .setTitleText(R.string.rp_period_pick)
            .build()
        picker.addOnPositiveButtonClickListener { sel ->
            val start = Instant.ofEpochMilli(sel.first).atZone(ZoneOffset.UTC).toLocalDate()
            val end = Instant.ofEpochMilli(sel.second).atZone(ZoneOffset.UTC).toLocalDate()
            period = ReportPeriod(start, end, getString(R.string.rp_p_custom_label))
            render()
        }
        picker.show(childFragmentManager, "report-range")
    }

    // ---------- Tampilan laporan ----------

    private fun render() {
        val b = _binding ?: return
        val p = period ?: return
        b.tvPeriodLabel.text = p.label
        b.tvRange.text = getString(R.string.rp_range, p.start.format(DATE), p.end.format(DATE))
        b.tvRangeSub.text = getString(R.string.rp_range_days, p.days)
        val data = bookings ?: return

        val r = ReportCalculator.build(data, p)
        report = r

        b.tvGross.text = r.gross.toRupiah()
        b.tvAvg.text = getString(R.string.rp_avg, r.dailyAverage.toRupiah())
        val change = r.changePercent
        b.tvChange.isVisible = change != null
        if (change != null) {
            b.tvChange.text = getString(R.string.rp_change, String.format(ID, "%+.1f", change))
            val up = change >= 0
            b.tvChange.backgroundTintList = ColorStateList.valueOf(
                color(if (up) R.color.secondary_container else R.color.error_container)
            )
            b.tvChange.setTextColor(color(if (up) R.color.on_secondary_container else R.color.on_error_container))
            b.tvChange.compoundDrawableTintList = ColorStateList.valueOf(
                color(if (up) R.color.on_secondary_container else R.color.on_error_container)
            )
        }

        b.tvRental.text = r.rental.toRupiah()
        b.tvRentalNote.text = getString(R.string.rp_share_note, String.format(ID, "%.1f", r.share(r.rental)))
        b.tvDriver.text = r.driver.toRupiah()
        b.tvDriverNote.text = getString(R.string.rp_driver_note, r.driverTrips)
        b.tvPenalty.text = r.penalties.toRupiah()
        b.tvPenaltyNote.text = getString(R.string.rp_penalty_note, r.penaltyCount)
        b.tvDelivery.text = r.delivery.toRupiah()
        b.tvDeliveryNote.text = getString(R.string.rp_delivery_note, r.deliveryCount)
        b.tvDiscount.isVisible = r.discount > 0
        b.tvDiscount.text = getString(R.string.rp_discount_note, r.discount.toRupiah())

        b.fleetContainer.removeAllViews()
        b.tvFleetEmpty.isVisible = r.topFleet.isEmpty()
        val barColors = intArrayOf(R.color.secondary_container, R.color.primary, R.color.primary_container)
        r.topFleet.forEachIndexed { i, f ->
            val row = ItemReportCarBinding.inflate(layoutInflater, b.fleetContainer, false)
            row.tvName.text = CarRepository.byId(f.carId)?.name ?: f.name
            row.tvSub.text = getString(R.string.rp_fleet_line, f.daysRented, f.utilization)
            row.tvRevenue.text = f.revenue.toRupiah()
            row.imgCar.loadCarImageOrClear(CarRepository.byId(f.carId)?.image)
            row.barFill.backgroundTintList = ColorStateList.valueOf(color(barColors[i.coerceAtMost(2)]))
            (row.barFill.layoutParams as LinearLayout.LayoutParams).weight = f.utilization.toFloat()
            (row.barRest.layoutParams as LinearLayout.LayoutParams).weight = (100 - f.utilization).toFloat()
            b.fleetContainer.addView(row.root)
        }
    }

    // ---------- Ekspor ----------

    private fun export(pdf: Boolean) {
        val r = report ?: return
        if (busy) return
        busy = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val ctx = requireContext()
                val file = withContext(Dispatchers.IO) {
                    runCatching {
                        val dir = File(ctx.cacheDir, "reports").apply { mkdirs() }
                        File(dir, ReportExport.fileName(r, if (pdf) "pdf" else "csv")).also {
                            if (pdf) ReportExport.writePdf(ctx, r, it) else ReportExport.writeCsv(r, it)
                        }
                    }.getOrNull()
                }
                if (file == null) {
                    toast(getString(R.string.rp_export_failed))
                } else {
                    share(file, r, pdf)
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                busy = false
            }
        }
    }

    private fun share(file: File, r: FinancialReport, pdf: Boolean) {
        val ctx = context ?: return
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = if (pdf) "application/pdf" else "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.rp_share_subject, ReportExport.rangeText(r)))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(send, getString(R.string.rp_share_title)))
        } catch (e: ActivityNotFoundException) {
            toast(getString(R.string.rp_no_app))
        }
    }

    // ---------- Tarif & denda ----------

    private fun fillRates(v: PricingValues) {
        val b = _binding ?: return
        b.etTolerance.setText(v.lateToleranceHours.toString())
        b.etLateFee.setText(v.lateFeePerHour.toString())
        b.etFuel.setText(v.fuelPerStrip.toString())
        b.etDeliveryKm.setText(v.deliveryFeePerKm.toString())
        b.etDriverIn.setText(v.driverInTownPerDay.toString())
        b.etDriverOut.setText(v.driverOutTownPerDay.toString())
    }

    private fun number(field: EditText): Long? =
        field.text?.toString().orEmpty().filter { it.isDigit() }.toLongOrNull()

    /** Nilai dari isian; null (dan pesan) bila ada kolom kosong atau tidak wajar. */
    private fun readRates(): PricingValues? {
        val b = binding
        val values = listOf(
            number(b.etTolerance), number(b.etLateFee), number(b.etFuel),
            number(b.etDriverIn), number(b.etDriverOut), number(b.etDeliveryKm)
        )
        if (values.any { it == null }) {
            toast(getString(R.string.rp_invalid))
            return null
        }
        val v = PricingValues(
            lateToleranceHours = values[0]!!.toInt(),
            lateFeePerHour = values[1]!!,
            fuelPerStrip = values[2]!!,
            driverInTownPerDay = values[3]!!,
            driverOutTownPerDay = values[4]!!,
            deliveryFeePerKm = values[5]!!
        )
        v.problem()?.let {
            toast(it)
            return null
        }
        return v
    }

    private fun confirmSave() {
        val v = readRates() ?: return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.rp_confirm_title)
            .setMessage(R.string.rp_confirm_msg)
            .setPositiveButton(R.string.rp_confirm_do) { _, _ -> save(v) }
            .setNegativeButton(R.string.rp_cancel, null)
            .show()
    }

    private fun save(v: PricingValues) {
        if (busy) return
        busy = true
        binding.btnSave.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                PricingConfig.save(v)
                toast(getString(R.string.rp_saved))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(friendlyError(e))
            } finally {
                busy = false
                _binding?.btnSave?.isEnabled = true
            }
        }
    }

    private fun toast(text: String) {
        context?.let { Toast.makeText(it, text, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        val ID: Locale = Locale("id", "ID")
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", ID)
        const val PRESET_MONTH = 0
        const val PRESET_LAST = 1
        const val PRESET_30 = 2
        const val PRESET_YEAR = 3
        const val PRESET_CUSTOM = 4
    }
}

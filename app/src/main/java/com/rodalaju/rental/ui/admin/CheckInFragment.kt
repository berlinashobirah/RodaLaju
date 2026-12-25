package com.rodalaju.rental.ui.admin

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.BodyDamage
import com.rodalaju.rental.data.BodyPart
import com.rodalaju.rental.data.Car
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.CheckInCalculator
import com.rodalaju.rental.data.CheckInInput
import com.rodalaju.rental.data.CheckInPolicy
import com.rodalaju.rental.data.CheckInReport
import com.rodalaju.rental.data.CheckInRepository
import com.rodalaju.rental.data.HandoverRepository
import com.rodalaju.rental.data.HandoverSnapshot
import com.rodalaju.rental.data.OrderDetail
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.OrderStatus
import com.rodalaju.rental.data.PricingPolicy
import com.rodalaju.rental.data.RentalRules
import com.rodalaju.rental.data.Settlement
import com.rodalaju.rental.data.TakenPhoto
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.data.deriveOrderStatus
import com.rodalaju.rental.data.orderCodeFor
import com.rodalaju.rental.databinding.FragmentCheckinBinding
import com.rodalaju.rental.databinding.ItemCheckinChargeBinding
import com.rodalaju.rental.ui.common.ImageCompressor
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.loadCarImage
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Pengembalian (Check In) oleh admin untuk pesanan "ongoing". Admin mengisi level BBM,
 * kondisi bodi/kabin/kelengkapan; denda dihitung otomatis (keterlambatan,
 * selisih BBM, kerusakan, kebersihan, kehilangan). Setelah kedua pihak tanda tangan, data tersimpan di
 * bookings/{id}/checkin dan status menjadi "completed" (lunas) atau "penalty_due" (masih ada kekurangan).
 */
class CheckInFragment : Fragment() {

    private var _binding: FragmentCheckinBinding? = null
    private val binding get() = _binding!!

    private var bookingId: String? = null
    private var detail: OrderDetail? = null
    private var car: Car? = null
    private var plate: String? = null
    private var code = ""
    private var customerName = "Penyewa"
    private var handover: HandoverSnapshot? = null

    private var arrivedAt = 0L
    private var deadline = 0L
    private var days = 1L

    private var endFuel = HandoverRepository.FUEL_BARS
    private var startFuel = HandoverRepository.FUEL_BARS
    private var damage = BodyDamage.NONE
    private var panels = 1
    private var stain = false
    private var settlement: Settlement? = null
    private var busy = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentCheckinBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (UserSession.role != "admin") {
            Toast.makeText(requireContext(), R.string.ad_denied, Toast.LENGTH_SHORT).show()
            findNavController().popBackStack()
            return
        }
        bookingId = requireArguments().getString("bookingId")
        with(binding) {
            btnBack.setOnClickListener { findNavController().popBackStack() }
            btnRetry.setOnClickListener { load() }
            btnBast.setOnClickListener { share() }
            btnSubmit.setOnClickListener { submit() }
            btnResetSign.setOnClickListener { signCustomer.clear(); signAdmin.clear() }
            signCustomer.onChanged = { signed -> tvCustomerHint.isVisible = !signed; recCustomer.isVisible = signed }
            signAdmin.onChanged = { signed -> tvAdminHint.isVisible = !signed; recAdmin.isVisible = signed }

            etDent.doAfterTextChanged { recalc() }

            chipBodyNone.setOnClickListener { setDamage(BodyDamage.NONE) }
            chipBodyScratch.setOnClickListener { setDamage(BodyDamage.SCRATCH) }
            chipBodyDent.setOnClickListener { setDamage(BodyDamage.DENT) }
            btnPanelMinus.setOnClickListener { if (panels > 1) { panels--; recalc() } }
            btnPanelPlus.setOnClickListener { if (panels < 12) { panels++; recalc() } }
            chipCabinOk.setOnClickListener { stain = false; recalc() }
            chipCabinStain.setOnClickListener { stain = true; recalc() }
            cbStnk.setOnCheckedChangeListener { _, _ -> recalc() }
            cbKey.setOnCheckedChangeListener { _, _ -> recalc() }
            cbToolkit.setOnCheckedChangeListener { _, _ -> recalc() }

            etDent.hint = getString(R.string.ci_dent_hint, PricingPolicy.DENT_MIN_PER_PANEL.toRupiah())
            tvPanelsLabel.text = getString(R.string.ci_panels, PricingPolicy.SCRATCH_PER_PANEL.toRupiah())
        }
        load()
    }

    // ---------- Muat ----------

    private fun load() {
        binding.errorBox.isVisible = false
        binding.progress.isVisible = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val id = bookingId ?: error(getString(R.string.asd_not_found))
                val d = OrderRepository.loadDetail(id)
                val payment = runCatching { OrderRepository.loadPayment(id) }.getOrNull()
                val status = deriveOrderStatus(d.booking.rawStatus, payment, d.booking.createdAtMillis, System.currentTimeMillis())
                if (status != OrderStatus.ONGOING) error(getString(R.string.ci_not_ongoing))

                code = orderCodeFor(d.booking, payment)
                customerName = d.extras.customerName ?: "Penyewa"
                car = CarRepository.byId(d.booking.carId)
                plate = d.extras.plate
                    ?: car?.plate?.takeIf { it.isNotBlank() }
                    ?: OrderRepository.plateOf(d.booking.carId)
                handover = runCatching { CheckInRepository.loadHandover(id) }.getOrNull()
                val phone = CheckInRepository.customerPhone(id)
                detail = d

                arrivedAt = System.currentTimeMillis()
                deadline = CheckInPolicy.deadlineMillis(d.booking.returnDate, d.booking.returnTime)
                days = (ChronoUnit.DAYS.between(d.booking.pickupDate, d.booking.returnDate) + 1).coerceAtLeast(1)
                startFuel = handover?.fuelBars ?: HandoverRepository.FUEL_BARS
                endFuel = startFuel

                bindSummary(d, phone)
                buildFuelBar()
                bindBodyRef()

                binding.progress.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                binding.bottomBar.isVisible = true
                setDamage(BodyDamage.NONE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.progress.isVisible = false
                binding.scroll.visibility = View.INVISIBLE
                binding.bottomBar.isVisible = false
                binding.tvError.text = friendlyError(e)
                binding.errorBox.isVisible = true
            }
        }
    }

    private fun bindSummary(d: OrderDetail, phone: String?) {
        val b = d.booking
        with(binding) {
            tvCode.text = code
            tvCar.text = b.carName
            tvPlate.text = plate ?: getString(R.string.ci_plate_none)
            tvService.setText(if (b.selfDrive) R.string.service_self else R.string.service_driver)
            car?.let { imgCar.loadCarImage(it.image) }
            tvCustomer.text = customerName
            tvPhone.text = phone ?: getString(R.string.ci_phone_none)
            tvSchedule.text = getString(R.string.ci_schedule_value, b.returnDate.format(SHORT_DATE), RentalRules.timeText(b.returnTime))
            tvArrived.text = getString(R.string.ci_arrived, Instant.ofEpochMilli(arrivedAt).atZone(WIB).format(DATE_TIME))
            tvCustomerLabel.text = getString(R.string.ci_sign_customer, customerName.shortName())
            tvAdminLabel.text = getString(R.string.ci_sign_admin, UserSession.name.shortName())
            tvBannerName.text = customerName
            tvFuelStart.text = getString(R.string.ci_fuel_start, startFuel)
        }
    }

    private fun bindBodyRef() {
        val notes = handover?.notes.orEmpty()
        binding.tvBodyRef.text = if (notes.isEmpty()) getString(R.string.ci_body_ref_none) else {
            val text = notes.entries.joinToString("; ") { (key, note) -> "${partName(key)}: $note" }
            getString(R.string.ci_body_ref, text)
        }
    }

    private fun partName(key: String): String = getString(
        when (BodyPart.values().firstOrNull { it.key == key }) {
            BodyPart.FRONT -> R.string.ho_part_front
            BodyPart.RIGHT -> R.string.ho_part_right
            BodyPart.LEFT -> R.string.ho_part_left
            BodyPart.GLASS -> R.string.ho_part_glass
            BodyPart.TIRES -> R.string.ho_part_tires
            BodyPart.INTERIOR -> R.string.ho_part_interior
            null -> R.string.ho_part_front
        }
    )

    private fun String.shortName(): String {
        val parts = trim().split(" ").filter { it.isNotEmpty() }
        return if (parts.size <= 1) this else parts.first() + " " + parts[1].first() + "."
    }

    // ---------- Input ----------

    private fun buildFuelBar() {
        val ctx = requireContext()
        binding.fuelBar.removeAllViews()
        for (i in 1..HandoverRepository.FUEL_BARS) {
            binding.fuelBar.addView(TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i > 1) marginStart = dp(5).toInt()
                }
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.bg_round_2)
                setTextAppearance(R.style.TextAppearance_RodaLaju_LabelSm)
                contentDescription = getString(R.string.ho_fuel_value, i)
                setOnClickListener { if (!busy) { endFuel = i; recalc() } }
            })
        }
    }

    private fun setDamage(value: BodyDamage) {
        damage = value
        recalc()
    }

    private fun selectChip(view: TextView, selected: Boolean) {
        view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected_amber else R.drawable.bg_chip_unselected)
        view.setTextColor(color(if (selected) R.color.on_secondary_container else R.color.on_surface_variant))
    }

    private fun buildInput(): CheckInInput = CheckInInput(
        startKm = null,
        endKm = null,
        startFuel = startFuel,
        endFuel = endFuel,
        deadlineMillis = deadline,
        returnedAtMillis = arrivedAt,
        damage = damage,
        scratchPanels = panels,
        dentAmount = digits(binding.etDent) ?: 0L,
        stain = stain,
        stnkMissing = !binding.cbStnk.isChecked,
        keyMissing = !binding.cbKey.isChecked,
        toolkitMissing = !binding.cbToolkit.isChecked
    )

    private fun digits(et: EditText): Long? =
        et.text?.toString()?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() }?.toLongOrNull()

    // ---------- Hitung & tampilkan ----------

    private fun recalc() {
        if (_binding == null || detail == null) return
        val input = buildInput()
        val s = CheckInCalculator.compute(input)
        settlement = s
        renderSummaryLate(s)
        renderFuel(s)
        renderCondition(input, s)
        renderSettlement(input, s)
        renderSubmitButton(s)
    }

    private fun duration(minutes: Long): String {
        val h = minutes / 60
        val m = minutes % 60
        return if (h > 0) getString(R.string.ci_duration_hm, h.toInt(), m.toInt()) else getString(R.string.ci_duration_m, m.toInt())
    }

    private fun renderSummaryLate(s: Settlement) {
        val late = s.lateMinutes > 0
        with(binding) {
            tvLate.text = if (late) getString(R.string.ci_late, duration(s.lateMinutes)) else getString(R.string.ci_on_time)
            tvLate.setTextColor(color(if (late) R.color.error else R.color.tertiary))
            tvLateShort.text = if (late) "+" + duration(s.lateMinutes) else ""
            tvLateShort.isVisible = late
            icArrived.imageTintList = ColorStateList.valueOf(color(if (late) R.color.error else R.color.tertiary))
            arrivedRow.backgroundTintList =
                if (late) ColorStateList.valueOf(color(R.color.error_container)) else null
        }
    }

    private fun renderFuel(s: Settlement) {
        with(binding) {
            for (idx in 0 until fuelBar.childCount) {
                val seg = fuelBar.getChildAt(idx) as TextView
                val on = idx < endFuel
                val lost = !on && idx < startFuel
                seg.backgroundTintList = ColorStateList.valueOf(color(if (on) R.color.secondary_container else R.color.surface_variant))
                seg.setTextColor(color(R.color.outline))
                seg.text = if (lost) "-${idx - endFuel + 1}" else ""
            }
            tvFuelNow.text = getString(R.string.ci_fuel_now, endFuel)
            tvFuelShort.text = if (s.fuelShort > 0) getString(R.string.ci_fuel_short, s.fuelShort) else getString(R.string.ci_fuel_ok)
            tvFuelShort.setTextColor(color(if (s.fuelShort > 0) R.color.error else R.color.tertiary))
            rowFuelFee.isVisible = s.fuelShort > 0
            tvFuelFeeLabel.text = getString(R.string.ci_fuel_fee, s.fuelShort, PricingPolicy.FUEL_PER_STRIP.toRupiah())
            tvFuelFee.text = s.fuelFee.toRupiah()
        }
    }

    private fun renderCondition(i: CheckInInput, s: Settlement) {
        with(binding) {
            selectChip(chipBodyNone, damage == BodyDamage.NONE)
            selectChip(chipBodyScratch, damage == BodyDamage.SCRATCH)
            selectChip(chipBodyDent, damage == BodyDamage.DENT)
            scratchBox.isVisible = damage == BodyDamage.SCRATCH
            etDent.isVisible = damage == BodyDamage.DENT
            etDamageNote.isVisible = damage != BodyDamage.NONE
            tvPanels.text = panels.toString()
            tvBodyFee.text = s.damageFee.toRupiah()
            tvBodyFee.setTextColor(color(if (s.damageFee > 0) R.color.error else R.color.on_surface_variant))

            selectChip(chipCabinOk, !stain)
            selectChip(chipCabinStain, stain)
            tvCabinFee.text = s.cleanFee.toRupiah()
            tvCabinFee.setTextColor(color(if (s.cleanFee > 0) R.color.error else R.color.on_surface_variant))

            cbStnk.text = plate?.let { getString(R.string.ci_doc_stnk_plate, it) } ?: getString(R.string.ci_doc_stnk)
            cbKey.text = getString(R.string.ci_doc_key)
            cbToolkit.text = getString(R.string.ci_doc_toolkit)
            if (i.stnkMissing) cbStnk.text = cbStnk.text.toString() + " — " + getString(R.string.ci_missing_fee, PricingPolicy.LOST_STNK.toRupiah())
            if (i.keyMissing) cbKey.text = cbKey.text.toString() + " — " + getString(R.string.ci_missing_fee, PricingPolicy.LOST_KEY.toRupiah())
            if (i.toolkitMissing) cbToolkit.text = cbToolkit.text.toString() + " — " + getString(R.string.ci_missing_note)
            tvDocsFee.text = s.lossFee.toRupiah()
            tvDocsFee.setTextColor(color(if (s.lossFee > 0) R.color.error else R.color.on_surface_variant))

            val issue = s.damageFee > 0 || s.cleanFee > 0 || i.stnkMissing || i.keyMissing || i.toolkitMissing
            tvCondBadge.setText(if (issue) R.string.ci_badge_issue else R.string.ci_badge_ok)
            tvCondBadge.backgroundTintList = ColorStateList.valueOf(
                color(if (issue) R.color.secondary_fixed else R.color.surface_container_high)
            )
        }
    }

    /** Baris rincian potongan yang bernilai > 0 (urutan sama dengan desain). */
    private fun chargeLines(i: CheckInInput, s: Settlement): List<Triple<String, String, Long>> {
        val list = mutableListOf<Triple<String, String, Long>>()
        if (s.lateFee > 0) list += Triple(
            getString(R.string.ci_charge_late),
            getString(R.string.ci_charge_late_detail, duration(s.lateMinutes), PricingPolicy.LATE_TOLERANCE_HOURS, s.lateHours.toInt(), PricingPolicy.LATE_FEE_PER_HOUR.toRupiah()),
            s.lateFee
        )
        if (s.fuelFee > 0) list += Triple(
            getString(R.string.ci_charge_fuel),
            getString(R.string.ci_charge_fuel_detail, s.fuelShort, PricingPolicy.FUEL_PER_STRIP.toRupiah()),
            s.fuelFee
        )
        if (s.damageFee > 0) list += Triple(
            getString(R.string.ci_charge_damage),
            if (i.damage == BodyDamage.SCRATCH) getString(R.string.ci_charge_damage_scratch, i.scratchPanels, PricingPolicy.SCRATCH_PER_PANEL.toRupiah())
            else getString(R.string.ci_charge_damage_dent),
            s.damageFee
        )
        if (s.cleanFee > 0) list += Triple(getString(R.string.ci_charge_clean), getString(R.string.ci_charge_clean_detail), s.cleanFee)
        if (s.lossFee > 0) {
            val items = listOfNotNull(
                if (i.stnkMissing) getString(R.string.ci_doc_stnk) else null,
                if (i.keyMissing) getString(R.string.ci_doc_key) else null
            ).joinToString(", ")
            list += Triple(getString(R.string.ci_charge_loss), items, s.lossFee)
        }
        return list
    }

    private fun renderSettlement(i: CheckInInput, s: Settlement) {
        with(binding) {
            chargeList.removeAllViews()
            val lines = chargeLines(i, s)
            if (lines.isEmpty()) {
                val row = ItemCheckinChargeBinding.inflate(layoutInflater, chargeList, false)
                row.tvTitle.setText(R.string.ci_none_detail)
                row.tvDetail.visibility = View.GONE
                row.tvAmount.text = 0L.toRupiah()
                row.tvAmount.setTextColor(color(R.color.on_surface_variant))
                chargeList.addView(row.root)
            } else {
                lines.forEachIndexed { idx, (title, detail, amount) ->
                    val row = ItemCheckinChargeBinding.inflate(layoutInflater, chargeList, false)
                    row.tvTitle.text = "${idx + 1}. $title"
                    row.tvDetail.text = detail
                    row.tvAmount.text = "- " + amount.toRupiah()
                    chargeList.addView(row.root)
                }
            }
            tvTotal.text = s.total.toRupiah()
            tvTotal.setTextColor(color(if (s.total > 0) R.color.error else R.color.on_surface_variant))

            when {
                s.due > 0 -> {
                    tvBannerLabel.setText(R.string.ci_banner_due)
                    tvBannerAmount.text = s.due.toRupiah()
                    tvBannerNote.setText(R.string.ci_banner_due_note)
                }
                else -> {
                    tvBannerLabel.setText(R.string.ci_banner_clear)
                    tvBannerAmount.text = 0L.toRupiah()
                    tvBannerNote.setText(R.string.ci_banner_clear_note)
                }
            }
        }
    }

    private fun renderSubmitButton(s: Settlement) {
        val (label, amount) = when {
            s.due > 0 -> R.string.ci_submit_due to s.due
            else -> R.string.ci_submit_clear to 0L
        }
        binding.btnSubmit.text = if (busy) getString(R.string.ci_submitting)
        else if (s.due > 0) getString(label) + "  " + amount.toRupiah()
        else getString(label)
    }

    private fun num(v: Long): String = String.format(ID, "%,d", v)

    // ---------- Kirim ----------

    private fun firstProblem(i: CheckInInput): Pair<Int, View>? {
        return when {
        i.damage == BodyDamage.DENT && i.dentAmount <= 0 -> R.string.ci_need_dent to binding.sectionCond
        !binding.signCustomer.isSigned || !binding.signAdmin.isSigned -> R.string.ci_need_sign to binding.sectionSign
        else -> null
        }
    }

    private fun submit() {
        if (busy) return
        val d = detail ?: return
        val input = buildInput()
        firstProblem(input)?.let { (message, section) ->
            binding.scroll.smoothScrollTo(0, section.top - dp(8).toInt())
            snack(message)
            return
        }
        val s = CheckInCalculator.compute(input)
        val message = when {
            s.due > 0 -> getString(R.string.ci_confirm_due, s.total.toRupiah(), s.due.toRupiah(), code)
            else -> getString(R.string.ci_confirm_clear, code)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ci_confirm_title)
            .setMessage(message)
            .setNegativeButton(R.string.ad_cancel, null)
            .setPositiveButton(R.string.ci_confirm_yes) { _, _ -> send(d, input, s) }
            .show()
    }

    private fun send(d: OrderDetail, input: CheckInInput, s: Settlement) {
        val customerSign = binding.signCustomer.toPng() ?: return
        val adminSign = binding.signAdmin.toPng() ?: return
        val report = CheckInReport(
            input = input,
            settlement = s,
            damageNote = binding.etDamageNote.text?.toString()?.trim()?.takeIf { it.isNotEmpty() && input.damage != BodyDamage.NONE },
            odometerPhoto = null,
            customerName = customerName,
            adminName = UserSession.name,
            customerSignature = customerSign,
            adminSignature = adminSign
        )
        val charges = chargeLines(input, s).map { (title, detail, amount) ->
            mapOf<String, Any>("title" to title, "detail" to detail, "amount" to amount)
        }
        setBusy(true)
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                CheckInRepository.submit(d.booking.bookingId, report, charges)
                Toast.makeText(
                    appContext,
                    if (s.due > 0) R.string.ci_done_due else R.string.ci_done_completed,
                    Toast.LENGTH_LONG
                ).show()
                findNavController().popBackStack()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setBusy(false)
                Toast.makeText(appContext, friendlyError(e), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        if (_binding == null) return
        with(binding) {
            btnSubmit.isEnabled = !value
            btnBast.isEnabled = !value
            etDent.isEnabled = !value
            etDamageNote.isEnabled = !value
            signCustomer.isEnabled = !value
            signAdmin.isEnabled = !value
            btnResetSign.isEnabled = !value
        }
        settlement?.let { renderSubmitButton(it) }
    }

    // ---------- Bagikan Berita Acara ----------

    private fun share() {
        val d = detail ?: return
        val i = buildInput()
        val s = CheckInCalculator.compute(i)
        val lines = chargeLines(i, s)
        val breakdown = if (lines.isEmpty()) "- ${getString(R.string.ci_none_detail)}"
        else lines.joinToString("\n") { (title, detail, amount) -> "- $title ($detail): ${amount.toRupiah()}" }
        val text = getString(
            R.string.ci_share_text,
            code,
            listOfNotNull(d.booking.carName, plate).joinToString(" • "),
            customerName,
            Instant.ofEpochMilli(arrivedAt).atZone(WIB).format(DATE_TIME) + " WIB",
            startFuel,
            endFuel,
            breakdown,
            s.total.toRupiah(),
            s.due.toRupiah(),
            UserSession.name
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.ci_title) + " " + code)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.ci_bast)))
        } catch (e: ActivityNotFoundException) {
        }
    }

    private fun snack(@StringRes message: Int) {
        val b = _binding ?: return
        Snackbar.make(b.root, message, Snackbar.LENGTH_SHORT).setAnchorView(b.bottomBar).show()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        val ID: Locale = Locale("id", "ID")
        val WIB: ZoneId = ZoneId.of("Asia/Jakarta")
        val SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", ID)
        val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", ID)
    }
}

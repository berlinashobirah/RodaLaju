package com.rodalaju.rental.ui.admin

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AdminRepository
import com.rodalaju.rental.data.DriverCandidate
import com.rodalaju.rental.data.DriverOption
import com.rodalaju.rental.data.OrderDetail
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.data.orderCodeFor
import com.rodalaju.rental.databinding.FragmentAssignDriverBinding
import com.rodalaju.rental.databinding.ItemAssignDriverBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.openWhatsApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Tugaskan Driver (admin). Daftar driver dibaca dari koleksi "drivers"; ketersediaan dihitung dari pesanan
 * lain (confirmed / ongoing / penalty_due) yang sudah memakai driver itu pada tanggal yang beririsan.
 * Driver yang bentrok atau izin tampil tetapi tidak bisa dipilih. Dibuka dengan argumen "bookingId".
 */
class AssignDriverFragment : Fragment() {

    private enum class Tab(@StringRes val chipLabel: Int) {
        AVAILABLE(R.string.asd_chip_available),
        BUSY(R.string.asd_chip_busy),
        OFF(R.string.asd_chip_off)
    }

    private var _binding: FragmentAssignDriverBinding? = null
    private val binding get() = _binding!!

    private var bookingId: String? = null
    private var detail: OrderDetail? = null
    private var code = ""
    private var candidates: List<DriverCandidate> = emptyList()
    private var tab = Tab.AVAILABLE
    private var query = ""
    private var selectedId: String? = null
    private var busy = false
    private val chips = LinkedHashMap<Tab, TextView>()
    private val rows = LinkedHashMap<String, ItemAssignDriverBinding>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAssignDriverBinding.inflate(inflater, container, false)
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
            btnConfirm.setOnClickListener { confirm() }
            etSearch.doAfterTextChanged {
                query = it?.toString().orEmpty().trim().lowercase()
                renderList()
            }
        }
        buildChips()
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
                code = orderCodeFor(d.booking, payment)
                detail = d
                candidates = AdminRepository.loadDriverCandidates(d.booking)

                val stillOk = candidates.any { it.profile.id == selectedId && it.available }
                if (!stillOk) selectedId = recommended(candidates.filter { it.available }).firstOrNull()?.profile?.id

                binding.progress.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                binding.bottomBar.isVisible = true
                bindSummary(d)
                renderChips()
                renderList()
                updateBottom()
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

    // ---------- Tampilan ----------

    private fun bindSummary(d: OrderDetail) {
        val b = d.booking
        with(binding) {
            tvCar.text = b.carName
            tvCodeCustomer.text = "$code • " + getString(R.string.asd_customer, d.extras.customerName ?: "Penyewa")
            tvDays.text = getString(R.string.asd_days, b.price.days)
            tvPeriod.text = getString(R.string.ao_dates, b.pickupDate.format(LONG_DATE), b.returnDate.format(LONG_DATE)) +
                " • " + getString(R.string.ao_time_at, com.rodalaju.rental.data.RentalRules.timeText(b.pickupTime), com.rodalaju.rental.data.RentalRules.timeText(b.returnTime))
            tvPickup.text = if (b.deliverToAddress) d.extras.address ?: "-" else getString(R.string.ad_info_pickup_pool)
        }
    }

    private fun tabOf(c: DriverCandidate): Tab = when {
        c.onLeave -> Tab.OFF
        c.conflict != null -> Tab.BUSY
        else -> Tab.AVAILABLE
    }

    /** Rekomendasi: rating tertinggi, lalu paling banyak trip, lalu nama. */
    private fun recommended(list: List<DriverCandidate>): List<DriverCandidate> =
        list.sortedWith(
            compareByDescending<DriverCandidate> { it.profile.rating ?: 0.0 }
                .thenByDescending { it.profile.tripsCompleted ?: 0 }
                .thenBy { it.profile.name.lowercase() }
        )

    private fun matchesQuery(c: DriverCandidate): Boolean {
        if (query.isEmpty()) return true
        val p = c.profile
        return (listOfNotNull(p.name, p.nickname, p.city, p.specialty) + p.languages + p.routes)
            .any { it.lowercase().contains(query) }
    }

    private fun buildChips() {
        Tab.values().forEach { key ->
            val chip = layoutInflater.inflate(R.layout.item_quick_chip, binding.chipRow, false) as TextView
            chip.setOnClickListener {
                tab = key
                renderChips()
                renderList()
            }
            binding.chipRow.addView(chip)
            chips[key] = chip
        }
    }

    private fun renderChips() {
        val ctx = requireContext()
        chips.forEach { (key, view) ->
            view.text = getString(key.chipLabel, candidates.count { tabOf(it) == key })
            val selected = key == tab
            view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected_amber else R.drawable.bg_chip_unselected)
            view.setTextColor(ctx.color(if (selected) R.color.on_secondary_container else R.color.on_surface_variant))
        }
    }

    private fun renderList() {
        if (_binding == null) return
        val list = recommended(candidates.filter { tabOf(it) == tab && matchesQuery(it) })
        binding.listContainer.removeAllViews()
        rows.clear()
        list.forEach { c ->
            val row = bindCard(c)
            rows[c.profile.id] = row
            binding.listContainer.addView(row.root)
        }
        binding.tvEmpty.isVisible = list.isEmpty() && detail != null
    }

    private fun bindCard(c: DriverCandidate): ItemAssignDriverBinding {
        val p = c.profile
        val row = ItemAssignDriverBinding.inflate(layoutInflater, binding.listContainer, false)
        val state = tabOf(c)

        row.tvName.text = p.name
        val age = p.age
        val city = p.city
        row.tvMeta.isVisible = age != null || city != null
        row.tvMeta.text = when {
            age != null && city != null -> getString(R.string.asd_age_city, age, city)
            age != null -> getString(R.string.asd_age, age)
            else -> getString(R.string.asd_city, city)
        }

        // Foto (diperkecil agar hemat memori)
        val photo = p.photo?.let { bytes ->
            runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 4 })
            }.getOrNull()
        }
        row.imgPhoto.isVisible = photo != null
        row.imgPlaceholder.isVisible = photo == null
        if (photo != null) row.imgPhoto.setImageBitmap(photo)

        // Pil status
        val (pillText, pillBg, pillFg) = when (state) {
            Tab.AVAILABLE -> Triple(R.string.asd_pill_available, R.color.asd_green_bg, R.color.status_green_text)
            Tab.BUSY -> Triple(R.string.asd_pill_busy, R.color.error_container, R.color.on_error_container)
            Tab.OFF -> Triple(R.string.asd_pill_off, R.color.surface_container_high, R.color.on_surface_variant)
        }
        row.tvPill.setText(pillText)
        row.tvPill.backgroundTintList = ColorStateList.valueOf(color(pillBg))
        row.tvPill.setTextColor(color(pillFg))

        // Rating
        val rating = p.rating
        row.icStar.isVisible = rating != null
        row.tvRating.isVisible = rating != null
        if (rating != null) {
            val r = String.format(ID, "%.2f", rating)
            val trips = p.tripsCompleted
            row.tvRating.text =
                if (trips != null) getString(R.string.asd_rating, r, trips) else getString(R.string.asd_rating_only, r)
        }

        // Pengalaman & atribut
        val exp = p.experienceYears
        row.tvExperience.isVisible = exp != null
        if (exp != null) row.tvExperience.text = getString(R.string.asd_experience, exp)
        val tags = listOfNotNull(
            p.languages.takeIf { it.isNotEmpty() }?.joinToString(", "),
            p.specialty,
            if (p.simVerified && p.simType != null) getString(R.string.asd_sim, p.simType) else null
        ).joinToString(" • ")
        row.tvTags.isVisible = tags.isNotEmpty()
        row.tvTags.text = tags

        // Jadwal
        when (state) {
            Tab.AVAILABLE -> {
                val next = c.nextBusy
                row.tvSchedule.text =
                    if (next != null) getString(R.string.asd_schedule_free_until, next.minusDays(1).format(LONG_DATE))
                    else getString(R.string.asd_schedule_free)
                row.tvSchedule.setTextColor(color(R.color.status_green_text))
            }
            Tab.BUSY -> {
                val clash = c.conflict
                row.tvSchedule.text =
                    if (clash != null) getString(R.string.asd_conflict, clash.orderCode, clash.until.format(LONG_DATE)) else ""
                row.tvSchedule.setTextColor(color(R.color.error))
            }
            Tab.OFF -> {
                row.tvSchedule.setText(R.string.asd_off_note)
                row.tvSchedule.setTextColor(color(R.color.on_surface_variant))
            }
        }

        // Pilihan
        val selectable = c.available
        row.root.alpha = if (selectable) 1f else 0.75f
        row.rbSelect.isEnabled = selectable
        row.rbSelect.isChecked = selectable && selectedId == p.id
        row.root.setOnClickListener {
            if (!selectable || busy) return@setOnClickListener
            selectedId = p.id
            refreshSelection()
            updateBottom()
        }
        return row
    }

    private fun refreshSelection() {
        rows.forEach { (id, row) -> row.rbSelect.isChecked = row.rbSelect.isEnabled && id == selectedId }
    }

    private fun updateBottom() {
        if (_binding == null) return
        val chosen = candidates.firstOrNull { it.profile.id == selectedId && it.available }
        binding.tvSelected.text = chosen?.profile?.name ?: getString(R.string.asd_selected_none)
        binding.btnConfirm.isEnabled = chosen != null && !busy
    }

    // ---------- Simpan ----------

    private fun confirm() {
        val chosen = candidates.firstOrNull { it.profile.id == selectedId && it.available } ?: return
        val d = detail ?: return
        if (busy) return
        busy = true
        binding.btnConfirm.isEnabled = false
        binding.btnConfirm.setText(R.string.asd_sending)
        val wantWhatsApp = binding.cbWhatsApp.isChecked
        val appContext = requireContext().applicationContext

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val p = chosen.profile
                AdminRepository.assignDriver(
                    d.booking.bookingId,
                    DriverOption(p.id, p.name, p.rating, p.tripsCompleted, p.specialty)
                )
                val phone = if (wantWhatsApp) runCatching { AdminRepository.driverPhone(p.id) }.getOrNull() else null

                toast(appContext, getString(R.string.ad_done_assign))
                if (wantWhatsApp) {
                    if (phone == null) {
                        toast(appContext, getString(R.string.asd_wa_no_phone))
                    } else {
                        val period = getString(
                            R.string.ao_dates, d.booking.pickupDate.format(LONG_DATE), d.booking.returnDate.format(LONG_DATE)
                        )
                        val text = getString(R.string.asd_wa_text, p.name, code, d.booking.carName, period)
                        if (!appContext.openWhatsApp(phone, text)) toast(appContext, getString(R.string.ad_wa_error))
                    }
                }
                findNavController().popBackStack()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                busy = false
                if (_binding != null) {
                    binding.btnConfirm.setText(R.string.asd_confirm)
                    updateBottom()
                }
                toast(appContext, friendlyError(e))
            }
        }
    }

    private fun toast(context: Context, text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroyView() {
        chips.clear()
        rows.clear()
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        val ID: Locale = Locale("id", "ID")
        val LONG_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", ID)
    }
}

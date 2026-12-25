package com.rodalaju.rental.ui.admin

import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AdminDriver
import com.rodalaju.rental.data.AppData
import com.rodalaju.rental.data.DriverAdminRepository
import com.rodalaju.rental.data.DriverAssignment
import com.rodalaju.rental.data.OrderStatus
import com.rodalaju.rental.data.PricingPolicy
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.databinding.FragmentAdminDriversBinding
import com.rodalaju.rental.databinding.ItemAdminDriverBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Kelola Driver (admin). Daftar mitra dibaca dari Firestore (drivers + bookings berjalan); status
 * "Sedang Bertugas" dihitung dari pesanan ongoing / penalty_due yang memakai driver itu, "Izin/Cuti" dari
 * drivers/{id}.status. Tambah / edit lewat [DriverFormSheet]; jadwal & riwayat dari bookings.driverId.
 */
class AdminDriversFragment : Fragment() {

    private enum class Filter(@StringRes val label: Int) {
        ALL(R.string.dr_chip_all),
        READY(R.string.dr_chip_ready),
        TRIP(R.string.dr_chip_trip),
        LEAVE(R.string.dr_chip_leave)
    }

    private class StatusStyle(@StringRes val label: Int, @ColorRes val bg: Int, @ColorRes val fg: Int, @ColorRes val dot: Int)

    private var _binding: FragmentAdminDriversBinding? = null
    private val binding get() = _binding!!

    private var drivers: List<AdminDriver> = emptyList()
    private var filter = Filter.ALL
    private var query = ""
    private val chips = LinkedHashMap<Filter, TextView>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentAdminDriversBinding.inflate(inflater, container, false)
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
            btnRefresh.setOnClickListener { load(spinner = false) }
            btnRetry.setOnClickListener { load(spinner = true) }
            btnAdd.setOnClickListener { openForm(null) }
            btnClear.setOnClickListener { etSearch.setText("") }
            btnReset.setOnClickListener {
                etSearch.setText("")
                filter = Filter.ALL
                render()
            }
            etSearch.doAfterTextChanged {
                query = it?.toString().orEmpty().trim().lowercase()
                btnClear.isVisible = query.isNotEmpty()
                render()
            }
        }
        buildChips()
        childFragmentManager.setFragmentResultListener(DriverFormSheet.REQUEST_KEY, viewLifecycleOwner) { _, _ ->
            load(spinner = false)
        }
        load(spinner = true)
    }

    // ---------- Muat ----------

    private fun load(spinner: Boolean) {
        if (spinner) {
            binding.errorBox.isVisible = false
            binding.progress.isVisible = true
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (com.rodalaju.rental.data.CarRepository.cars.isEmpty()) AppData.preload()
                drivers = DriverAdminRepository.load()
                binding.progress.isVisible = false
                binding.errorBox.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                render()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.progress.isVisible = false
                if (drivers.isEmpty()) {
                    binding.scroll.visibility = View.INVISIBLE
                    binding.errorBox.isVisible = true
                } else {
                    toast(friendlyError(e))
                }
            }
        }
    }

    // ---------- Tampilan ----------

    private fun statusOf(d: AdminDriver): Filter = when {
        d.onTrip -> Filter.TRIP
        d.onLeave -> Filter.LEAVE
        else -> Filter.READY
    }

    private fun matches(d: AdminDriver): Boolean {
        if (query.isEmpty()) return true
        val cur = d.current ?: d.next
        return listOfNotNull(
            d.profile.name, d.profile.nickname, d.profile.city, d.profile.specialty,
            cur?.code, cur?.carName, cur?.plate
        ).any { it.lowercase().contains(query) }
    }

    private fun render() {
        if (_binding == null) return
        renderChips()
        renderStats()
        val list = drivers.filter { (filter == Filter.ALL || statusOf(it) == filter) && matches(it) }
        binding.listContainer.removeAllViews()
        list.forEach { binding.listContainer.addView(bindCard(it).root) }
        binding.tvCount.text = getString(R.string.dr_list_count, list.size, drivers.size)
        binding.emptyBox.isVisible = list.isEmpty()
        binding.tvEmptySub.setText(if (drivers.isEmpty()) R.string.dr_none_yet else R.string.dr_empty_sub)
        binding.btnReset.isVisible = drivers.isNotEmpty()
    }

    private fun buildChips() {
        Filter.values().forEach { key ->
            val chip = layoutInflater.inflate(R.layout.item_quick_chip, binding.chipRow, false) as TextView
            chip.setOnClickListener {
                filter = key
                render()
            }
            binding.chipRow.addView(chip)
            chips[key] = chip
        }
    }

    private fun renderChips() {
        chips.forEach { (key, view) ->
            val count = if (key == Filter.ALL) drivers.size else drivers.count { statusOf(it) == key }
            view.text = getString(key.label, count)
            val selected = key == filter
            view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected_amber else R.drawable.bg_chip_unselected)
            view.setTextColor(color(if (selected) R.color.on_secondary_container else R.color.on_surface_variant))
        }
    }

    private fun renderStats() {
        val rated = drivers.mapNotNull { it.profile.rating }
        with(binding) {
            tvStatTotal.text = getString(R.string.dr_stat_total_value, drivers.size)
            tvStatActive.text = getString(R.string.dr_stat_active_value, drivers.count { it.onTrip })
            tvStatRating.text = if (rated.isEmpty()) getString(R.string.dr_stat_rating_none)
            else String.format(ID, "%.2f", rated.average())
            val pct = if (drivers.isEmpty()) 0 else Math.round(drivers.count { it.simValid } * 100f / drivers.size)
            tvStatSim.text = getString(R.string.dr_stat_sim_value, pct)
        }
    }

    private fun styleOf(f: Filter) = when (f) {
        Filter.TRIP -> StatusStyle(R.string.dr_st_trip, R.color.secondary_fixed, R.color.on_secondary_fixed, R.color.secondary)
        Filter.LEAVE -> StatusStyle(R.string.dr_st_leave, R.color.surface_container_high, R.color.on_surface_variant, R.color.outline)
        else -> StatusStyle(R.string.dr_st_ready, R.color.tertiary_fixed, R.color.on_tertiary_fixed, R.color.tertiary)
    }

    private fun initialsOf(name: String): String {
        val skip = setOf("pak", "bapak", "bu", "ibu", "mas", "bang")
        val words = name.trim().split(" ").filter { it.isNotEmpty() && it.lowercase() !in skip }
        return words.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
    }

    private fun bindCard(d: AdminDriver): ItemAdminDriverBinding {
        val b = ItemAdminDriverBinding.inflate(layoutInflater, binding.listContainer, false)
        val p = d.profile
        val st = statusOf(d)
        val style = styleOf(st)

        // Identitas
        val photo = p.photo?.let {
            runCatching { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inSampleSize = 2 }) }.getOrNull()
        }
        if (photo != null) {
            b.imgAvatar.setImageBitmap(photo)
            b.imgAvatar.isVisible = true
            b.tvInitials.isVisible = false
        } else {
            b.imgAvatar.isVisible = false
            b.tvInitials.isVisible = true
            b.tvInitials.text = initialsOf(p.name)
        }
        b.avatarDot.backgroundTintList = ColorStateList.valueOf(color(style.dot))
        b.tvName.text = p.name
        b.tvAge.isVisible = p.age != null
        p.age?.let { b.tvAge.text = getString(R.string.dr_age, it) }
        b.statusPill.backgroundTintList = ColorStateList.valueOf(color(style.bg))
        b.statusDot.backgroundTintList = ColorStateList.valueOf(color(style.dot))
        b.statusText.setText(style.label)
        b.statusText.setTextColor(color(style.fg))

        val cur = d.current
        val next = d.next
        when {
            cur != null -> {
                b.tvCurrent.text = getString(
                    R.string.dr_current_line, cur.code,
                    cur.carName + (cur.plate?.let { " ($it)" } ?: "")
                )
                b.tvCurrent.setTextColor(color(R.color.primary))
            }
            st == Filter.LEAVE -> {
                b.tvCurrent.setText(R.string.dr_leave_line)
                b.tvCurrent.setTextColor(color(R.color.on_surface_variant))
            }
            else -> {
                b.tvCurrent.text = if (next != null) {
                    getString(R.string.dr_next_line, next.carName, next.pickup.format(SHORT))
                } else getString(R.string.dr_standby)
                b.tvCurrent.setTextColor(color(if (next != null) R.color.on_surface_variant else R.color.tertiary))
            }
        }

        // Performa
        b.tvRating.text = p.rating?.let { String.format(ID, "%.2f", it) } ?: getString(R.string.dr_rating_none)
        b.tvTrips.text = p.tripsCompleted?.takeIf { it > 0 }?.let { getString(R.string.dr_trips, it) }
            ?: getString(R.string.dr_trips_unknown)
        if (cur != null) {
            b.icPerf2.setImageResource(R.drawable.ic_schedule)
            b.icPerf2.imageTintList = ColorStateList.valueOf(color(R.color.outline))
            b.tvPerf2.text = getString(R.string.dr_until, cur.dropoff.format(SHORT))
            b.tvPerf2Sub.setText(R.string.dr_until_sub)
        } else {
            b.icPerf2.setImageResource(R.drawable.ic_verified)
            b.icPerf2.imageTintList = ColorStateList.valueOf(color(R.color.tertiary))
            b.tvPerf2.text = p.experienceYears?.let { getString(R.string.dr_years, it) } ?: getString(R.string.dr_years_unknown)
            b.tvPerf2Sub.text = p.specialty.orEmpty()
        }

        // Info
        b.rowPhone.isVisible = d.phone != null
        b.tvPhone.text = d.phone
        b.rowCity.isVisible = p.city != null
        b.tvCity.text = p.city
        val legal = legalText(d)
        b.rowLegal.isVisible = legal != null
        b.tvLegal.text = legal
        b.rowSpec.isVisible = p.specialty != null && cur != null
        b.tvSpec.text = p.specialty

        // Tarif (kebijakan tarif sopir yang dibayar penyewa)
        b.tvRateIn.text = getString(R.string.dr_per_day, PricingPolicy.DRIVER_IN_TOWN_PER_DAY.toRupiah())
        b.tvRateOut.text = getString(R.string.dr_per_day, PricingPolicy.DRIVER_OUT_TOWN_PER_DAY.toRupiah())

        // Aksi
        b.btnEdit.setOnClickListener { openForm(p.id) }
        b.btnSchedule.setOnClickListener { showHistory(d) }
        when (st) {
            Filter.READY -> {
                b.btnPrimary.isVisible = true
                b.btnPrimary.setText(R.string.dr_assign)
                b.btnPrimary.setIconResource(R.drawable.ic_key)
                b.btnPrimary.setOnClickListener {
                    toast(getString(R.string.dr_assign_hint))
                    findNavController().navigate(R.id.adminOrdersFragment)
                }
            }
            Filter.LEAVE -> {
                b.btnPrimary.isVisible = true
                b.btnPrimary.setText(R.string.dr_activate)
                b.btnPrimary.setIconResource(R.drawable.ic_check_circle)
                b.btnPrimary.setOnClickListener { activate(d) }
            }
            else -> b.btnPrimary.isVisible = false
        }
        return b
    }

    private fun legalText(d: AdminDriver): String? {
        val p = d.profile
        val parts = mutableListOf<String>()
        if (p.simType != null || p.simExpiry != null) {
            val type = p.simType ?: "A"
            val exp = p.simExpiry
            parts += when {
                exp == null -> "SIM $type"
                exp.isBefore(java.time.LocalDate.now()) -> getString(R.string.dr_legal_sim_expired, type)
                else -> getString(R.string.dr_legal_sim, type, exp.year)
            }
        }
        if (p.skckVerified) parts += getString(R.string.dr_legal_skck)
        if (parts.isEmpty()) return null
        val text = parts.joinToString(" • ")
        return if (p.simVerified) text else "$text (${getString(R.string.dr_legal_unverified)})"
    }

    // ---------- Aksi ----------

    private fun openForm(driverId: String?) {
        if (childFragmentManager.findFragmentByTag(DriverFormSheet.TAG) == null) {
            DriverFormSheet.newInstance(driverId).show(childFragmentManager, DriverFormSheet.TAG)
        }
    }

    private fun activate(d: AdminDriver) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                DriverAdminRepository.setStatus(d.profile.id, "active")
                toast(getString(R.string.dr_activated))
                load(spinner = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(friendlyError(e))
            }
        }
    }

    private fun statusLabel(s: OrderStatus): Int = when (s) {
        OrderStatus.CONFIRMED -> R.string.dr_hist_confirmed
        OrderStatus.ONGOING -> R.string.dr_hist_ongoing
        OrderStatus.PENALTY_DUE -> R.string.dr_hist_penalty
        else -> R.string.dr_hist_done
    }

    private fun showHistory(d: AdminDriver) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val list: List<DriverAssignment> = DriverAdminRepository.history(d.profile.id)
                val text = if (list.isEmpty()) getString(R.string.dr_hist_empty)
                else list.joinToString("\n\n") { a ->
                    getString(
                        R.string.dr_hist_line, a.code, a.carName,
                        a.pickup.format(SHORT), a.dropoff.format(SHORT), getString(statusLabel(a.status))
                    )
                }
                if (_binding == null) return@launch
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(getString(R.string.dr_hist_title, d.profile.name))
                    .setMessage(text)
                    .setPositiveButton(R.string.dr_hist_close, null)
                    .show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(friendlyError(e))
            }
        }
    }

    private fun toast(text: String) {
        context?.let { Toast.makeText(it, text, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        chips.clear()
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        val ID: Locale = Locale("id", "ID")
        val SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", ID)
    }
}

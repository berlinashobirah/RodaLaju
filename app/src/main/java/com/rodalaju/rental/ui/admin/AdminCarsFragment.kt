package com.rodalaju.rental.ui.admin

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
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
import com.rodalaju.rental.data.AdminRepository
import com.rodalaju.rental.data.AppData
import com.rodalaju.rental.data.Car
import com.rodalaju.rental.data.CarRental
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.databinding.FragmentAdminCarsBinding
import com.rodalaju.rental.databinding.ItemAdminCarBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.loadCarImage
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Kelola Mobil (admin, code.html). Daftar armada dibaca dari Firestore (koleksi "cars");
 * status "Disewa" dihitung dari pesanan yang sedang berjalan. Tambah / edit / ubah status
 * ditulis ke Firestore dan langsung terbaca di aplikasi penyewa.
 */
class AdminCarsFragment : Fragment() {

    private enum class Fleet(@StringRes val chipLabel: Int) {
        ALL(R.string.ac_chip_all),
        AVAILABLE(R.string.ac_chip_avail),
        RENTED(R.string.ac_chip_rented),
        SERVICE(R.string.ac_chip_service),
        INACTIVE(R.string.ac_chip_inactive)
    }

    private enum class Sort(@StringRes val label: Int) {
        NAME(R.string.ac_sort_name),
        PRICE(R.string.ac_sort_price),
        YEAR(R.string.ac_sort_year),
        CATEGORY(R.string.ac_sort_category)
    }

    private class StatusStyle(
        @StringRes val label: Int,
        @ColorRes val bg: Int,
        @ColorRes val fg: Int,
        @ColorRes val dot: Int
    )

    private var _binding: FragmentAdminCarsBinding? = null
    private val binding get() = _binding!!

    private var rentals: Map<Int, CarRental> = emptyMap()
    private var filter = Fleet.ALL
    private var sort = Sort.NAME
    private var query = ""
    private val chips = LinkedHashMap<Fleet, TextView>()
    private val dateFormat = DateTimeFormatter.ofPattern("d MMM", Locale("id", "ID"))

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAdminCarsBinding.inflate(inflater, container, false)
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
            btnBack.setOnClickListener { findNavController().popBackStack(R.id.adminDashboardFragment, true) }
            btnRefresh.setOnClickListener { load(spinner = false) }
            btnRetry.setOnClickListener { load(spinner = true) }
            btnSort.setOnClickListener { showSortMenu(it) }
            fabAdd.setOnClickListener { openForm(-1) }
            etSearch.doAfterTextChanged {
                query = it?.toString().orEmpty().trim().lowercase()
                render()
            }
        }
        buildChips()
        childFragmentManager.setFragmentResultListener(CarFormSheet.REQUEST_KEY, viewLifecycleOwner) { _, _ ->
            render()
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
            if (!spinner || CarRepository.cars.isEmpty()) AppData.preload()
            rentals = try {
                AdminRepository.loadActiveRentals()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(getString(R.string.ac_rentals_failed))
                emptyMap()
            }
            binding.progress.isVisible = false
            if (CarRepository.cars.isEmpty()) {
                binding.scroll.visibility = View.INVISIBLE
                binding.tvError.setText(R.string.ac_load_failed)
                binding.errorBox.isVisible = true
            } else {
                binding.errorBox.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                render()
            }
        }
    }

    // ---------- Tampilan ----------

    private fun statusOf(car: Car): Fleet = when {
        car.status == "inactive" -> Fleet.INACTIVE
        car.status == "service" -> Fleet.SERVICE
        rentals.containsKey(car.id) -> Fleet.RENTED
        else -> Fleet.AVAILABLE
    }

    private fun matchesQuery(car: Car): Boolean = query.isEmpty() || listOf(
        car.name, car.variant, car.plate, car.color, car.category
    ).any { it.lowercase().contains(query) }

    private fun comparator(): Comparator<Car> = when (sort) {
        Sort.NAME -> compareBy<Car> { it.name.lowercase() }
        Sort.PRICE -> compareBy<Car> { it.pricePerDay }
        Sort.YEAR -> compareByDescending<Car> { it.year }
        Sort.CATEGORY -> compareBy<Car>({ it.category }, { it.name.lowercase() })
    }

    private fun render() {
        if (_binding == null) return
        val all = CarRepository.cars
        renderChips(all)
        val list = all
            .filter { (filter == Fleet.ALL || statusOf(it) == filter) && matchesQuery(it) }
            .sortedWith(comparator())
        binding.listContainer.removeAllViews()
        list.forEach { binding.listContainer.addView(bindCard(it).root) }
        binding.tvEmpty.isVisible = list.isEmpty() && all.isNotEmpty()
    }

    private fun buildChips() {
        Fleet.values().forEach { key ->
            val chip = layoutInflater.inflate(R.layout.item_quick_chip, binding.chipRow, false) as TextView
            chip.setOnClickListener {
                filter = key
                render()
            }
            binding.chipRow.addView(chip)
            chips[key] = chip
        }
    }

    private fun renderChips(all: List<Car>) {
        val ctx = requireContext()
        chips.forEach { (key, view) ->
            val count = if (key == Fleet.ALL) all.size else all.count { statusOf(it) == key }
            view.text = getString(key.chipLabel, count)
            val selected = key == filter
            view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected_amber else R.drawable.bg_chip_unselected)
            view.setTextColor(ctx.color(if (selected) R.color.on_secondary_container else R.color.on_surface_variant))
        }
    }

    private fun styleOf(st: Fleet): StatusStyle = when (st) {
        Fleet.RENTED -> StatusStyle(R.string.ac_st_rented, R.color.primary_container, R.color.on_primary, R.color.secondary_container)
        Fleet.SERVICE -> StatusStyle(R.string.ac_st_service, R.color.secondary_container, R.color.on_secondary_container, R.color.on_secondary_container)
        Fleet.INACTIVE -> StatusStyle(R.string.ac_st_inactive, R.color.surface_container_high, R.color.on_surface_variant, R.color.outline)
        else -> StatusStyle(R.string.ac_st_avail, R.color.white_95, R.color.tertiary, R.color.tertiary)
    }

    private fun bindCard(car: Car): ItemAdminCarBinding {
        val b = ItemAdminCarBinding.inflate(layoutInflater, binding.listContainer, false)
        val st = statusOf(car)
        val style = styleOf(st)

        b.carImage.loadCarImage(car.image)
        b.statusPill.backgroundTintList = ColorStateList.valueOf(color(style.bg))
        b.statusDot.backgroundTintList = ColorStateList.valueOf(color(style.dot))
        b.statusText.setText(style.label)
        b.statusText.setTextColor(color(style.fg))
        b.tvYearFuel.text = "${car.year} \u2022 ${car.fuel}"

        b.tvName.text = if (car.variant.isBlank()) car.name else "${car.name} ${car.variant}"
        b.tvPlate.isVisible = car.plate.isNotBlank()
        b.tvPlate.text = car.plate
        b.tvColor.isVisible = car.color.isNotBlank()
        b.tvColor.text = "\u2022 ${car.color}"
        b.tvPrice.text = car.pricePerDay.toRupiah()

        val rental = rentals[car.id]
        b.rentBox.isVisible = st == Fleet.RENTED && rental != null
        if (rental != null) {
            val days = ChronoUnit.DAYS.between(rental.pickup, rental.dropoff).toInt().coerceAtLeast(1)
            b.tvRenter.text = rental.customer
            b.tvRentDates.text = getString(
                R.string.ac_rent_dates, rental.pickup.format(dateFormat), rental.dropoff.format(dateFormat), days
            )
        }

        b.tvSpecs.text = getString(R.string.ac_specs, car.transmission, car.seats, car.location.ifBlank { "-" })

        b.btnEdit.setOnClickListener { openForm(car.id) }
        b.btnStatus.setOnClickListener { showStatusMenu(it, car, st) }
        return b
    }

    // ---------- Aksi ----------

    private fun openForm(carId: Int) {
        if (childFragmentManager.findFragmentByTag(CarFormSheet.TAG) == null) {
            CarFormSheet.newInstance(carId).show(childFragmentManager, CarFormSheet.TAG)
        }
    }

    private fun showSortMenu(anchor: View) {
        PopupMenu(requireContext(), anchor).apply {
            Sort.values().forEach { menu.add(0, it.ordinal, it.ordinal, it.label) }
            setOnMenuItemClickListener { item ->
                sort = Sort.values()[item.itemId]
                render()
                true
            }
            show()
        }
    }

    private fun showStatusMenu(anchor: View, car: Car, st: Fleet) {
        PopupMenu(requireContext(), anchor).apply {
            if (car.status != "active") menu.add(0, 0, 0, R.string.ac_set_active)
            if (car.status != "service") menu.add(0, 1, 1, R.string.ac_set_service)
            if (car.status != "inactive") menu.add(0, 2, 2, R.string.ac_set_inactive)
            setOnMenuItemClickListener { item ->
                val target = listOf("active", "service", "inactive")[item.itemId]
                if (st == Fleet.RENTED && target != "active") {
                    MaterialAlertDialogBuilder(requireContext())
                        .setMessage(R.string.ac_confirm_rented)
                        .setNegativeButton(R.string.ac_cancel, null)
                        .setPositiveButton(R.string.ac_yes) { _, _ -> applyStatus(car, target) }
                        .show()
                } else {
                    applyStatus(car, target)
                }
                true
            }
            show()
        }
    }

    private fun applyStatus(car: Car, target: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val done = withTimeoutOrNull(15_000L) { CarRepository.setStatus(car.id, target); true }
                if (done == true) {
                    toast(getString(R.string.ac_status_saved))
                    render()
                } else {
                    toast(getString(R.string.ac_save_timeout))
                }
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
}

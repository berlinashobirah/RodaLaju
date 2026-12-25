package com.rodalaju.rental.ui.carlist

import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.FilterState
import com.rodalaju.rental.data.QuickFilter
import com.rodalaju.rental.data.SortOption
import com.rodalaju.rental.data.UserLocation
import com.rodalaju.rental.databinding.FragmentCarListBinding
import com.rodalaju.rental.databinding.ItemQuickChipBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.home.LocationPickerSheet

/** Tab "Mobil": pilih lokasi, pencarian, chip cepat, urutkan, filter lanjutan. */
class CarListFragment : Fragment() {

    private var _binding: FragmentCarListBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: CarListAdapter
    private lateinit var footer: CarListFooterAdapter
    private val chips = mutableListOf<Pair<QuickFilter, TextView>>()

    private var query = ""
    private var quick = QuickFilter.ALL
    private var sort = SortOption.POPULAR
    private var filter = FilterState()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCarListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        adapter = CarListAdapter { car ->
            findNavController().navigate(R.id.action_car_list_to_car_detail, bundleOf("carId" to car.id))
        }
        footer = CarListFooterAdapter { soon() }
        with(binding.rvCars) {
            layoutManager = LinearLayoutManager(requireContext())
            setHasFixedSize(true)
            setItemViewCacheSize(6)
            this.adapter = ConcatAdapter(this@CarListFragment.adapter, footer)
        }

        setupChips()
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                refresh()
            }
        })

        binding.btnSort.setOnClickListener { showSortMenu(it) }
        binding.btnFilter.setOnClickListener {
            FilterBottomSheet.newInstance(filter).show(childFragmentManager, FilterBottomSheet.TAG)
        }
        childFragmentManager.setFragmentResultListener(
            FilterBottomSheet.REQUEST_KEY, viewLifecycleOwner
        ) { _, bundle ->
            filter = FilterBottomSheet.readState(bundle)
            refresh()
        }

        binding.btnNotification.setOnClickListener {
            findNavController().navigate(R.id.action_global_notifications)
        }

        binding.btnLocation.setOnClickListener {
            if (childFragmentManager.findFragmentByTag(LocationPickerSheet.TAG) == null) {
                LocationPickerSheet().show(childFragmentManager, LocationPickerSheet.TAG)
            }
        }
        childFragmentManager.setFragmentResultListener(
            LocationPickerSheet.REQUEST_KEY, viewLifecycleOwner
        ) { _, _ -> refresh() }

        refresh()
    }

    override fun onResume() {
        super.onResume()
        // Lokasi bisa diganti dari Beranda
        refresh()
    }

    private fun setupChips() {
        chips.clear()
        binding.chipContainer.removeAllViews()
        val defs = listOf(
            QuickFilter.ALL to R.string.chip_all,
            QuickFilter.AVAILABLE to R.string.chip_available,
            QuickFilter.SUV to R.string.chip_suv,
            QuickFilter.MPV to R.string.chip_mpv,
            QuickFilter.MATIC to R.string.chip_auto,
            QuickFilter.MANUAL to R.string.chip_manual
        )
        defs.forEach { (key, label) ->
            val chip = ItemQuickChipBinding.inflate(layoutInflater, binding.chipContainer, false)
            chip.root.tag = label
            chip.root.setOnClickListener {
                quick = key
                refresh()
            }
            binding.chipContainer.addView(chip.root)
            chips += key to chip.root
        }
    }

    private fun renderChips() {
        val ctx = requireContext()
        chips.forEach { (key, view) ->
            @StringRes val label = view.tag as Int
            view.text = if (label == R.string.chip_auto || label == R.string.chip_manual) {
                getString(label)
            } else {
                getString(label, CarRepository.quickCount(key))
            }
            val selected = key == quick
            view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected_amber else R.drawable.bg_chip_unselected)
            view.setTextColor(ctx.color(if (selected) R.color.on_secondary_container else R.color.on_surface_variant))
        }
    }

    private fun showSortMenu(anchor: View) {
        PopupMenu(requireContext(), anchor).apply {
            menu.add(0, SortOption.POPULAR.ordinal, 0, R.string.sort_popular)
            menu.add(0, SortOption.PRICE.ordinal, 1, R.string.sort_price)
            menu.add(0, SortOption.RATING.ordinal, 2, R.string.sort_rating)
            menu.add(0, SortOption.YEAR.ordinal, 3, R.string.sort_year)
            setOnMenuItemClickListener { item ->
                sort = SortOption.values()[item.itemId]
                binding.tvSort.text = item.title
                refresh()
                true
            }
            show()
        }
    }

    private fun refresh() {
        binding.tvRegion.text = UserLocation.city ?: getString(R.string.loc_all)
        renderChips()

        val count = filter.activeCount
        binding.tvFilterBadge.visibility = if (count > 0) View.VISIBLE else View.GONE
        binding.tvFilterBadge.text = count.toString()

        val cars = CarRepository.search(query, quick, filter, sort)
        adapter.submit(cars)
        footer.showEmpty = cars.isEmpty()
    }

    private fun soon() {
        Toast.makeText(requireContext(), R.string.toast_soon, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroyView() {
        chips.clear()
        _binding = null
        super.onDestroyView()
    }
}

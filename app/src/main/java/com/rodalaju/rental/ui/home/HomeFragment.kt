package com.rodalaju.rental.ui.home

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.DrawableRes
import androidx.core.os.bundleOf
import androidx.core.widget.ImageViewCompat
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.UserLocation
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.databinding.FragmentHomeBinding
import com.rodalaju.rental.databinding.ItemCategoryChipBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.main.MainActivity

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: CarAdapter
    private val chips = mutableListOf<Pair<String?, ItemCategoryChipBinding>>()
    private var selectedKey: String? = null

    /** Kategori yang sedang tampil sebagai chip (tanpa "Semua"); dibandingkan ulang tiap daftar mobil berubah. */
    private var shownKeys: List<String> = emptyList()

    /** Kategori yang muncul di Beranda = kategori mobil yang benar-benar ada di kota terpilih. */
    private fun availableCategories(): List<String> =
        CarRepository.cars
            .filter { CarRepository.inSelectedCity(it) && it.category.isNotBlank() }
            .map { it.category }
            .distinct()
            .sortedWith(compareBy({ CATEGORY_ORDER.indexOf(it).let { i -> if (i < 0) CATEGORY_ORDER.size else i } }, { it.lowercase() }))

    @DrawableRes
    private fun iconFor(category: String): Int = when (category.lowercase()) {
        "suv", "hiace" -> R.drawable.ic_directions_bus
        "sedan" -> R.drawable.ic_local_taxi
        "hatchback" -> R.drawable.ic_bolt
        else -> R.drawable.ic_directions_car
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.tvGreeting.text = getString(R.string.home_greeting, UserSession.name)
        binding.tvPromoOld.paintFlags =
            binding.tvPromoOld.paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG

        setupCategoryChips()
        setupCarList()
        setupClicks()
        setupLocation()
        showCars()
    }

    override fun onResume() {
        super.onResume()
        // Lokasi bisa diganti dari tab Mobil
        renderLocation()
        showCars()
    }

    private fun setupLocation() {
        binding.btnLocation.setOnClickListener {
            if (childFragmentManager.findFragmentByTag(LocationPickerSheet.TAG) == null) {
                LocationPickerSheet().show(childFragmentManager, LocationPickerSheet.TAG)
            }
        }
        childFragmentManager.setFragmentResultListener(
            LocationPickerSheet.REQUEST_KEY, viewLifecycleOwner
        ) { _, _ ->
            renderLocation()
            showCars()
        }
        renderLocation()
    }

    private fun renderLocation() {
        binding.tvLocation.text = UserLocation.city ?: getString(R.string.loc_all)
    }

    private fun setupCategoryChips() {
        chips.clear()
        binding.chipContainer.removeAllViews()
        shownKeys = availableCategories()
        if (selectedKey != null && selectedKey !in shownKeys) selectedKey = null
        (listOf<String?>(null) + shownKeys).forEach { key ->
            val chip = ItemCategoryChipBinding.inflate(layoutInflater, binding.chipContainer, false)
            chip.chipLabel.text = key ?: getString(R.string.cat_all)
            chip.chipIcon.setImageResource(if (key == null) R.drawable.ic_grid_view else iconFor(key))
            chip.root.setOnClickListener {
                selectedKey = key
                renderChips()
                showCars()
            }
            binding.chipContainer.addView(chip.root)
            chips += key to chip
        }
        renderChips()
    }

    private fun renderChips() {
        chips.forEach { (key, chip) ->
            val selected = key == selectedKey
            val fg = requireContext().color(
                if (selected) R.color.on_secondary_fixed else R.color.on_surface_variant
            )
            chip.root.setBackgroundResource(
                if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip_unselected
            )
            chip.chipLabel.setTextColor(fg)
            ImageViewCompat.setImageTintList(chip.chipIcon, ColorStateList.valueOf(fg))
        }
    }

    private fun setupCarList() {
        adapter = CarAdapter { car ->
            findNavController().navigate(R.id.action_home_to_car_detail, bundleOf("carId" to car.id))
        }
        binding.rvCars.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCars.adapter = adapter
    }

    private fun showCars() {
        // Mobil/kota berubah -> chip kategori ikut menyesuaikan
        if (availableCategories() != shownKeys) setupCategoryChips()
        val cars = CarRepository.popular(selectedKey)
        adapter.submit(cars)
        binding.tvEmpty.visibility = if (cars.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun setupClicks() {
        binding.btnNotification.setOnClickListener {
            findNavController().navigate(R.id.action_global_notifications)
        }

        // "Lihat Semua" -> tab Mobil
        binding.btnSeeAll.setOnClickListener { (activity as? MainActivity)?.openTab(R.id.nav_cars) }

        // Klaim promo: tombol berubah jadi "Promo Tersimpan"
        binding.btnClaim.setOnClickListener {
            binding.btnClaim.setText(R.string.promo_claimed)
            binding.btnClaim.backgroundTintList =
                ColorStateList.valueOf(requireContext().color(R.color.secondary))
            binding.btnClaim.setTextColor(requireContext().color(R.color.on_secondary))
            binding.btnClaim.isEnabled = false
        }
    }

    private companion object {
        /** Urutan tampil kategori yang umum; kategori lain menyusul urut abjad. */
        val CATEGORY_ORDER = listOf("SUV", "MPV", "Sedan", "Hatchback", "HiAce")
    }

    override fun onDestroyView() {
        chips.clear()
        _binding = null
        super.onDestroyView()
    }
}

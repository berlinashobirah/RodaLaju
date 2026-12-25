package com.rodalaju.rental.ui.favorites

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.Car
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.databinding.FragmentFavoritesBinding
import com.rodalaju.rental.ui.booking.BookingFormFragment
import com.rodalaju.rental.ui.common.guardPenalty
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.main.MainActivity

/**
 * 18. Favorit (code_cac209.html). Daftar mobil yang di-hati (users/{uid}/favorites), grid 2 kolom,
 * filter kategori + urutan. Hati di daftar/detail mobil dan di sini memakai penyimpanan yang sama.
 */
class FavoritesFragment : Fragment(), FavoriteActions {

    private enum class Sort(val label: Int, val compare: Comparator<Car>) {
        CHEAPEST(R.string.fav_sort_cheapest, compareBy { it.pricePerDay }),
        PRICIEST(R.string.fav_sort_priciest, compareByDescending { it.pricePerDay }),
        RATING(R.string.fav_sort_rating, compareByDescending { it.rating })
    }

    private var _binding: FragmentFavoritesBinding? = null
    private val binding get() = _binding!!

    private val adapter = FavoritesAdapter(this)
    private var category: String? = null
    private var sort = Sort.CHEAPEST

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentFavoritesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val layoutManager = GridLayoutManager(requireContext(), 2).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (adapter.isFooter(position)) 2 else 1
            }
        }
        with(binding) {
            btnNotification.setOnClickListener {
                findNavController().navigate(R.id.action_global_notifications)
            }
            rv.layoutManager = layoutManager
            rv.adapter = adapter
            btnSort.setOnClickListener { showSortMenu() }
            btnEmptyAction.setOnClickListener { onExplore() }
        }
    }

    override fun onStart() {
        super.onStart()
        // Hati bisa berubah di layar lain (daftar / detail mobil): selalu baca ulang.
        render()
    }

    // ---------- Tampilan ----------

    private fun favorites(): List<Car> = CarRepository.cars.filter { CarRepository.isFavorite(it.id) }

    private fun render() {
        val all = favorites()
        // Kategori yang sudah tidak ada di favorit -> kembali ke "Semua".
        if (category != null && all.none { it.category == category }) category = null

        with(binding) {
            tvCountPill.text = getString(R.string.fav_count_pill, all.size)
            tvSubtitle.text = getString(R.string.fav_subtitle, all.size)
            tvCountPill.isVisible = all.isNotEmpty()
            tvSubtitle.isVisible = all.isNotEmpty()
            filterBar.isVisible = all.isNotEmpty()
            tvSort.setText(sort.label)
        }
        renderChips(all)

        val shown = all.filter { category == null || it.category == category }.sortedWith(sort.compare)
        val rows = mutableListOf<FavoriteRow>()
        shown.forEach { rows += FavoriteRow.Item(it) }
        if (all.isNotEmpty()) rows += FavoriteRow.Footer
        adapter.submit(rows)
        binding.emptyBox.isVisible = all.isEmpty()
    }

    private fun renderChips(all: List<Car>) {
        val row = binding.chipRow
        row.removeAllViews()
        val categories = all.map { it.category }.distinct().sorted()
        val options = listOf<String?>(null) + categories
        options.forEach { option ->
            val selected = option == category
            val label = option ?: getString(R.string.fav_chip_all, all.size)
            row.addView(TextView(requireContext()).apply {
                text = label
                textSize = 12f
                setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setPadding(dp(14).toInt(), dp(7).toInt(), dp(14).toInt(), dp(7).toInt())
                setBackgroundResource(R.drawable.bg_pill_white)
                backgroundTintList = ColorStateList.valueOf(
                    color(if (selected) R.color.primary_container else R.color.surface_container_high)
                )
                setTextColor(color(if (selected) R.color.on_primary else R.color.on_surface_variant))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8).toInt() }
                setOnClickListener {
                    category = option
                    render()
                }
            })
        }
    }

    private fun showSortMenu() {
        PopupMenu(requireContext(), binding.btnSort).apply {
            Sort.values().forEachIndexed { index, s -> menu.add(0, index, index, s.label) }
            setOnMenuItemClickListener {
                sort = Sort.values()[it.itemId]
                render()
                true
            }
        }.show()
    }

    // ---------- Aksi kartu ----------

    override fun onUnfavorite(car: Car) {
        CarRepository.toggleFavorite(car.id)
        render()
        val bar = Snackbar.make(binding.root, R.string.fav_removed, Snackbar.LENGTH_LONG)
            .setAction(R.string.fav_undo) {
                CarRepository.toggleFavorite(car.id)
                if (_binding != null) render()
            }
        requireActivity().findViewById<View>(R.id.bottomNav)?.takeIf { it.isVisible }?.let { bar.setAnchorView(it) }
        bar.show()
    }

    /** Tersedia -> langsung ke form pemesanan; tidak tersedia -> halaman detail. */
    override fun onAction(car: Car) {
        if (car.available) {
            guardPenalty {
                findNavController().navigate(
                    R.id.action_favorites_to_booking_form,
                    bundleOf(BookingFormFragment.ARG_CAR_ID to car.id)
                )
            }
        } else {
            onOpen(car)
        }
    }

    override fun onOpen(car: Car) {
        findNavController().navigate(R.id.action_favorites_to_car_detail, bundleOf("carId" to car.id))
    }

    override fun onExplore() {
        (requireActivity() as MainActivity).openTab(R.id.nav_cars)
    }

    override fun onDestroyView() {
        binding.rv.adapter = null
        _binding = null
        super.onDestroyView()
    }
}

package com.rodalaju.rental.ui.carlist

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.fragment.app.setFragmentResult
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.FilterState
import com.rodalaju.rental.data.SeatGroup
import com.rodalaju.rental.databinding.DialogFilterCarsBinding
import com.rodalaju.rental.ui.common.color

/** Bottom sheet "Filter Pencarian". Hasil dikirim lewat Fragment Result. */
class FilterBottomSheet : BottomSheetDialogFragment() {

    private var _binding: DialogFilterCarsBinding? = null
    private val binding get() = _binding!!

    private var state = FilterState()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogFilterCarsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        state = readState(savedInstanceState ?: requireArguments())

        binding.priceSlider.value = state.maxPrice.toFloat()
        binding.priceSlider.addOnChangeListener { _, value, _ ->
            state = state.copy(maxPrice = value.toLong())
            render()
        }

        // Transmisi: ketuk lagi untuk melepas pilihan
        binding.transAuto.setOnClickListener {
            state = state.copy(transmission = if (state.transmission == "Matic") null else "Matic")
            render()
        }
        binding.transManual.setOnClickListener {
            state = state.copy(transmission = if (state.transmission == "Manual") null else "Manual")
            render()
        }

        // Bahan bakar: boleh pilih lebih dari satu
        binding.fuelGasoline.setOnClickListener { toggleFuel("Bensin") }
        binding.fuelDiesel.setOnClickListener { toggleFuel("Diesel") }
        binding.fuelHybrid.setOnClickListener { toggleFuel("Hybrid") }

        binding.seats45.setOnClickListener { toggleSeats(SeatGroup.S45) }
        binding.seats7.setOnClickListener { toggleSeats(SeatGroup.S7) }
        binding.seats8.setOnClickListener { toggleSeats(SeatGroup.S8PLUS) }

        binding.btnReset.setOnClickListener {
            state = FilterState()
            binding.priceSlider.value = FilterState.MAX_PRICE.toFloat()
            render()
        }
        binding.btnApply.setOnClickListener {
            setFragmentResult(REQUEST_KEY, writeState(state))
            dismiss()
        }
        render()
    }

    private fun toggleFuel(fuel: String) {
        state = state.copy(fuels = if (fuel in state.fuels) state.fuels - fuel else state.fuels + fuel)
        render()
    }

    private fun toggleSeats(group: SeatGroup) {
        state = state.copy(seats = if (state.seats == group) null else group)
        render()
    }

    private fun render() {
        binding.tvPriceDisplay.text = getString(
            R.string.filter_price_range,
            if (state.maxPrice >= FilterState.MAX_PRICE) {
                getString(R.string.filter_price_max).removePrefix("Rp 300.000 - ")
            } else {
                "Rp %,d".format(java.util.Locale("id", "ID"), state.maxPrice)
            }
        )
        choose(binding.transAuto, state.transmission == "Matic")
        choose(binding.transManual, state.transmission == "Manual")
        choose(binding.fuelGasoline, "Bensin" in state.fuels)
        choose(binding.fuelDiesel, "Diesel" in state.fuels)
        choose(binding.fuelHybrid, "Hybrid" in state.fuels)
        choose(binding.seats45, state.seats == SeatGroup.S45)
        choose(binding.seats7, state.seats == SeatGroup.S7)
        choose(binding.seats8, state.seats == SeatGroup.S8PLUS)

        binding.btnApply.text = getString(R.string.filter_apply, CarRepository.countFor(state))
    }

    private fun choose(view: TextView, selected: Boolean) {
        val ctx = requireContext()
        ViewCompat.setBackgroundTintList(
            view,
            ColorStateList.valueOf(ctx.color(if (selected) R.color.primary_container else R.color.surface_container_low))
        )
        view.setTextColor(ctx.color(if (selected) R.color.on_primary else R.color.on_surface_variant))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putAll(writeState(state))
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val TAG = "FilterBottomSheet"
        const val REQUEST_KEY = "car_filter_request"

        private const val K_PRICE = "price"
        private const val K_TRANS = "trans"
        private const val K_FUELS = "fuels"
        private const val K_SEATS = "seats"

        fun newInstance(state: FilterState) = FilterBottomSheet().apply {
            arguments = writeState(state)
        }

        fun writeState(s: FilterState): Bundle = bundleOf(
            K_PRICE to s.maxPrice,
            K_TRANS to s.transmission,
            K_FUELS to s.fuels.toTypedArray(),
            K_SEATS to s.seats?.name
        )

        fun readState(b: Bundle): FilterState = FilterState(
            maxPrice = b.getLong(K_PRICE, FilterState.MAX_PRICE),
            transmission = b.getString(K_TRANS),
            fuels = b.getStringArray(K_FUELS)?.toSet() ?: emptySet(),
            seats = b.getString(K_SEATS)?.let { SeatGroup.valueOf(it) }
        )
    }
}

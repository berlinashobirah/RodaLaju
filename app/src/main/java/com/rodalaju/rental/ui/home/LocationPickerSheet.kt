package com.rodalaju.rental.ui.home

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import androidx.fragment.app.setFragmentResult
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.LocationCatalog
import com.rodalaju.rental.data.UserLocation
import com.rodalaju.rental.databinding.DialogLocationPickerBinding
import com.rodalaju.rental.databinding.ItemLocationOptionBinding
import com.rodalaju.rental.ui.common.DeviceLocation
import com.rodalaju.rental.ui.common.color
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Bottom sheet "Pilih Lokasi": pilih kota layanan secara manual atau deteksi otomatis dari GPS HP.
 * Pilihan disimpan di [UserLocation]; layar pemanggil diberi tahu lewat Fragment Result [REQUEST_KEY].
 */
class LocationPickerSheet : BottomSheetDialogFragment() {

    private var _binding: DialogLocationPickerBinding? = null
    private val binding get() = _binding!!

    /** Jarak maksimal (km) dari area layanan untuk dianggap "di sekitar". */
    private val nearbyKm = 50.0

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.any { it }) detect() else showStatus(getString(R.string.loc_denied), error = true)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogLocationPickerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.btnClose.setOnClickListener { dismiss() }
        binding.btnDetect.setOnClickListener { onDetectClick() }
        buildOptions()
    }

    private fun buildOptions() {
        val container = binding.optionContainer
        container.removeAllViews()
        val selected = UserLocation.city
        (listOf<String?>(null) + LocationCatalog.cities).forEach { city ->
            val row = ItemLocationOptionBinding.inflate(layoutInflater, container, false)
            row.tvCity.text = city ?: getString(R.string.loc_all)
            row.tvCount.text = getString(R.string.loc_car_count, CarRepository.countInCity(city))
            row.ivIcon.setImageResource(if (city == null) R.drawable.ic_grid_view else R.drawable.ic_location_on)

            val isSelected = city == selected
            row.ivCheck.isVisible = isSelected
            if (isSelected) {
                row.root.setBackgroundResource(R.drawable.bg_round_12)
                row.root.backgroundTintList = ColorStateList.valueOf(requireContext().color(R.color.secondary_fixed))
                ImageViewCompat.setImageTintList(
                    row.ivIcon, ColorStateList.valueOf(requireContext().color(R.color.on_secondary_fixed))
                )
                row.tvCity.setTextColor(requireContext().color(R.color.on_secondary_fixed))
            }
            row.root.setOnClickListener {
                UserLocation.choose(city)
                sendResultAndClose()
            }
            container.addView(row.root)
        }
    }

    private fun onDetectClick() {
        val ctx = requireContext()
        when {
            !DeviceLocation.hasPermission(ctx) -> permissionLauncher.launch(DeviceLocation.PERMISSIONS)
            else -> detect()
        }
    }

    private fun detect() {
        val ctx = requireContext()
        if (!DeviceLocation.isEnabled(ctx)) {
            showStatus(getString(R.string.loc_off), error = true)
            runCatching { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            return
        }
        setLoading(true)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val loc = DeviceLocation.current(ctx)
                if (_binding == null) return@launch
                setLoading(false)
                if (loc == null) {
                    showStatus(getString(R.string.loc_failed), error = true)
                    return@launch
                }
                val (area, km) = LocationCatalog.nearest(loc.latitude, loc.longitude)
                UserLocation.setDetected(loc.latitude, loc.longitude, area.city)
                val message = if (km <= nearbyKm) {
                    getString(R.string.loc_detected, area.city)
                } else {
                    getString(R.string.loc_far, area.city, km.roundToInt())
                }
                Toast.makeText(ctx.applicationContext, message, Toast.LENGTH_LONG).show()
                sendResultAndClose()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_binding == null) return@launch
                setLoading(false)
                showStatus(getString(R.string.loc_failed), error = true)
            }
        }
    }

    private fun setLoading(loading: Boolean) {
        binding.progressDetect.isVisible = loading
        binding.ivDetect.isVisible = !loading
        binding.btnDetect.isEnabled = !loading
        if (loading) showStatus(getString(R.string.loc_detecting), error = false)
    }

    private fun showStatus(text: String, error: Boolean) {
        binding.tvDetectStatus.text = text
        binding.tvDetectStatus.setTextColor(
            requireContext().color(if (error) R.color.error else R.color.on_surface_variant)
        )
    }

    private fun sendResultAndClose() {
        setFragmentResult(REQUEST_KEY, bundleOf())
        dismiss()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val TAG = "LocationPickerSheet"
        const val REQUEST_KEY = "location_picker"
    }
}

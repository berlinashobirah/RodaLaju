package com.rodalaju.rental.ui.admin

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.fragment.app.setFragmentResult
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.CarPhotoRepository
import com.rodalaju.rental.ui.common.ImageCompressor
import android.graphics.BitmapFactory
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.rodalaju.rental.data.LocationCatalog
import com.rodalaju.rental.databinding.DialogCarFormBinding
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.loadCarImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Year

/**
 * Bottom sheet tambah / edit mobil (admin). Data ditulis ke Firestore (koleksi "cars").
 * Foto dipilih dari galeri, dikompres, lalu disimpan di Firestore.
 * Layar pemanggil diberi tahu lewat Fragment Result [REQUEST_KEY].
 */
class CarFormSheet : BottomSheetDialogFragment() {

    private var _binding: DialogCarFormBinding? = null
    private val binding get() = _binding!!

    private val categories = listOf("SUV", "MPV", "Sedan", "Hatchback", "HiAce")
    private val transmissions = listOf("Matic", "Manual")
    private val fuels = listOf("Bensin", "Diesel", "Hybrid")
    private val statusKeys = listOf("active", "service", "inactive")

    private var carId = -1
    private var photos: List<ByteArray> = emptyList()
    private var thumb: ByteArray? = null

    private val picker = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isEmpty() || _binding == null) return@registerForActivityResult
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            binding.btnSave.isEnabled = false
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val full = uris.take(CarPhotoRepository.MAX_PHOTOS).mapNotNull {
                        ImageCompressor.fromUri(context, it, CarPhotoRepository.MAX_PHOTO_BYTES, 1280)
                    }
                    full to ImageCompressor.fromUri(context, uris.first(), CarPhotoRepository.MAX_THUMB_BYTES, 640)
                }.getOrNull()
            }
            binding.btnSave.isEnabled = true
            val small = result?.second
            if (result == null || small == null || result.first.isEmpty()) {
                Toast.makeText(context, R.string.acf_err_read_photo, Toast.LENGTH_LONG).show()
                return@launch
            }
            photos = result.first
            thumb = small
            binding.ivPhoto.setImageBitmap(BitmapFactory.decodeByteArray(small, 0, small.size))
            binding.btnPickPhotos.text = getString(R.string.acf_photos_count, photos.size)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogCarFormBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            state = BottomSheetBehavior.STATE_EXPANDED
            skipCollapsed = true
        }
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        carId = arguments?.getInt(ARG_CAR_ID, -1) ?: -1
        val car = CarRepository.byId(carId)

        with(binding) {
            tvTitle.setText(if (car == null) R.string.acf_title_new else R.string.acf_title_edit)
            btnClose.setOnClickListener { dismiss() }

            car?.let { ivPhoto.loadCarImage(it.image) }
            btnPickPhotos.setOnClickListener { picker.launch("image/*") }
            setup(spCategory, categories, car?.category)
            setup(spTransmission, transmissions, car?.transmission)
            setup(spFuel, fuels, car?.fuel)
            setup(spLocation, LocationCatalog.areas.map { it.label }, car?.location)
            setup(
                spStatus,
                listOf(R.string.ac_st_avail, R.string.ac_st_service, R.string.ac_st_inactive).map { getString(it) },
                null
            )
            spStatus.setSelection(statusKeys.indexOf(car?.status ?: "active").coerceAtLeast(0))

            if (car != null) {
                etName.setText(car.name)
                etVariant.setText(car.variant)
                etPlate.setText(car.plate)
                etColor.setText(car.color)
                etYear.setText(car.year.toString())
                etSeats.setText(car.seats.toString())
                etPrice.setText(car.pricePerDay.toString())
            } else {
                etYear.setText(Year.now().value.toString())
                etSeats.setText("7")
            }
            btnSave.setOnClickListener { save() }
        }
    }

    /** Isi spinner; nilai [selected] yang belum ada di daftar ditambahkan di awal agar tidak hilang. */
    private fun setup(sp: Spinner, items: List<String>, selected: String?) {
        val list = if (!selected.isNullOrBlank() && selected !in items) listOf(selected) + items else items
        sp.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, list)
        sp.setSelection(list.indexOf(selected).coerceAtLeast(0))
    }

    private fun save() {
        with(binding) {
            val name = etName.text.toString().trim()
            val year = etYear.text.toString().toIntOrNull()
            val seats = etSeats.text.toString().toIntOrNull()
            val price = etPrice.text.toString().toLongOrNull()
            var ok = true
            if (name.isEmpty()) { etName.error = getString(R.string.acf_err_name); ok = false }
            if (year == null || year !in 1990..2100) { etYear.error = getString(R.string.acf_err_year); ok = false }
            if (seats == null || seats <= 0) { etSeats.error = getString(R.string.acf_err_seats); ok = false }
            if (price == null || price <= 0) { etPrice.error = getString(R.string.acf_err_price); ok = false }
            if (carId <= 0 && thumb == null) {
                Toast.makeText(requireContext(), R.string.acf_err_photo, Toast.LENGTH_SHORT).show()
                ok = false
            }
            if (!ok) return

            val form = CarRepository.CarForm(
                id = carId.takeIf { it > 0 },
                name = name,
                variant = etVariant.text.toString().trim(),
                plate = etPlate.text.toString().trim().uppercase(),
                color = etColor.text.toString().trim(),
                year = year!!,
                category = spCategory.selectedItem as String,
                transmission = spTransmission.selectedItem as String,
                seats = seats!!,
                fuel = spFuel.selectedItem as String,
                pricePerDay = price!!,
                status = statusKeys[spStatus.selectedItemPosition],
                location = spLocation.selectedItem as String
            )

            btnSave.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val saved = withTimeoutOrNull(60_000L) { CarRepository.saveCar(form, photos, thumb); true }
                    if (saved == true) {
                        Toast.makeText(requireContext(), R.string.ac_saved, Toast.LENGTH_SHORT).show()
                        setFragmentResult(REQUEST_KEY, bundleOf())
                        dismiss()
                    } else {
                        btnSave.isEnabled = true
                        Toast.makeText(requireContext(), R.string.ac_save_timeout, Toast.LENGTH_LONG).show()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    btnSave.isEnabled = true
                    Toast.makeText(requireContext(), friendlyError(e), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val TAG = "CarFormSheet"
        const val REQUEST_KEY = "car_form_result"
        private const val ARG_CAR_ID = "carId"

        /** [carId] <= 0 berarti mobil baru. */
        fun newInstance(carId: Int = -1) = CarFormSheet().apply {
            arguments = bundleOf(ARG_CAR_ID to carId)
        }
    }
}

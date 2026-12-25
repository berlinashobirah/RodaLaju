package com.rodalaju.rental.ui.booking

import androidx.navigation.fragment.findNavController
import android.view.ViewGroup
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.datepicker.CalendarConstraints
import com.google.android.material.datepicker.CompositeDateValidator
import com.google.android.material.datepicker.DateValidatorPointBackward
import com.google.android.material.datepicker.DateValidatorPointForward
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import com.rodalaju.rental.R
import com.rodalaju.rental.data.BookingDraft
import com.rodalaju.rental.data.BookingSession
import com.rodalaju.rental.data.CarCalendar
import com.rodalaju.rental.data.CarDetails
import com.rodalaju.rental.data.DeliveryPricing
import com.rodalaju.rental.data.DistanceChecker
import com.rodalaju.rental.data.DistanceResult
import com.rodalaju.rental.data.GeoPoint
import com.rodalaju.rental.data.ShowroomCatalog
import com.rodalaju.rental.data.RentalRules
import com.rodalaju.rental.data.SimRepository
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.data.Voucher
import com.rodalaju.rental.databinding.FragmentBookingFormBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.fillCostRows
import com.rodalaju.rental.ui.common.guardPenalty
import com.rodalaju.rental.ui.common.toNegativeRupiah
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.rodalaju.rental.ui.common.loadCarImage

/** Form Pemesanan: jadwal, tipe layanan, lokasi, voucher, dan rincian biaya (dihitung langsung). */
class BookingFormFragment : Fragment() {

    private var _binding: FragmentBookingFormBinding? = null
    private val binding get() = _binding!!
    private lateinit var draft: BookingDraft

    /** Sedang menghitung jarak pengantaran. */
    private var checking = false

    /** Pesan galat cek jarak yang sedang tampil (@StringRes), null bila tidak ada. */
    private var distanceError: Int? = null

    private var booked: List<CarCalendar.Slot> = emptyList()

    private val dateFormat = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", Locale("id", "ID"))

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentBookingFormBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val carId = requireArguments().getInt(ARG_CAR_ID, -1)
        val existing = BookingSession.draft
        draft = if (existing != null && existing.carId == carId) existing else BookingSession.start(carId)
        val car = draft.car
        val info = CarDetails.of(carId)

        with(binding) {
            btnBack.setOnClickListener { findNavController().navigateUp() }

            summaryImage.loadCarImage(car.image)
            tvSummaryChip.text = info?.chipLabel ?: car.badgeLabel
            tvSummaryRating.text = "${car.rating} (${car.reviews})"
            tvSummaryName.text = car.name
            tvSummaryMeta.text = getString(R.string.form_summary_meta, car.seats, car.transmission)
            tvSummaryPrice.text = car.pricePerDay.toRupiah()

            btnPickupChange.setOnClickListener { pickDate(pickup = true) }
            tvPickupTime.setOnClickListener { pickTime() }
            btnReturnChange.setOnClickListener { pickDate(pickup = false) }

            locDeliver.text = getString(R.string.loc_deliver, DeliveryPricing.FEE_PER_KM.toRupiah())

            optSelf.setOnClickListener {
                if (RentalRules.selfDriveBlock(draft.returnDate) != null) {
                    Snackbar.make(binding.root, R.string.form_selfdrive_blocked_toast, Snackbar.LENGTH_SHORT).show()
                } else {
                    draft.selfDrive = true
                    render()
                }
            }
            optDriver.setOnClickListener { draft.selfDrive = false; render() }
            locPool.setOnClickListener { draft.deliverToAddress = false; distanceError = null; render() }
            locDeliver.setOnClickListener { draft.deliverToAddress = true; render() }
            optAreaIn.setOnClickListener { draft.outOfTown = false; render() }
            optAreaOut.setOnClickListener { draft.outOfTown = true; render() }

            etVoucher.setText(draft.voucher?.code.orEmpty())
            etAddress.setText(draft.address)
            // Alamat diubah setelah dicek -> hasil jarak lama tidak berlaku lagi.
            etAddress.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val text = s?.toString().orEmpty().trim()
                    if (draft.deliveryKm != null && draft.deliveryCheckedAddress != text) {
                        draft.deliveryKm = null
                        distanceError = null
                        render()
                    }
                }
            })
            btnCheckDistance.setOnClickListener { checkDistance() }
            mapDelivery.onPick = { pickPoint(it) }
            btnApplyVoucher.setOnClickListener { applyVoucher() }

            btnNext.setOnClickListener { next() }
        }
        render()

        // Status SIM bisa berubah (diverifikasi / ditolak admin): segarkan lalu gambar ulang.
        viewLifecycleOwner.lifecycleScope.launch {
            SimRepository.refresh()
            booked = runCatching { CarCalendar.load(draft.carId) }.getOrDefault(emptyList())
            if (_binding != null) render()
        }
    }

    private fun pickDate(pickup: Boolean) {
        // Ambil boleh hari ini (selama masih ada jam tersisa); kembali minimal sehari setelah ambil.
        val today = RentalRules.todayWib()
        val firstPickupDay = if (RentalRules.earliestPickupToday() != null) today else today.plusDays(1)
        val minDate = if (pickup) firstPickupDay else draft.pickupDate.plusDays(1)
        val current = if (pickup) draft.pickupDate else draft.returnDate

        val constraints = CalendarConstraints.Builder().apply {
            setStart(minDate.toUtcMillis())
            if (pickup) {
                setValidator(DateValidatorPointForward.from(minDate.toUtcMillis()))
            } else {
                // Tanggal kembali paling lambat 30 hari setelah tanggal ambil.
                val maxDate = draft.pickupDate.plusDays(RentalRules.MAX_DAYS.toLong())
                setEnd(maxDate.toUtcMillis())
                setValidator(
                    CompositeDateValidator.allOf(
                        listOf(
                            DateValidatorPointForward.from(minDate.toUtcMillis()),
                            DateValidatorPointBackward.before(maxDate.toUtcMillis())
                        )
                    )
                )
            }
        }.build()
        val picker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(if (pickup) R.string.form_pick_pickup else R.string.form_pick_return)
            .setSelection(current.toUtcMillis())
            .setCalendarConstraints(constraints)
            .build()
        picker.addOnPositiveButtonClickListener { millis ->
            val picked = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
            if (pickup) {
                // Hari ini: jam ambil harus lebih dari jam sekarang; bila belum, geser ke jam paling awal.
                if (!RentalRules.isPickupValid(picked, draft.pickupTime)) {
                    val earliest = RentalRules.earliestPickupToday()
                    if (picked == today && earliest != null) {
                        draft.pickupTime = earliest
                        Snackbar.make(
                            binding.root,
                            getString(R.string.form_time_adjusted, RentalRules.timeText(earliest)),
                            Snackbar.LENGTH_LONG
                        ).show()
                    } else {
                        Snackbar.make(binding.root, R.string.form_date_past, Snackbar.LENGTH_SHORT).show()
                        return@addOnPositiveButtonClickListener
                    }
                }
                // jaga durasi saat tanggal ambil digeser
                val keptDays = draft.days
                draft.pickupDate = picked
                if (!draft.returnDate.isAfter(picked)) draft.returnDate = picked.plusDays(keptDays.toLong())
                if (draft.days > RentalRules.MAX_DAYS) {
                    draft.returnDate = picked.plusDays(RentalRules.MAX_DAYS.toLong())
                    Snackbar.make(binding.root, R.string.form_max_days, Snackbar.LENGTH_SHORT).show()
                }
            } else {
                draft.returnDate = picked
            }
            render()
        }
        picker.show(childFragmentManager, "date_picker")
    }

    /** Pilih jam ambil. Jam kembali ikut jam ambil (sewa per 24 jam). */
    private fun pickTime() {
        val current = draft.pickupTime
        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(TimeFormat.CLOCK_24H)
            .setHour(current.hour)
            .setMinute(current.minute)
            .setTitleText(R.string.form_pick_time)
            .build()
        picker.addOnPositiveButtonClickListener {
            val picked = LocalTime.of(picker.hour, picker.minute)
            if (!RentalRules.isPickupValid(draft.pickupDate, picked)) {
                val earliest = RentalRules.earliestPickupToday()
                val message = if (earliest != null) getString(R.string.form_time_past, RentalRules.timeText(earliest))
                else getString(R.string.form_date_past)
                Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
                return@addOnPositiveButtonClickListener
            }
            draft.pickupTime = picked
            render()
        }
        picker.show(childFragmentManager, "time_picker")
    }

    private fun LocalDate.toUtcMillis(): Long =
        atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun applyVoucher() {
        val code = binding.etVoucher.text.toString().trim()
        if (code.isEmpty()) {
            draft.voucher = null
        } else {
            val voucher = Voucher.fromCode(code)
            if (voucher == null) {
                Snackbar.make(binding.root, R.string.form_voucher_invalid, Snackbar.LENGTH_SHORT).show()
                return
            }
            draft.voucher = voucher
        }
        render()
    }

    private fun next() {
        draft.address = binding.etAddress.text.toString().trim()
        if (draft.deliverToAddress && draft.address.isEmpty()) {
            binding.etAddress.error = getString(R.string.form_address_required)
            binding.etAddress.requestFocus()
            return
        }
        if (draft.days > RentalRules.MAX_DAYS) {
            Snackbar.make(binding.root, R.string.form_max_days, Snackbar.LENGTH_SHORT).show()
            return
        }
        // Form bisa terbuka lama: jam ambil hari ini bisa saja sudah lewat.
        if (!RentalRules.isPickupValid(draft.pickupDate, draft.pickupTime)) {
            val earliest = RentalRules.earliestPickupToday()
            val message = if (draft.pickupDate == RentalRules.todayWib() && earliest != null)
                getString(R.string.form_time_past, RentalRules.timeText(earliest))
            else getString(R.string.form_date_past)
            Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
            return
        }
        if (draft.selfDrive && RentalRules.selfDriveBlock(draft.returnDate) != null) {
            Snackbar.make(binding.root, R.string.form_selfdrive_blocked_toast, Snackbar.LENGTH_SHORT).show()
            render()
            return
        }
        // Pengantaran dipungut Rp 20.000/km, jadi jarak wajib dicek dulu.
        if (draft.deliverToAddress && !draft.deliveryChecked(draft.address)) {
            distanceError = R.string.form_distance_need
            render()
            binding.btnCheckDistance.requestFocus()
            return
        }
        CarCalendar.clash(booked, draft.pickupDate, draft.returnDate)?.let {
            Snackbar.make(binding.root, CarCalendar.Taken(it).message.orEmpty(), Snackbar.LENGTH_LONG).show()
            return
        }
        // Pengaman terakhir: denda bisa muncul selagi form terbuka (mis. pengembalian baru dicatat admin).
        binding.btnNext.isEnabled = false
        guardPenalty(
            onBlocked = { _binding?.btnNext?.isEnabled = true },
            onClear = {
                _binding?.btnNext?.isEnabled = true
                findNavController().navigate(R.id.action_booking_form_to_guarantee)
            }
        )
    }

    /** Menggambar ulang semua bagian layar dari data draf. */
    private fun render() {
        with(binding) {
            tvPickupDate.text = draft.pickupDate.format(dateFormat)
            tvReturnDate.text = draft.returnDate.format(dateFormat)
            tvPickupTime.text = getString(R.string.form_time_value, RentalRules.timeText(draft.pickupTime))
            tvReturnTime.text = getString(R.string.form_time_value, RentalRules.timeText(draft.returnTime))
            tvDuration.text = getString(R.string.form_duration, draft.days, draft.days * 24)

            // Tanpa SIM A yang sah, Dengan Sopir otomatis terpilih dan Lepas Kunci dinonaktifkan.
            val block = RentalRules.selfDriveBlock(draft.returnDate)
            if (block != null) draft.selfDrive = false
            optSelf.alpha = if (block != null) 0.45f else 1f
            tvSelfDriveBlocked.isVisible = block != null
            if (block != null) {
                tvSelfDriveBlocked.text = when (block) {
                    RentalRules.SelfDriveBlock.NO_SIM -> getString(R.string.form_selfdrive_blocked_no_sim)
                    RentalRules.SelfDriveBlock.REJECTED -> getString(R.string.form_selfdrive_blocked_rejected)
                    RentalRules.SelfDriveBlock.NOT_VERIFIED -> getString(R.string.form_selfdrive_blocked_unverified)
                    RentalRules.SelfDriveBlock.EXPIRED -> getString(
                        R.string.form_selfdrive_blocked_expired,
                        UserSession.simExpiry?.format(dateFormat).orEmpty()
                    )
                }
            }
            choose(optSelf, radioSelf, radioSelfCheck, draft.selfDrive)
            choose(optDriver, radioDriver, radioDriverCheck, !draft.selfDrive)
            warnSelfDrive.visibility = if (draft.selfDrive) View.VISIBLE else View.GONE

            segment(locPool, !draft.deliverToAddress)
            segment(locDeliver, draft.deliverToAddress)
            addressBox.visibility = if (draft.deliverToAddress) View.VISIBLE else View.GONE
            renderDistance()

            choose(optAreaIn, radioAreaIn, radioAreaInCheck, !draft.outOfTown)
            choose(optAreaOut, radioAreaOut, radioAreaOutCheck, draft.outOfTown)

            val voucher = draft.voucher
            voucherSuccess.visibility = if (voucher != null) View.VISIBLE else View.GONE
            if (voucher != null) {
                tvVoucherOk.text = getString(R.string.form_voucher_ok, voucher.percent)
                tvVoucherAmount.text = draft.discount.toNegativeRupiah()
            }

            tvBooked.isVisible = booked.isNotEmpty()
            tvBooked.text = getString(R.string.cal_booked, booked.joinToString { CarCalendar.label(it) })
            tvBooked.setTextColor(color(
                if (CarCalendar.clash(booked, draft.pickupDate, draft.returnDate) != null) R.color.error
                else R.color.on_surface_variant
            ))

            renderCosts()
            tvTotal.text = draft.total.toRupiah()
            tvBottomTotal.text = draft.total.toRupiah()
        }
    }

    private fun renderCosts() {
        binding.costContainer.fillCostRows(
            draft.breakdown,
            pendingDelivery = DeliveryPricing.PER_KM_PRICING && draft.deliverToAddress && draft.deliveryKm == null
        )
    }

    /** Status cek jarak di bawah kolom alamat: petunjuk, hasil, atau galat. */
    private fun renderDistance() {
        with(binding) {
            btnCheckDistance.visibility = if (DeliveryPricing.PER_KM_PRICING) View.VISIBLE else View.GONE
            tvDistanceResult.visibility = if (DeliveryPricing.PER_KM_PRICING) View.VISIBLE else View.GONE
            btnCheckDistance.isEnabled = !checking
            btnCheckDistance.setText(if (checking) R.string.form_checking else R.string.form_check_distance)

            val km = draft.deliveryKm
            val from = ShowroomCatalog.forCar(draft.car)
            mapDelivery.showRoute(
                GeoPoint(from.lat, from.lng), draft.deliveryDest.takeIf { km != null }, draft.deliveryRoute
            )
            val error = distanceError
            val showroom = ShowroomCatalog.forCar(draft.car)
            when {
                error != null && km == null -> {
                    tvDistanceResult.setText(error)
                    tvDistanceResult.setTextColor(color(R.color.error))
                }
                km != null -> {
                    val approx = if (draft.deliveryApproximate) getString(R.string.form_distance_approx) else ""
                    tvDistanceResult.text = getString(
                        R.string.form_distance_ok,
                        String.format(Locale("id", "ID"), "%.1f", km),
                        showroom.name,
                        DeliveryPricing.billedKm(km),
                        DeliveryPricing.fee(km).toRupiah()
                    ) + approx + getString(R.string.map_minutes, draft.deliveryMinutes ?: 0)
                    tvDistanceResult.setTextColor(color(R.color.secondary))
                }
                else -> {
                    tvDistanceResult.text = getString(
                        R.string.form_distance_hint, DeliveryPricing.FEE_PER_KM.toRupiah(), showroom.name
                    )
                    tvDistanceResult.setTextColor(color(R.color.on_surface_variant))
                }
            }
        }
    }

    /** Hitung jarak showroom (kota mobil) -> alamat, lalu biaya antar = tarif per km x km (dibulatkan ke atas). */
    private fun checkDistance() {
        val address = binding.etAddress.text.toString().trim()
        if (address.isEmpty()) {
            binding.etAddress.error = getString(R.string.form_address_required)
            binding.etAddress.requestFocus()
            return
        }
        if (checking) return
        checking = true
        distanceError = null
        renderDistance()

        viewLifecycleOwner.lifecycleScope.launch {
            val result = runCatching {
                DistanceChecker.check(requireContext().applicationContext, address, ShowroomCatalog.forCar(draft.car))
            }.getOrNull()
            checking = false
            if (_binding == null) return@launch
            // Alamat berubah selagi menghitung -> hasil dibuang.
            if (binding.etAddress.text.toString().trim() != address) {
                render()
                return@launch
            }
            if (result == null) {
                draft.deliveryKm = null
                distanceError = R.string.form_distance_not_found
            } else {
                draft.deliveryKm = result.km
                draft.deliveryCheckedAddress = address
                apply(result)
            }
            render()
        }
    }

    private fun apply(result: DistanceResult) {
        draft.deliveryKm = result.km
        draft.deliveryApproximate = result.approximate
        draft.deliveryDest = result.dest
        draft.deliveryRoute = result.route
        draft.deliveryMinutes = result.minutes
    }

    /** Ketuk peta: alamat terisi otomatis, jarak dan biaya langsung dihitung. */
    private fun pickPoint(point: GeoPoint) {
        if (checking) return
        checking = true
        distanceError = null
        renderDistance()
        viewLifecycleOwner.lifecycleScope.launch {
            val address = DistanceChecker.addressOf(requireContext().applicationContext, point)
            val result = DistanceChecker.checkPoint(point, ShowroomCatalog.forCar(draft.car))
            checking = false
            if (_binding == null) return@launch
            draft.deliveryKm = null
            binding.etAddress.setText(address)
            binding.etAddress.error = null
            draft.address = address.trim()
            draft.deliveryCheckedAddress = address.trim()
            apply(result)
            render()
        }
    }

    /** Kartu pilihan: terpilih = garis navy + radio terisi. */
    private fun choose(card: View, radio: FrameLayout, check: ImageView, selected: Boolean) {
        card.setBackgroundResource(if (selected) R.drawable.bg_option_selected else R.drawable.bg_option_unselected)
        radio.setBackgroundResource(if (selected) R.drawable.bg_circle_navy else R.drawable.bg_radio_off)
        check.visibility = if (selected) View.VISIBLE else View.GONE
    }

    private fun segment(view: TextView, selected: Boolean) {
        view.setBackgroundResource(if (selected) R.drawable.bg_mode_selected else 0)
        view.setTextColor(color(if (selected) R.color.primary else R.color.on_surface_variant))
    }

    companion object {
        /** Nama argumen di nav_graph.xml */
        const val ARG_CAR_ID = "carId"
    }

    override fun onDestroyView() {
        _binding?.mapDelivery?.destroy()
        _binding = null
        super.onDestroyView()
    }
}

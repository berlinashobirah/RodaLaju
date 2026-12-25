package com.rodalaju.rental.ui.booking

import android.content.ActivityNotFoundException
import android.content.Context
import com.rodalaju.rental.data.DistanceChecker
import com.rodalaju.rental.data.DistanceResult
import com.rodalaju.rental.data.GeoPoint
import com.rodalaju.rental.data.Showroom
import com.rodalaju.rental.data.ShowroomCatalog
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.math.ceil
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.FileProvider
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.firestore.ListenerRegistration
import com.rodalaju.rental.R
import com.rodalaju.rental.data.Bank
import com.rodalaju.rental.data.BookingData
import com.rodalaju.rental.data.BookingExtras
import com.rodalaju.rental.data.CancellationPolicy
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.OrderDetail
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.OrderStatus
import com.rodalaju.rental.data.OrderSummary
import com.rodalaju.rental.data.PaymentInfo
import com.rodalaju.rental.data.PaymentState
import com.rodalaju.rental.data.PricingPolicy
import com.rodalaju.rental.data.RentalRules
import com.rodalaju.rental.data.deriveOrderStatus
import com.rodalaju.rental.data.orderCodeFor
import com.rodalaju.rental.databinding.FragmentOrderDetailBinding
import com.rodalaju.rental.databinding.ItemTimelineStepBinding
import com.rodalaju.rental.ui.common.QrCode
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.fillCostRows
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.guardPenalty
import com.rodalaju.rental.ui.common.openWhatsApp
import com.rodalaju.rental.ui.common.showTemporarily
import com.rodalaju.rental.ui.common.toRupiah
import com.rodalaju.rental.ui.orders.OrderUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.rodalaju.rental.ui.common.loadCarImageOrClear

/**
 * 14. Detail Pesanan (code_6369de.html). Semua isi dibaca langsung dari Firestore dan diperbarui
 * otomatis saat admin mengubah status. Bagian yang datanya belum diisi admin disembunyikan.
 */
class OrderDetailFragment : Fragment() {

    private var _binding: FragmentOrderDetailBinding? = null
    private val binding get() = _binding!!

    private var bookingId: String? = null
    private var detail: OrderDetail? = null
    private var payment: PaymentState? = null
    private var penaltyPayment: PaymentState? = null
    private var carPlate: String? = null
    private var carColor: String? = null
    private var extrasRequested = false

    private var bookingReg: ListenerRegistration? = null
    private var paymentReg: ListenerRegistration? = null
    private var penaltyReg: ListenerRegistration? = null

    private var qrText: String? = null
    private var qrBitmap: Bitmap? = null

    private enum class StepState { DONE, ACTIVE, WAIT }
    private data class Step(val title: String, val subtitle: String, val done: Boolean, val otw: Boolean = false)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentOrderDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bookingId = requireArguments().getString(OrderSummary.BOOKING_ID)
        if (bookingId == null) {
            findNavController().popBackStack()
            return
        }
        with(binding) {
            btnBack.setOnClickListener { findNavController().popBackStack() }
            btnRetry.setOnClickListener {
                errorBox.isVisible = false
                progress.isVisible = true
                listen()
            }
            btnShareTicket.setOnClickListener { shareTicket() }
            btnContact.setOnClickListener { contactCs() }
            tvCancel.setOnClickListener { confirmCancel() }
            tvReview.setOnClickListener {
                findNavController().navigate(
                    R.id.action_detail_to_review,
                    bundleOf(OrderSummary.BOOKING_ID to requireArguments().getString(OrderSummary.BOOKING_ID))
                )
            }
            btnInvoice.setOnClickListener {
                findNavController().navigate(
                    R.id.action_detail_to_invoice,
                    bundleOf(OrderSummary.BOOKING_ID to requireArguments().getString(OrderSummary.BOOKING_ID))
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        listen()
    }

    override fun onStop() {
        ticker?.cancel()
        bookingReg?.remove()
        paymentReg?.remove()
        penaltyReg?.remove()
        bookingReg = null
        paymentReg = null
        penaltyReg = null
        super.onStop()
    }

    // ---------- Data langsung dari Firestore ----------

    private fun listen() {
        val id = bookingId ?: return
        bookingReg?.remove()
        paymentReg?.remove()
        penaltyReg?.remove()
        bookingReg = OrderRepository.listenBooking(id) { result -> onBooking(result) }
        penaltyReg = OrderRepository.listenPenaltyPayment(id) { state ->
            if (_binding == null) return@listenPenaltyPayment
            penaltyPayment = state
            render()
        }
        paymentReg = OrderRepository.listenPayment(id) { state ->
            if (_binding == null) return@listenPayment
            payment = state
            render()
        }
    }

    private fun onBooking(result: Result<OrderDetail>) {
        val b = _binding ?: return
        result.onSuccess { d ->
            detail = d
            b.progress.isVisible = false
            b.errorBox.isVisible = false
            b.scroll.visibility = View.VISIBLE
            if (!extrasRequested) {
                extrasRequested = true
                fetchCarExtras(d.booking.carId)
            }
            render()
        }.onFailure { e ->
            if (detail == null) {
                b.progress.isVisible = false
                b.tvError.text = friendlyError(e)
                b.errorBox.isVisible = true
            }
        }
    }

    private fun fetchCarExtras(carId: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            val (plate, colorName) = OrderRepository.carPlateAndColor(carId)
            carPlate = plate
            carColor = colorName
            if (_binding != null) render()
        }
    }

    // ---------- Tampilan ----------

    private fun currentStatus(): OrderStatus {
        val b = detail?.booking ?: return OrderStatus.WAITING_PAYMENT
        return deriveOrderStatus(b.rawStatus, payment, b.createdAtMillis, System.currentTimeMillis())
    }

    private fun render() {
        val d = detail ?: return
        val b = d.booking
        val x = d.extras
        val pay = payment
        val status = currentStatus()
        val code = orderCodeFor(b, pay)

        renderTracking(status, b, x)
        renderBanner(status, code, isEnRoute(status, b, x))
        renderTicket(status, b, code)
        renderTimeline(status, b, x, pay)
        renderVehicle(b, x)
        renderDriver(b, x)
        renderPayment(status, b, pay)
        renderLate(status)
        renderBottomBar(status, b)
    }

    /** Diantar + sopir: setelah serah terima di pool sopir langsung berangkat, sampai tiba di lokasi. */
    private fun isEnRoute(status: OrderStatus, b: BookingData, x: BookingExtras): Boolean =
        b.handoverToDriver && status == OrderStatus.ONGOING &&
            x.deliveryStatus != "arrived" && trip?.fraction != 1.0

    private fun renderBanner(status: OrderStatus, code: String, enRoute: Boolean = false) = with(binding) {
        val st = OrderUi.style(status)
        bannerChip.backgroundTintList = ColorStateList.valueOf(color(st.bg))
        bannerDot.backgroundTintList = ColorStateList.valueOf(color(st.fg))
        tvBannerChip.setText(st.label)
        tvBannerChip.setTextColor(color(st.fg))
        tvBannerTitle.setText(
            when (status) {
                OrderStatus.WAITING_PAYMENT -> R.string.od_banner_waiting_payment
                OrderStatus.WAITING_VERIFICATION -> R.string.od_banner_waiting_verification
                OrderStatus.CONFIRMED -> R.string.od_banner_confirmed
                OrderStatus.ONGOING -> if (enRoute) R.string.od_banner_en_route else R.string.od_banner_ongoing
                OrderStatus.PENALTY_DUE -> R.string.od_banner_penalty_due
                OrderStatus.COMPLETED -> R.string.od_banner_completed
                OrderStatus.CANCELLED -> R.string.od_banner_cancelled
                OrderStatus.REJECTED -> R.string.od_banner_rejected
                OrderStatus.EXPIRED -> R.string.od_banner_expired
            }
        )
        tvBannerCode.text = code
    }

    /** Tiket QR (asli, bisa dipindai) hanya untuk pesanan yang siap serah terima. */
    private fun renderTicket(status: OrderStatus, b: BookingData, code: String) = with(binding) {
        val show = status == OrderStatus.CONFIRMED || status == OrderStatus.ONGOING
        ticketCard.isVisible = show
        if (!show) return@with
        val text = "RODALAJU:${b.bookingId}:$code"
        if (qrText != text) {
            qrText = text
            qrBitmap = QrCode.bitmap(text)
        }
        imgQr.setImageBitmap(qrBitmap)
    }

    private fun renderTimeline(status: OrderStatus, b: BookingData, x: BookingExtras, pay: PaymentState?) {
        val terminal = status == OrderStatus.CANCELLED || status == OrderStatus.REJECTED || status == OrderStatus.EXPIRED
        binding.timelineCard.isVisible = !terminal
        if (terminal) return

        val paid = pay?.isVerified == true || status in PAID_STATUSES
        val handedOver = status == OrderStatus.ONGOING || status == OrderStatus.PENALTY_DUE || status == OrderStatus.COMPLETED
        // Diantar + sopir: serah terima terjadi di pool (admin -> sopir) SEBELUM berangkat, jadi tiba di lokasi
        // baru terjadi setelah serah terima. Selain itu, unit dianggap tiba saat serah terima ke penyewa.
        val driverRun = b.handoverToDriver
        val arrived = if (driverRun) {
            status == OrderStatus.PENALTY_DUE || status == OrderStatus.COMPLETED ||
                (handedOver && (x.deliveryStatus == "arrived" || trip?.fraction == 1.0))
        } else {
            handedOver || x.deliveryStatus == "arrived" || trip?.fraction == 1.0
        }
        val onTheWay = if (driverRun) {
            handedOver && !arrived
        } else {
            (x.deliveryStatus == "on_the_way" || trip != null) && !arrived
        }
        val plannedReturn = getString(R.string.od_timeline_return_plan, b.returnDate.format(DATE_FORMAT), RentalRules.timeText(b.returnTime))

        val steps = mutableListOf<Step>()
        steps += Step(
            getString(R.string.od_step_payment),
            when {
                paid -> x.paymentVerifiedAtMillis?.let(::formatTime) ?: getString(R.string.od_sub_payment_done)
                pay != null -> getString(R.string.od_sub_payment_check)
                else -> getString(R.string.od_sub_payment_wait)
            },
            paid
        )
        if (!b.selfDrive) {
            val assigned = x.driverName != null
            steps += Step(
                getString(R.string.od_step_driver),
                if (assigned) x.driverName.orEmpty() else getString(R.string.od_sub_driver_wait),
                assigned
            )
        }
        if (driverRun) {
            steps += Step(
                getString(R.string.od_step_handover_driver),
                if (handedOver) x.handoverAtMillis?.let(::formatTime) ?: getString(R.string.od_sub_handover_driver)
                else getString(R.string.od_sub_handover_driver_wait),
                handedOver
            )
        }
        if (b.deliverToAddress) {
            val where = x.address ?: "-"
            steps += Step(
                getString(R.string.od_step_delivery),
                when {
                    arrived -> getString(R.string.od_sub_delivery_arrived)
                    onTheWay && trip != null -> getString(R.string.od_sub_delivery_otw_eta, where, getString(R.string.map_eta, trip!!.minutesLeft))
                    onTheWay && x.deliveryEta != null -> getString(R.string.od_sub_delivery_otw_eta, where, x.deliveryEta)
                    onTheWay -> getString(R.string.od_sub_delivery_otw, where)
                    driverRun -> getString(R.string.od_sub_delivery_driver_wait)
                    else -> getString(R.string.od_sub_delivery_plan, where)
                },
                arrived,
                otw = onTheWay
            )
        } else {
            steps += Step(getString(R.string.od_step_pool), getString(R.string.od_sub_pool), handedOver)
        }
        if (!driverRun) {
            steps += Step(
                getString(R.string.od_step_handover),
                x.handoverAtMillis?.let(::formatTime) ?: getString(R.string.od_sub_handover),
                handedOver
            )
        }
        val completed = status == OrderStatus.COMPLETED
        steps += Step(
            getString(R.string.od_step_return),
            if (completed) x.returnedAtMillis?.let(::formatTime) ?: plannedReturn else plannedReturn,
            completed
        )

        val container = binding.timelineContainer
        container.removeAllViews()
        val activeIndex = if (status.isActive) steps.indexOfFirst { !it.done } else -1
        steps.forEachIndexed { index, step ->
            val row = ItemTimelineStepBinding.inflate(layoutInflater, container, false)
            val state = when {
                step.done -> StepState.DONE
                index == activeIndex -> StepState.ACTIVE
                else -> StepState.WAIT
            }
            row.tvStepTitle.text = step.title
            row.tvStepSubtitle.text = step.subtitle
            row.tvStepBadge.isVisible = step.otw
            row.stepLine.isVisible = index != steps.lastIndex
            row.stepLine.setBackgroundColor(
                color(if (step.done) R.color.secondary else R.color.surface_container_highest)
            )
            when (state) {
                StepState.DONE -> {
                    row.stepCircle.setBackgroundResource(R.drawable.bg_step_done)
                    row.icStep.isVisible = true
                    row.icStep.setImageResource(R.drawable.ic_check)
                    row.icStep.imageTintList = ColorStateList.valueOf(color(R.color.on_secondary))
                    row.tvStepTitle.setTextColor(color(R.color.on_surface))
                }
                StepState.ACTIVE -> {
                    row.stepCircle.setBackgroundResource(R.drawable.bg_step_active)
                    row.icStep.isVisible = true
                    row.icStep.setImageResource(R.drawable.ic_directions_car)
                    row.icStep.imageTintList = ColorStateList.valueOf(color(R.color.on_secondary_container))
                    row.tvStepTitle.setTextColor(color(R.color.on_surface))
                }
                StepState.WAIT -> {
                    row.stepCircle.setBackgroundResource(R.drawable.bg_step_idle)
                    row.icStep.isVisible = false
                    row.tvStepTitle.setTextColor(color(R.color.on_surface_variant))
                }
            }
            container.addView(row.root)
        }
    }

    // ---------- Lacak mobil (simulasi) ----------

    /** Perjalanan pura-pura: lamanya mengikuti waktu tempuh rute jalan sebenarnya. */
    private data class Trip(val fraction: Double, val minutesLeft: Int)

    private var trip: Trip? = null
    private var ticker: Job? = null
    /** Rute untuk pesanan lama yang belum menyimpan koordinat. */
    private var fallbackRoute: DistanceResult? = null
    private var routeRequested = false

    private fun renderTracking(status: OrderStatus, b: BookingData, x: BookingExtras) {
        // "Disetujui semua": pembayaran terverifikasi dan (bila pakai sopir) sopir sudah ditugaskan.
        // Diantar + sopir: pelacakan baru mulai setelah serah terima ke sopir (sopir langsung berangkat dari pool).
        val driverRun = b.handoverToDriver
        val approved = if (driverRun) status == OrderStatus.ONGOING
        else status == OrderStatus.CONFIRMED && (b.selfDrive || x.driverName != null)
        val show = b.deliverToAddress && approved
        binding.trackingCard.isVisible = show
        if (!show) {
            ticker?.cancel()
            trip = null
            return
        }
        val car = CarRepository.byId(b.carId) ?: return
        val from = ShowroomCatalog.forCar(car)
        val dest = x.destination ?: fallbackRoute?.dest
        val minutes = x.routeMinutes ?: fallbackRoute?.minutes
        binding.mapTracking.showRoute(GeoPoint(from.lat, from.lng), dest, x.route ?: fallbackRoute?.route)
        if (dest == null || minutes == null) {
            binding.tvTrackingEta.setText(R.string.map_loading)
            loadFallback(x.address, from)
            return
        }
        // Waktu berangkat disimpan di HP agar posisi mobil tidak mengulang saat layar dibuka lagi.
        val prefs = requireContext().getSharedPreferences("tracking", Context.MODE_PRIVATE)
        var start = x.handoverAtMillis?.takeIf { driverRun } ?: prefs.getLong(b.bookingId, 0L)
        if (start == 0L) {
            start = System.currentTimeMillis()
            prefs.edit().putLong(b.bookingId, start).apply()
        }
        val total = minutes * 60_000L / SIMULATION_SPEED
        fun update() {
            val arrived = x.deliveryStatus == "arrived"
            val f = if (arrived) 1.0 else ((System.currentTimeMillis() - start).toDouble() / total).coerceIn(0.0, 1.0)
            val left = ceil(minutes * (1 - f)).toInt()
            trip = Trip(f, left)
            // Diantar sopir: kartu pelacakan disembunyikan beberapa saat setelah tiba (sewa masih berjalan berhari-hari).
            if (driverRun && f >= 1.0 && System.currentTimeMillis() - start > total + ARRIVED_LINGER_MS) {
                binding.trackingCard.isVisible = false
            }
            binding.mapTracking.moveCar(f)
            binding.tvTrackingEta.text =
                if (f >= 1.0) getString(R.string.map_arrived) else getString(R.string.map_eta, left)
        }
        update()
        ticker?.cancel()
        ticker = viewLifecycleOwner.lifecycleScope.launch {
            while ((trip?.fraction ?: 1.0) < 1.0) {
                delay(1000)
                val before = trip?.minutesLeft
                update()
                if (trip?.minutesLeft != before) {
                    renderTimeline(currentStatus(), b, x, payment)
                    renderBanner(currentStatus(), orderCodeFor(b, payment), isEnRoute(currentStatus(), b, x))
                }
            }
        }
    }

    private fun loadFallback(address: String?, from: Showroom) {
        if (address == null || routeRequested) return
        routeRequested = true
        viewLifecycleOwner.lifecycleScope.launch {
            fallbackRoute = runCatching {
                DistanceChecker.check(requireContext().applicationContext, address, from)
            }.getOrNull()
            if (_binding == null) return@launch
            if (fallbackRoute == null) binding.tvTrackingEta.setText(R.string.map_failed) else render()
        }
    }

    private fun renderVehicle(b: BookingData, x: BookingExtras) = with(binding) {
        val car = CarRepository.byId(b.carId)
        tvService.setText(if (b.selfDrive) R.string.service_self else R.string.service_driver)
        carImage.loadCarImageOrClear(car?.image)
        tvCarName.text = car?.name ?: b.carName
        tvTransmission.text = car?.transmission.orEmpty()
        tvTransmission.isVisible = !car?.transmission.isNullOrBlank()
        tvCarMeta.text = car?.let { getString(R.string.od_vehicle_meta, it.year, it.seats) }.orEmpty()

        val plate = x.plate ?: carPlate
        tvPlate.isVisible = plate != null
        tvPlate.text = plate.orEmpty()
        val colorName = x.carColor ?: carColor
        tvColor.isVisible = colorName != null
        tvColor.text = colorName.orEmpty()

        if (b.deliverToAddress) {
            tvLocLabel.setText(R.string.od_loc_deliver)
            tvLocation.text = x.address ?: "-"
        } else {
            tvLocLabel.setText(R.string.od_loc_pool)
            tvLocation.setText(R.string.od_loc_pool_value)
        }
        tvPeriodLabel.text = getString(R.string.od_period, b.price.days * 24)
        tvPeriod.text = getString(
            R.string.od_period_value,
            b.pickupDate.format(DATE_FORMAT),
            b.returnDate.format(DATE_FORMAT),
            RentalRules.timeText(b.pickupTime),
            RentalRules.timeText(b.returnTime)
        )
    }

    private fun renderDriver(b: BookingData, x: BookingExtras) = with(binding) {
        val show = !b.selfDrive && x.driverName != null
        driverCard.isVisible = show
        if (!show) return@with
        tvDriverName.text = x.driverName
        tvDriverNote.isVisible = x.driverNote != null
        tvDriverNote.text = x.driverNote.orEmpty()

        val rating = x.driverRating
        ratingPill.isVisible = rating != null
        if (rating != null) {
            val value = String.format(Locale("id", "ID"), "%.1f", rating)
            tvRating.text = x.driverTrips?.let { getString(R.string.od_driver_rating, value, it) } ?: value
        }
        // Admin mengisi driverId -> seluruh kartu dapat dibuka ke Profil Driver.
        val driverId = x.driverId
        icDriverChevron.isVisible = driverId != null
        if (driverId != null) {
            driverCard.setOnClickListener {
                findNavController().navigate(
                    R.id.action_detail_to_driver,
                    bundleOf(
                        OrderSummary.BOOKING_ID to b.bookingId,
                        DriverProfileFragment.ARG_DRIVER_ID to driverId
                    )
                )
            }
        } else {
            driverCard.setOnClickListener(null)
            driverCard.isClickable = false
        }
        btnDriverChat.isVisible = x.driverPhone != null
        btnDriverChat.setOnClickListener {
            val phone = x.driverPhone ?: return@setOnClickListener
            val code = orderCodeFor(b, payment)
            if (!requireContext().openWhatsApp(phone, getString(R.string.orders_wa_driver_text, code))) {
                showToast(getString(R.string.orders_wa_error))
            }
        }
    }

    private fun renderPayment(status: OrderStatus, b: BookingData, pay: PaymentState?) = with(binding) {
        costContainer.fillCostRows(b.price)
        tvPayTotal.text = b.total.toRupiah()

        val paid = pay?.isVerified == true || status in PAID_STATUSES
        val method = methodLabel(pay?.method)
        val text = when {
            paid -> getString(R.string.od_pay_paid_via, method)
            pay == null -> getString(R.string.od_pay_unpaid)
            pay.isCash -> getString(R.string.od_pay_cash)
            else -> getString(R.string.od_pay_waiting_via, method)
        }
        tvPayMethod.text = text
        tvPayMethod.setTextColor(color(if (paid) R.color.secondary else R.color.on_surface_variant))
        icPay.isVisible = paid
        // Invoice tersedia setelah pembayaran terkonfirmasi.
        btnInvoice.isVisible = status in PAID_STATUSES
    }

    private fun renderLate(status: OrderStatus) = with(binding) {
        val show = status == OrderStatus.CONFIRMED || status == OrderStatus.ONGOING || status == OrderStatus.PENALTY_DUE
        lateCard.isVisible = show
        if (!show) return@with
        tvLateInfo.text = if (status == OrderStatus.PENALTY_DUE) {
            val due = detail?.booking?.penaltyDue ?: 0L
            val pp = penaltyPayment
            when {
                due <= 0L -> getString(R.string.od_late_penalty)
                pp?.isRejected == true -> getString(R.string.od_late_penalty_rejected, due.toRupiah())
                pp != null -> getString(R.string.od_late_penalty_waiting, due.toRupiah())
                else -> getString(R.string.od_late_penalty_amount, due.toRupiah())
            }
        } else {
            getString(
                R.string.od_late_ok,
                PricingPolicy.LATE_TOLERANCE_HOURS,
                PricingPolicy.LATE_FEE_PER_HOUR.toRupiah()
            )
        }
    }

    private fun renderBottomBar(status: OrderStatus, b: BookingData) = with(binding) {
        bottomBar.isVisible = true
        when (status) {
            OrderStatus.WAITING_PAYMENT -> primary(R.string.orders_pay_now) { payNow(b) }
            OrderStatus.CONFIRMED, OrderStatus.ONGOING ->
                primary(R.string.od_extend) { showToast(getString(R.string.od_extend_soon)) }
            OrderStatus.COMPLETED, OrderStatus.CANCELLED, OrderStatus.REJECTED, OrderStatus.EXPIRED ->
                primary(R.string.orders_rent_again) { rentAgain(b) }
            OrderStatus.WAITING_VERIFICATION -> btnPrimary.isVisible = false
            OrderStatus.PENALTY_DUE -> renderPenaltyButton(b)
        }
        tvReview.isVisible = status == OrderStatus.COMPLETED
        tvCancel.isVisible = status == OrderStatus.WAITING_PAYMENT ||
            status == OrderStatus.WAITING_VERIFICATION ||
            status == OrderStatus.CONFIRMED
    }

    private fun primary(label: Int, onClick: () -> Unit) = with(binding) {
        btnPrimary.isVisible = true
        btnPrimary.isEnabled = true
        btnPrimary.alpha = 1f
        tvPrimary.setText(label)
        btnPrimary.setOnClickListener { onClick() }
    }

    /**
     * Denda belum lunas: tombol menuju menu pembayaran denda. Setelah bukti dikirim tombol dikunci
     * (menunggu admin); bila bukti ditolak, tombol aktif lagi untuk mengirim ulang.
     */
    private fun renderPenaltyButton(b: BookingData) = with(binding) {
        btnPrimary.isVisible = true
        val pp = penaltyPayment
        if (pp != null && !pp.isRejected) {
            tvPrimary.setText(R.string.od_penalty_waiting)
            btnPrimary.isEnabled = false
            btnPrimary.alpha = 0.6f
            btnPrimary.setOnClickListener(null)
        } else {
            btnPrimary.isEnabled = true
            btnPrimary.alpha = 1f
            tvPrimary.text = getString(R.string.od_penalty_btn, b.penaltyDue.toRupiah())
            btnPrimary.setOnClickListener { payPenalty(b) }
        }
    }

    private fun methodLabel(key: String?): String {
        Bank.values().firstOrNull { it.methodKey == key }?.let { return it.fullName }
        return when (key) {
            "qris" -> getString(R.string.success_method_qris)
            "cash" -> getString(R.string.success_method_cash)
            else -> ""
        }
    }

    private fun formatTime(millis: Long): String = TIME_FORMAT.format(Instant.ofEpochMilli(millis))

    // ---------- Aksi ----------

    private fun showToast(message: String) {
        binding.tvToast.text = message
        binding.toast.showTemporarily(fromTranslationY = dp(8), durationMs = 2200L)
    }

    private fun contactCs() {
        val b = detail?.booking ?: return
        val code = orderCodeFor(b, payment)
        if (!requireContext().openWhatsApp(PaymentInfo.CS_WHATSAPP, getString(R.string.orders_wa_cs_text, code))) {
            showToast(getString(R.string.orders_wa_error))
        }
    }

    private fun payNow(b: BookingData) {
        findNavController().navigate(R.id.action_detail_to_payment, OrderSummary.fromBooking(b).toBundle())
    }

    /** Buka menu pembayaran dalam mode pelunasan denda. */
    private fun payPenalty(b: BookingData) {
        findNavController().navigate(R.id.action_detail_to_payment, OrderSummary.penaltyBundle(b))
    }

    private fun rentAgain(b: BookingData) {
        if (CarRepository.byId(b.carId) == null) {
            showToast(getString(R.string.orders_car_missing))
            return
        }
        guardPenalty {
            findNavController().navigate(
                R.id.action_detail_to_booking_form,
                bundleOf(BookingFormFragment.ARG_CAR_ID to b.carId)
            )
        }
    }

    /** Bagikan gambar QR (simpan lewat menu bagikan: Foto, Drive, WhatsApp, dll). */
    private fun shareTicket() {
        val bitmap = qrBitmap ?: return
        val code = detail?.booking?.let { orderCodeFor(it, payment) } ?: return
        val ctx = requireContext()
        val dir = File(ctx.cacheDir, "proofs").apply { mkdirs() }
        val file = File(dir, "tiket_$code.png")
        runCatching { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, getString(R.string.od_ticket_share_text, code))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(send, getString(R.string.od_ticket_share_title)))
        } catch (e: ActivityNotFoundException) {
            showToast(getString(R.string.orders_wa_error))
        }
    }

    /** Pembatalan mengikuti bagian 5.7 dokumen: pengembalian dana tergantung selisih waktu ke jadwal ambil. */
    private fun confirmCancel() {
        val b = detail?.booking ?: return
        val status = currentStatus()
        val hasPaid = payment != null || status == OrderStatus.CONFIRMED
        val pickup = b.pickupDate.atTime(b.pickupTime).atZone(WIB).toInstant()
        val minutes = Duration.between(Instant.now(), pickup).toMinutes()
        val tier = CancellationPolicy.tier(minutes, hasPaid)
        val refund = CancellationPolicy.refund(b.total, tier)
        val message = when (tier) {
            CancellationPolicy.Tier.UNPAID -> getString(R.string.od_cancel_unpaid)
            CancellationPolicy.Tier.OVER_48H -> getString(R.string.od_cancel_over48, refund.toRupiah())
            CancellationPolicy.Tier.BETWEEN_24_48H -> getString(R.string.od_cancel_24_48, refund.toRupiah())
            CancellationPolicy.Tier.UNDER_24H -> getString(R.string.od_cancel_under24)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.od_cancel_title)
            .setMessage(message)
            .setNegativeButton(R.string.od_cancel_back, null)
            .setPositiveButton(R.string.od_cancel_confirm) { _, _ -> cancelOrder(b.bookingId, refund) }
            .show()
    }

    private fun cancelOrder(id: String, refund: Long) {
        if (_binding == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                OrderRepository.cancelOrder(id, refund)
                showToast(getString(R.string.od_cancel_done))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(friendlyError(e))
            }
        }
    }

    override fun onDestroyView() {
        _binding?.mapTracking?.destroy()
        routeRequested = false
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        /** 1 = waktu asli. Naikkan (mis. 20) agar demo lebih cepat. */
        const val SIMULATION_SPEED = 1
        /** Lama kartu pelacakan tetap tampil setelah sopir tiba (ms). */
        const val ARRIVED_LINGER_MS = 30L * 60_000L
        val WIB: ZoneId = ZoneId.of("Asia/Jakarta")
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale("id", "ID"))
        val TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm 'WIB'", Locale("id", "ID")).withZone(WIB)
        val PAID_STATUSES = setOf(
            OrderStatus.CONFIRMED, OrderStatus.ONGOING, OrderStatus.PENALTY_DUE, OrderStatus.COMPLETED
        )
    }
}

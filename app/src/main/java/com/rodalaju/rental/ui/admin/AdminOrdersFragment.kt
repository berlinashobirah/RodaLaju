package com.rodalaju.rental.ui.admin

import kotlinx.coroutines.tasks.await
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AdminActionType
import com.rodalaju.rental.data.AdminBooking
import com.rodalaju.rental.data.AdminRepository
import com.rodalaju.rental.data.Bank
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.OrderStatus
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.databinding.FragmentAdminOrdersBinding
import com.rodalaju.rental.databinding.ItemAdminOrderBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.toRupiah
import com.rodalaju.rental.ui.orders.OrderUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Kelola Pesanan (admin). Semua pesanan dibaca dari Firestore (koleksi "bookings") lewat
 * [AdminRepository.loadOrders]. Tombol aksi (verifikasi / tolak bukti, tugaskan driver, serah terima,
 * terima kembali) memakai fungsi yang sama dengan Dashboard dan langsung terbaca di aplikasi penyewa.
 */
class AdminOrdersFragment : Fragment() {

    private enum class Filter(@StringRes val chipLabel: Int) {
        ALL(R.string.ao_chip_all),
        ACTION(R.string.ao_chip_action),
        WAITING(R.string.ao_chip_waiting),
        CONFIRMED(R.string.ao_chip_confirmed),
        ONGOING(R.string.ao_chip_ongoing),
        DONE(R.string.ao_chip_done),
        CLOSED(R.string.ao_chip_closed)
    }

    private enum class Sort(@StringRes val label: Int) {
        NEWEST(R.string.ao_sort_newest),
        OLDEST(R.string.ao_sort_oldest),
        PICKUP(R.string.ao_sort_pickup),
        TOTAL(R.string.ao_sort_total)
    }

    private var _binding: FragmentAdminOrdersBinding? = null
    private val binding get() = _binding!!

    private var orders: List<AdminBooking> = emptyList()
    private var hasData = false
    private var busy = false
    private var filter = Filter.ALL
    private var sort = Sort.NEWEST
    private var query = ""
    private val chips = LinkedHashMap<Filter, TextView>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAdminOrdersBinding.inflate(inflater, container, false)
        return binding.root
    }

    private var calendarSync: com.google.firebase.firestore.ListenerRegistration? = null

    override fun onStart() {
        super.onStart()
        if (com.rodalaju.rental.data.UserSession.role == "admin") {
            calendarSync = com.rodalaju.rental.data.CarCalendar.syncWhileOpen(viewLifecycleOwner.lifecycleScope)
        }
    }

    override fun onStop() {
        calendarSync?.remove()
        super.onStop()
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
            etSearch.doAfterTextChanged {
                query = it?.toString().orEmpty().trim().lowercase()
                render()
            }
        }
        // Dibuka dari kartu "Sedang Disewa" di Dashboard -> langsung ke filter Berjalan.
        arguments?.getString("filter")?.let { name ->
            runCatching { Filter.valueOf(name) }.getOrNull()?.let { filter = it }
        }
        buildChips()
        load(spinner = true)
    }

    /** Kembali dari layar lain (mis. Tugaskan Driver): segarkan daftar tanpa spinner. */
    override fun onResume() {
        super.onResume()
        if (hasData) load(spinner = false)
    }

    // ---------- Muat ----------

    private fun load(spinner: Boolean) {
        if (spinner) {
            binding.errorBox.isVisible = false
            binding.progress.isVisible = true
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (spinner) {
                    // Tampilkan dulu data tersimpan, lalu segarkan dari server di belakang.
                    val saved = AdminRepository.lastOrders ?: runCatching {
                        AdminRepository.loadOrders(source = com.google.firebase.firestore.Source.CACHE)
                    }.getOrNull()?.takeIf { it.isNotEmpty() }
                    if (saved != null) {
                        orders = saved
                        hasData = true
                        binding.scroll.visibility = View.VISIBLE
                        render()
                    }
                }
                orders = AdminRepository.loadOrders()
                AdminRepository.lastOrders = orders
                hasData = true
                binding.progress.isVisible = false
                binding.errorBox.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                render()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.progress.isVisible = false
                if (!hasData) {
                    binding.scroll.visibility = View.INVISIBLE
                    binding.tvError.text = friendlyError(e)
                    binding.errorBox.isVisible = true
                } else {
                    toast(friendlyError(e))
                }
            }
        }
    }

    // ---------- Tampilan ----------

    private fun today(): LocalDate = LocalDate.now(WIB)

    private fun plateOf(item: AdminBooking): String? =
        item.extras.plate ?: CarRepository.byId(item.booking.carId)?.plate?.takeIf { it.isNotBlank() }

    private fun matchesFilter(item: AdminBooking, f: Filter, today: LocalDate): Boolean = when (f) {
        Filter.ALL -> true
        Filter.ACTION -> AdminRepository.actionOf(item, today) != null
        Filter.WAITING -> item.status == OrderStatus.WAITING_PAYMENT || item.status == OrderStatus.WAITING_VERIFICATION
        Filter.CONFIRMED -> item.status == OrderStatus.CONFIRMED
        Filter.ONGOING -> item.status == OrderStatus.ONGOING || item.status == OrderStatus.PENALTY_DUE
        Filter.DONE -> item.status == OrderStatus.COMPLETED
        Filter.CLOSED -> item.status == OrderStatus.CANCELLED ||
            item.status == OrderStatus.REJECTED || item.status == OrderStatus.EXPIRED
    }

    private fun matchesQuery(item: AdminBooking): Boolean = query.isEmpty() || listOfNotNull(
        item.code, item.customer, item.booking.carName, plateOf(item), item.extras.driverName
    ).any { it.lowercase().contains(query) }

    private fun comparator(): Comparator<AdminBooking> = when (sort) {
        Sort.NEWEST -> compareByDescending<AdminBooking> { it.booking.createdAtMillis ?: 0L }
        Sort.OLDEST -> compareBy<AdminBooking> { it.booking.createdAtMillis ?: Long.MAX_VALUE }
        Sort.PICKUP -> compareBy<AdminBooking> { it.booking.pickupDate }
        Sort.TOTAL -> compareByDescending<AdminBooking> { it.booking.total }
    }

    private fun render() {
        if (_binding == null) return
        val today = today()
        renderChips(today)
        val list = orders
            .filter { matchesFilter(it, filter, today) && matchesQuery(it) }
            .sortedWith(comparator())
        binding.listContainer.removeAllViews()
        list.forEach { binding.listContainer.addView(bindCard(it, today).root) }
        binding.tvEmpty.isVisible = list.isEmpty() && hasData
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

    private fun renderChips(today: LocalDate) {
        val ctx = requireContext()
        chips.forEach { (key, view) ->
            val count = orders.count { matchesFilter(it, key, today) }
            view.text = getString(key.chipLabel, count)
            val selected = key == filter
            view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected_amber else R.drawable.bg_chip_unselected)
            view.setTextColor(ctx.color(if (selected) R.color.on_secondary_container else R.color.on_surface_variant))
        }
    }

    private fun bindCard(item: AdminBooking, today: LocalDate): ItemAdminOrderBinding {
        val b = item.booking
        val row = ItemAdminOrderBinding.inflate(layoutInflater, binding.listContainer, false)

        row.tvCode.text = item.code
        row.tvTime.text = timeText(b.createdAtMillis)
        row.tvInitials.text = initials(item.customer)
        row.tvCustomer.text = item.customer
        row.tvCarService.text = getString(
            R.string.ad_car_service, b.carName,
            getString(if (b.selfDrive) R.string.service_self else R.string.service_driver)
        )
        row.tvAmount.text = b.total.toRupiah()
        row.tvAmountSub.text = getString(R.string.ad_days, b.price.days)

        // Status (teks & warna sama dengan layar Pesanan penyewa)
        val style = OrderUi.style(item.status)
        row.chip.backgroundTintList = ColorStateList.valueOf(color(style.bg))
        row.chipDot.backgroundTintList = ColorStateList.valueOf(color(style.fg))
        row.tvChip.setText(style.label)
        row.tvChip.setTextColor(color(style.fg))

        // Baris info: tanggal sewa, lalu lokasi ambil + driver
        val dates = getString(R.string.ao_dates, b.pickupDate.format(SHORT_DATE), b.returnDate.format(LONG_DATE))
        val where = if (b.deliverToAddress) {
            getString(R.string.ad_info_pickup_deliver, item.extras.address ?: "-")
        } else {
            getString(R.string.ad_info_pickup_pool)
        }
        val second = item.extras.driverName
            ?.let { getString(R.string.ao_info_second, where, getString(R.string.ad_info_driver, it)) }
            ?: where
        row.icInfo.setImageResource(R.drawable.ic_schedule)
        row.tvInfo.text = dates + "\n" + second

        row.root.setOnClickListener { showDetail(item) }

        // Tombol aksi sesuai tahap pesanan; tanpa aksi -> tombol "Lihat Detail"
        row.btnSecondary.isVisible = false
        when (AdminRepository.actionOf(item, today)) {
            AdminActionType.VERIFY -> {
                row.tvPrimary.setText(R.string.ad_btn_verify)
                row.btnPrimary.setOnClickListener { confirmVerify(item) }
                row.btnSecondary.isVisible = true
                row.tvSecondary.setText(R.string.ad_btn_reject)
                row.btnSecondary.setOnClickListener { confirmReject(item) }
            }
            AdminActionType.VERIFY_PENALTY -> {
                val due = (b.penaltyDue.takeIf { it > 0 } ?: item.penaltyPayment?.amount ?: 0L)
                row.tvAmount.text = due.toRupiah()
                row.tvAmountSub.text = getString(R.string.ad_info_penalty_proof, due.toRupiah())
                row.tvPrimary.setText(R.string.ad_btn_verify_penalty)
                row.btnPrimary.setOnClickListener { confirmVerifyPenalty(item) }
                row.btnSecondary.isVisible = true
                row.tvSecondary.setText(R.string.ad_btn_reject)
                row.btnSecondary.setOnClickListener { confirmRejectPenalty(item) }
            }
            AdminActionType.ASSIGN_DRIVER -> {
                row.icPrimary.setImageResource(R.drawable.ic_person)
                row.tvPrimary.setText(R.string.ad_btn_assign)
                row.btnPrimary.setOnClickListener { pickDriver(item) }
            }
            AdminActionType.HANDOVER -> {
                row.tvPrimary.setText(R.string.ad_btn_handover)
                row.btnPrimary.setOnClickListener { openHandover(item) }
            }
            AdminActionType.RETURN -> {
                row.icPrimary.setImageResource(R.drawable.ic_schedule)
                row.tvPrimary.setText(R.string.ad_btn_return)
                row.btnPrimary.setOnClickListener { openCheckIn(item) }
            }
            null -> {
                row.btnPrimary.backgroundTintList = ColorStateList.valueOf(color(R.color.surface_container_high))
                row.icPrimary.setImageResource(R.drawable.ic_info)
                row.icPrimary.imageTintList = ColorStateList.valueOf(color(R.color.primary))
                row.tvPrimary.setText(R.string.ao_btn_detail)
                row.tvPrimary.setTextColor(color(R.color.primary))
                row.btnPrimary.setOnClickListener { showDetail(item) }
            }
        }
        return row
    }

    private fun timeText(millis: Long?): String {
        if (millis == null) return "-"
        val dt = Instant.ofEpochMilli(millis).atZone(WIB)
        return if (dt.toLocalDate() == today()) {
            getString(R.string.ad_time_today, dt.format(HOUR_MINUTE))
        } else {
            getString(R.string.ad_time_other, dt.format(DATE_TIME))
        }
    }

    private fun initials(name: String): String =
        name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2)
            .joinToString("") { it.first().uppercase() }.ifEmpty { "?" }

    private fun paymentLabel(item: AdminBooking): String? {
        val method = item.payment?.method
        return when {
            method != null ->
                Bank.values().firstOrNull { it.methodKey == method }?.fullName
                    ?: if (method == "qris") getString(R.string.success_method_qris) else getString(R.string.success_method_cash)
            item.status in PAID -> getString(R.string.ao_paid)
            else -> null
        }
    }

    // ---------- Detail ----------

    private var detailPage: android.app.Dialog? = null

    /** Detail pesanan sebagai halaman penuh (bukan pop up). */
    private fun showDetail(item: AdminBooking) {
        val b = item.booking
        val p = b.price
        val ctx = requireContext()
        fun px(v: Int) = (v * resources.displayMetrics.density).toInt()
        fun column() = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL }
        fun full(top: Int = 0) = android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(top) }
        fun text(value: String, size: Float, colorRes: Int, bold: Boolean = false) = android.widget.TextView(ctx).apply {
            this.text = value
            textSize = size
            setTextColor(androidx.core.content.ContextCompat.getColor(ctx, colorRes))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        val dialog = android.app.Dialog(ctx, R.style.Theme_RodaLaju)
        val body = column().apply { setPadding(px(16), 0, px(16), px(24)) }
        var card = column()

        fun section(title: String) {
            card = column().apply {
                setBackgroundResource(R.drawable.bg_card_white_12)
                setPadding(px(16), px(14), px(16), px(16))
            }
            card.addView(text(title, 16f, R.color.primary, bold = true))
            body.addView(card, full(12))
        }
        fun line(@StringRes label: Int, value: String?) {
            if (value.isNullOrBlank()) return
            card.addView(text(getString(label), 12f, R.color.on_surface_variant), full(10))
            card.addView(text(value, 15f, R.color.on_surface))
        }
        fun money(@StringRes label: Int, value: Long, negative: Boolean = false) {
            if (value > 0) line(label, (if (negative) "-" else "") + value.toRupiah())
        }

        section(getString(R.string.ao_sec_order))
        line(R.string.ao_l_status, getString(OrderUi.style(item.status).label))
        line(R.string.ao_l_created, timeText(b.createdAtMillis))
        line(R.string.ao_l_customer, item.customer)

        section(getString(R.string.ao_sec_rent))
        val plate = plateOf(item)
        line(R.string.ao_l_car, if (plate != null) getString(R.string.ao_car_plate, b.carName, plate) else b.carName)
        line(R.string.ao_l_service, getString(if (b.selfDrive) R.string.service_self else R.string.service_driver))
        line(R.string.ao_l_dates, getString(R.string.ao_dates, b.pickupDate.format(SHORT_DATE), b.returnDate.format(LONG_DATE)) +
            " (" + getString(R.string.ad_days, p.days) + ")" +
            "\n" + getString(R.string.ao_time_at, com.rodalaju.rental.data.RentalRules.timeText(b.pickupTime), com.rodalaju.rental.data.RentalRules.timeText(b.returnTime)))
        line(
            R.string.ao_l_pickup,
            if (b.deliverToAddress) getString(R.string.ad_info_pickup_deliver, item.extras.address ?: "-")
            else getString(R.string.ad_info_pickup_pool)
        )
        line(R.string.ao_l_driver, item.extras.driverName)

        section(getString(R.string.ao_sec_payment))
        line(R.string.ao_l_payment, paymentLabel(item))
        money(R.string.ao_l_rent, p.rent)
        money(R.string.ao_l_driver_fee, p.driverFee)
        money(R.string.ao_l_out_town, p.outOfTownFee)
        money(R.string.ao_l_delivery, p.deliveryFee)
        money(R.string.ao_l_discount, p.discount, negative = true)
        line(R.string.ao_l_total, b.total.toRupiah())

        section(getString(R.string.ao_sec_proof))
        val proofCard = card
        val status = text(getString(R.string.ao_proof_loading), 13f, R.color.on_surface_variant)
        proofCard.addView(status, full(8))
        viewLifecycleOwner.lifecycleScope.launch {
            val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
            val booking = db.collection("bookings").document(b.bookingId)
            var failed = false
            suspend fun show(label: Int, ref: com.google.firebase.firestore.DocumentReference) {
                try {
                    val data = ref.get().await().getString("data") ?: return
                    val bytes = android.util.Base64.decode(data, android.util.Base64.DEFAULT)
                    val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
                    proofCard.addView(text(getString(label), 12f, R.color.on_surface_variant), full(12))
                    proofCard.addView(android.widget.ImageView(ctx).apply {
                        setImageBitmap(bitmap)
                        adjustViewBounds = true
                        maxHeight = px(280)
                        contentDescription = getString(label)
                        setOnClickListener { showPhoto(bitmap) }
                    }, full(4))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed = true
                }
            }
            show(R.string.ao_proof_payment, booking.collection("payment").document("proof"))
            show(R.string.ao_proof_penalty, booking.collection("penalty_payment").document("proof"))
            try {
                val uid = booking.get().await().getString("userId")
                if (uid != null) {
                    val docs = db.collection("users").document(uid).collection("documents")
                    show(R.string.ao_proof_ktp, docs.document("ktp"))
                    show(R.string.ao_proof_sim, docs.document("sim"))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
            }
            when {
                failed -> status.setText(R.string.ao_proof_failed)
                proofCard.childCount <= 2 -> status.setText(R.string.ao_proof_none)
                else -> status.setText(R.string.ao_proof_hint)
            }
        }

        // Berita Acara Serah Terima & Pengembalian (kartu muncul hanya bila dokumennya ada).
        BastSection.attach(this, body, b.bookingId)

        val header = android.widget.LinearLayout(ctx).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(px(8), px(8), px(16), px(8))
        }
        val back = android.widget.ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_arrow_back)
            setColorFilter(androidx.core.content.ContextCompat.getColor(ctx, R.color.on_surface))
            background = null
            contentDescription = getString(R.string.ao_detail_close)
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(back, android.widget.LinearLayout.LayoutParams(px(48), px(48)))
        header.addView(text(item.code, 18f, R.color.on_surface, bold = true))

        val page = column().apply {
            fitsSystemWindows = true
            setBackgroundColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.surface_container_low))
        }
        page.addView(header, full())
        page.addView(android.widget.ScrollView(ctx).apply { addView(body) }, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))

        dialog.setContentView(page)
        detailPage?.dismiss()
        detailPage = dialog
        dialog.show()
        dialog.window?.setLayout(-1, -1)
    }

    /** Foto bukti selayar penuh; ketuk untuk menutup. */
    private fun showPhoto(bitmap: android.graphics.Bitmap) {
        val dialog = android.app.Dialog(requireContext(), android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.setContentView(android.widget.ImageView(requireContext()).apply {
            setImageBitmap(bitmap)
            setOnClickListener { dialog.dismiss() }
        })
        dialog.show()
    }

    // ---------- Aksi ----------

    private fun showSortMenu(anchor: View) {
        PopupMenu(requireContext(), anchor).apply {
            Sort.values().forEach { menu.add(0, it.ordinal, it.ordinal, it.label) }
            setOnMenuItemClickListener { menuItem ->
                sort = Sort.values()[menuItem.itemId]
                render()
                true
            }
            show()
        }
    }

    private fun confirmVerify(item: AdminBooking) {
        // Pop up bukti pembayaran dulu; admin memilih Valid / Tolak / Batal.
        ProofDialog.show(
            fragment = this, item = item, penalty = false,
            onVerify = { execute(R.string.ad_done_verify) { AdminRepository.verifyPayment(item.booking.bookingId) } },
            onReject = { confirmReject(item) }
        )
    }

    private fun confirmVerifyPenalty(item: AdminBooking) {
        ProofDialog.show(
            fragment = this, item = item, penalty = true,
            onVerify = { execute(R.string.ad_done_verify_penalty) { AdminRepository.verifyPenaltyPayment(item.booking.bookingId) } },
            onReject = { confirmRejectPenalty(item) }
        )
    }

    private fun confirmRejectPenalty(item: AdminBooking) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ad_confirm_reject_penalty_title)
            .setMessage(R.string.ad_confirm_reject_penalty_msg)
            .setNegativeButton(R.string.ad_cancel, null)
            .setPositiveButton(R.string.ad_confirm_yes) { _, _ ->
                execute(R.string.ad_done_reject_penalty) { AdminRepository.rejectPenaltyPayment(item.booking.bookingId) }
            }
            .show()
    }

    private fun confirmReject(item: AdminBooking) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ad_confirm_reject_title)
            .setMessage(R.string.ad_confirm_reject_msg)
            .setNegativeButton(R.string.ad_cancel, null)
            .setPositiveButton(R.string.ad_confirm_yes) { _, _ ->
                execute(R.string.ad_done_reject) { AdminRepository.rejectPayment(item.booking.bookingId) }
            }
            .show()
    }

    private fun confirmSimple(
        title: Int, message: Int, item: AdminBooking, done: Int, block: suspend () -> Unit
    ) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(getString(message, item.code))
            .setNegativeButton(R.string.ad_cancel, null)
            .setPositiveButton(R.string.ad_confirm_yes) { _, _ -> execute(done, block) }
            .show()
    }

    /** Buka layar Pengembalian (hitung denda, deposit, tanda tangan) untuk pesanan ini. */
    private fun openCheckIn(item: AdminBooking) {
        findNavController().navigate(
            R.id.action_global_checkin,
            Bundle().apply { putString("bookingId", item.booking.bookingId) }
        )
    }

    /** Buka layar Serah Terima (inspeksi + tanda tangan) untuk pesanan ini. */
    private fun openHandover(item: AdminBooking) {
        findNavController().navigate(
            R.id.action_global_handover,
            Bundle().apply { putString("bookingId", item.booking.bookingId) }
        )
    }

    /** Buka layar Tugaskan Driver untuk pesanan ini. */
    private fun pickDriver(item: AdminBooking) {
        findNavController().navigate(
            R.id.action_global_assign_driver,
            Bundle().apply { putString("bookingId", item.booking.bookingId) }
        )
    }

    private fun execute(done: Int, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                block()
                toast(getString(done))
                load(spinner = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(friendlyError(e))
            } finally {
                busy = false
            }
        }
    }

    private fun toast(text: String) {
        context?.let { Toast.makeText(it, text, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        detailPage?.dismiss()
        detailPage = null
        chips.clear()
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        val WIB: ZoneId = ZoneId.of("Asia/Jakarta")
        val ID: Locale = Locale("id", "ID")
        val SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", ID)
        val LONG_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", ID)
        val HOUR_MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM, HH:mm", ID)
        val PAID = setOf(
            OrderStatus.CONFIRMED, OrderStatus.ONGOING, OrderStatus.PENALTY_DUE, OrderStatus.COMPLETED
        )
    }
}

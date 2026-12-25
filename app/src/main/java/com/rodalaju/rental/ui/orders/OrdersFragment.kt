package com.rodalaju.rental.ui.orders

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.OrderItem
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.OrderStatus
import com.rodalaju.rental.data.OrderSummary
import com.rodalaju.rental.data.PaymentInfo
import com.rodalaju.rental.databinding.FragmentOrdersBinding
import com.rodalaju.rental.ui.booking.BookingFormFragment
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.guardPenalty
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.openWhatsApp
import com.rodalaju.rental.ui.main.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Tab Pesanan: Pesanan Aktif (dengan filter status) dan Riwayat Selesai.
 * Data dibaca dari Firestore (bookings milik pengguna + status pembayaran).
 */
class OrdersFragment : Fragment(), OrderActions {

    private enum class Tab { ACTIVE, HISTORY }

    private enum class Chip(val label: Int, val matches: (OrderStatus) -> Boolean) {
        ALL(R.string.orders_chip_all, { true }),
        UNPAID(R.string.orders_chip_unpaid, { it == OrderStatus.WAITING_PAYMENT }),
        ONGOING(R.string.orders_chip_ongoing, { it == OrderStatus.ONGOING }),
        VERIFYING(R.string.orders_chip_verifying, { it == OrderStatus.WAITING_VERIFICATION }),
        CONFIRMED(R.string.orders_chip_confirmed, { it == OrderStatus.CONFIRMED })
    }

    private var _binding: FragmentOrdersBinding? = null
    private val binding get() = _binding!!

    private val adapter = OrderAdapter(this)
    private var tab = Tab.ACTIVE
    private var chip = Chip.ALL
    private var orders: List<OrderItem> = emptyList()
    private var loaded = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentOrdersBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        with(binding) {
            rv.layoutManager = LinearLayoutManager(requireContext())
            rv.adapter = adapter

            tabActive.setOnClickListener { tab = Tab.ACTIVE; renderList() }
            tabHistory.setOnClickListener { tab = Tab.HISTORY; renderList() }
            btnRetry.setOnClickListener { load(silent = false) }
            btnNotification.setOnClickListener {
                findNavController().navigate(R.id.action_global_notifications)
            }
            btnEmptyAction.setOnClickListener {
                (requireActivity() as MainActivity).openTab(R.id.nav_cars)
            }
        }
        renderChips()
        renderList()
        load(silent = false)
    }

    override fun onStart() {
        super.onStart()
        // Kembali dari Detail / Pembayaran: segarkan diam-diam agar status terbaru tampil.
        if (loaded) load(silent = true)
    }

    // ---------- Muat data ----------

    private fun load(silent: Boolean) {
        if (!silent) {
            binding.errorBox.isVisible = false
            binding.progress.isVisible = true
            binding.emptyBox.isVisible = false
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                orders = OrderRepository.loadMyOrders()
                loaded = true
                binding.progress.isVisible = false
                binding.errorBox.isVisible = false
                renderList()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!silent || !loaded) {
                    binding.progress.isVisible = false
                    binding.tvError.text = friendlyError(e)
                    binding.errorBox.isVisible = true
                    binding.emptyBox.isVisible = false
                    adapter.submit(emptyList())
                }
            }
        }
    }

    // ---------- Tampilan ----------

    private fun renderList() {
        val active = orders.filter { it.status.isActive }
        val history = orders.filter { !it.status.isActive }

        with(binding) {
            tvTabActiveCount.text = active.size.toString()
            tvTabHistoryCount.text = history.size.toString()
            styleTab(tabActive, tvTabActive, tvTabActiveCount, tab == Tab.ACTIVE)
            styleTab(tabHistory, tvTabHistory, tvTabHistoryCount, tab == Tab.HISTORY)
            chipScroll.isVisible = tab == Tab.ACTIVE
        }

        val rows = mutableListOf<OrderRow>()
        if (tab == Tab.ACTIVE) {
            active.filter { chip.matches(it.status) }.forEach { rows += OrderRow.Active(it) }
        } else {
            if (history.isNotEmpty()) rows += OrderRow.Header(history.size)
            history.forEach { rows += OrderRow.History(it) }
        }

        val showEmpty = loaded && rows.isEmpty()
        binding.emptyBox.isVisible = showEmpty && !binding.errorBox.isVisible
        if (showEmpty) {
            binding.tvEmpty.setText(
                when {
                    tab == Tab.HISTORY -> R.string.orders_empty_history
                    chip != Chip.ALL && active.isNotEmpty() -> R.string.orders_empty_filtered
                    else -> R.string.orders_empty_active
                }
            )
            binding.btnEmptyAction.isVisible = tab == Tab.ACTIVE && active.isEmpty()
        }
        if (rows.isNotEmpty()) rows += OrderRow.Help
        adapter.submit(rows)
    }

    private fun styleTab(root: View, label: TextView, count: TextView, selected: Boolean) {
        if (selected) {
            root.setBackgroundResource(R.drawable.bg_round_8)
            root.backgroundTintList = ColorStateList.valueOf(color(R.color.primary))
            label.setTextColor(color(R.color.on_primary))
            count.setBackgroundResource(R.drawable.bg_pill_white)
            count.backgroundTintList = ColorStateList.valueOf(color(R.color.secondary_container))
            count.setTextColor(color(R.color.on_secondary_fixed))
        } else {
            root.background = null
            label.setTextColor(color(R.color.on_surface_variant))
            count.setBackgroundResource(R.drawable.bg_pill_white)
            count.backgroundTintList = ColorStateList.valueOf(color(R.color.surface_container_highest))
            count.setTextColor(color(R.color.on_surface_variant))
        }
    }

    private fun renderChips() {
        val row = binding.chipRow
        row.removeAllViews()
        Chip.values().forEach { c ->
            val selected = c == chip
            val view = TextView(requireContext()).apply {
                setText(c.label)
                textSize = 12f
                setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setPadding(dp(14).toInt(), dp(7).toInt(), dp(14).toInt(), dp(7).toInt())
                setBackgroundResource(R.drawable.bg_pill_white)
                backgroundTintList = ColorStateList.valueOf(
                    color(if (selected) R.color.secondary_fixed else R.color.surface_container_lowest)
                )
                setTextColor(color(if (selected) R.color.on_secondary_fixed else R.color.on_surface_variant))
                elevation = dp(1)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8).toInt(); bottomMargin = dp(2).toInt() }
                setOnClickListener {
                    chip = c
                    renderChips()
                    renderList()
                }
            }
            row.addView(view)
        }
    }

    // ---------- Aksi kartu ----------

    private fun snack(message: Int) {
        val bar = Snackbar.make(binding.root, message, Snackbar.LENGTH_SHORT)
        requireActivity().findViewById<View>(R.id.bottomNav)?.takeIf { it.isVisible }?.let { bar.setAnchorView(it) }
        bar.show()
    }

    override fun onCopy(code: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("RodaLaju", code))
        snack(R.string.orders_copied)
    }

    override fun onDetail(item: OrderItem) {
        findNavController().navigate(
            R.id.action_orders_to_detail,
            bundleOf(OrderSummary.BOOKING_ID to item.booking.bookingId)
        )
    }

    /** Lanjutkan pembayaran pesanan yang belum dibayar (data dari Firestore). */
    override fun onPay(item: OrderItem) {
        findNavController().navigate(
            R.id.action_orders_to_payment,
            OrderSummary.fromBooking(item.booking).toBundle()
        )
    }

    /** Denda belum lunas: buka menu pembayaran dalam mode pelunasan denda. */
    override fun onPayPenalty(item: OrderItem) {
        findNavController().navigate(
            R.id.action_orders_to_payment,
            OrderSummary.penaltyBundle(item.booking)
        )
    }

    override fun onContact(item: OrderItem) {
        val driver = item.driverPhone
        val ok = if (driver != null) {
            requireContext().openWhatsApp(driver, getString(R.string.orders_wa_driver_text, item.orderCode))
        } else {
            requireContext().openWhatsApp(PaymentInfo.CS_WHATSAPP, getString(R.string.orders_wa_cs_text, item.orderCode))
        }
        if (!ok) snack(R.string.orders_wa_error)
    }

    override fun onRentAgain(item: OrderItem) {
        if (CarRepository.byId(item.booking.carId) == null) {
            snack(R.string.orders_car_missing)
            return
        }
        guardPenalty {
            findNavController().navigate(
                R.id.action_orders_to_booking_form,
                bundleOf(BookingFormFragment.ARG_CAR_ID to item.booking.carId)
            )
        }
    }

    override fun onReview(item: OrderItem) {
        findNavController().navigate(
            R.id.action_orders_to_review,
            bundleOf(OrderSummary.BOOKING_ID to item.booking.bookingId)
        )
    }

    override fun onHelp() {
        val ok = requireContext().openWhatsApp(
            PaymentInfo.CS_WHATSAPP,
            getString(R.string.orders_wa_cs_text, "-")
        )
        if (!ok) snack(R.string.orders_wa_error)
    }

    override fun onDestroyView() {
        binding.rv.adapter = null
        _binding = null
        super.onDestroyView()
    }
}

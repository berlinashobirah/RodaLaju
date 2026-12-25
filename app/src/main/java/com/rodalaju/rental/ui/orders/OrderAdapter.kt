package com.rodalaju.rental.ui.orders

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.OrderItem
import com.rodalaju.rental.data.OrderStatus
import com.rodalaju.rental.data.RentalRules
import com.rodalaju.rental.databinding.ItemOrderActiveBinding
import com.rodalaju.rental.databinding.ItemOrderHeaderBinding
import com.rodalaju.rental.databinding.ItemOrderHelpBinding
import com.rodalaju.rental.databinding.ItemOrderHistoryBinding
import com.rodalaju.rental.ui.common.toRupiah
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.rodalaju.rental.ui.common.loadCarImageOrClear

/** Baris pada daftar Pesanan. */
sealed interface OrderRow {
    data class Active(val item: OrderItem) : OrderRow
    data class History(val item: OrderItem) : OrderRow
    data class Header(val count: Int) : OrderRow
    object Help : OrderRow
}

interface OrderActions {
    fun onCopy(code: String)
    fun onDetail(item: OrderItem)
    fun onPay(item: OrderItem)
    fun onPayPenalty(item: OrderItem)
    fun onContact(item: OrderItem)
    fun onRentAgain(item: OrderItem)
    fun onReview(item: OrderItem)
    fun onHelp()
}

class OrderAdapter(private val actions: OrderActions) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows: List<OrderRow> = emptyList()
    private val dateFormat = DateTimeFormatter.ofPattern("d MMM", Locale("id", "ID"))

    fun submit(newRows: List<OrderRow>) {
        rows = newRows
        notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size

    override fun getItemViewType(position: Int) = when (rows[position]) {
        is OrderRow.Active -> TYPE_ACTIVE
        is OrderRow.History -> TYPE_HISTORY
        is OrderRow.Header -> TYPE_HEADER
        OrderRow.Help -> TYPE_HELP
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_ACTIVE -> ActiveVH(ItemOrderActiveBinding.inflate(inflater, parent, false))
            TYPE_HISTORY -> HistoryVH(ItemOrderHistoryBinding.inflate(inflater, parent, false))
            TYPE_HEADER -> HeaderVH(ItemOrderHeaderBinding.inflate(inflater, parent, false))
            else -> HelpVH(ItemOrderHelpBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is OrderRow.Active -> (holder as ActiveVH).bind(row.item)
            is OrderRow.History -> (holder as HistoryVH).bind(row.item)
            is OrderRow.Header -> (holder as HeaderVH).bind(row.count)
            OrderRow.Help -> (holder as HelpVH).bind()
        }
    }

    private fun View.color(id: Int) = ContextCompat.getColor(context, id)

    // ---------- Pesanan aktif ----------
    private inner class ActiveVH(private val b: ItemOrderActiveBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: OrderItem) = with(b) {
            val booking = item.booking
            val ctx = root.context
            val car = CarRepository.byId(booking.carId)

            tvOrderCode.text = item.orderCode
            btnCopy.setOnClickListener { actions.onCopy(item.orderCode) }

            val st = OrderUi.style(item.status)
            statusPill.backgroundTintList = ColorStateList.valueOf(root.color(st.bg))
            statusDot.backgroundTintList = ColorStateList.valueOf(root.color(st.fg))
            tvStatus.setText(st.label)
            tvStatus.setTextColor(root.color(st.fg))

            carImage.loadCarImageOrClear(car?.image)
            tvCarFuel.text = car?.fuel.orEmpty()
            tvCarFuel.isVisible = !car?.fuel.isNullOrBlank()
            tvService.setText(if (booking.selfDrive) R.string.service_self else R.string.service_driver)
            tvYear.text = car?.let { "• ${it.year}" }.orEmpty()
            tvCarName.text = car?.name ?: booking.carName
            tvTransmission.text = car?.transmission.orEmpty()

            tvDuration.text = ctx.getString(R.string.orders_duration_days, booking.price.days)
            tvPeriod.text = ctx.getString(
                R.string.orders_period,
                booking.pickupDate.format(dateFormat),
                booking.returnDate.format(dateFormat),
                RentalRules.timeText(booking.pickupTime),
                RentalRules.timeText(booking.returnTime)
            )

            driverBox.isVisible = item.driverName != null
            tvDriverName.text = item.driverName.orEmpty()

            tvPrice.text = booking.total.toRupiah()
            tvPriceDays.text = ctx.getString(R.string.orders_per_days, booking.price.days)

            val pay = OrderUi.payStyle(item)
            payPill.backgroundTintList = ColorStateList.valueOf(root.color(pay.bg))
            tvPay.setText(pay.label)
            tvPay.setTextColor(root.color(pay.fg))
            icPay.isVisible = pay.showCheck
            icPay.imageTintList = ColorStateList.valueOf(root.color(pay.fg))

            // Belum dibayar: kiri = detail, kanan = lanjut bayar. Selain itu: kiri = hubungi, kanan = detail.
            if (item.status == OrderStatus.WAITING_PAYMENT) {
                icLeft.isVisible = false
                tvLeft.setText(R.string.orders_detail)
                btnLeft.setOnClickListener { actions.onDetail(item) }
                tvRight.setText(R.string.orders_pay_now)
                btnRight.setOnClickListener { actions.onPay(item) }
            } else if (item.status == OrderStatus.PENALTY_DUE && !item.penaltyAwaitingVerification) {
                // Denda belum lunas (atau bukti ditolak): kanan = bayar denda.
                icLeft.isVisible = false
                tvLeft.setText(R.string.orders_detail)
                btnLeft.setOnClickListener { actions.onDetail(item) }
                tvRight.setText(R.string.orders_pay_penalty)
                btnRight.setOnClickListener { actions.onPayPenalty(item) }
            } else {
                icLeft.isVisible = true
                tvLeft.setText(if (item.driverPhone != null) R.string.orders_contact_driver else R.string.orders_contact_cs)
                btnLeft.setOnClickListener { actions.onContact(item) }
                tvRight.setText(R.string.orders_detail)
                btnRight.setOnClickListener { actions.onDetail(item) }
            }
            root.setOnClickListener { actions.onDetail(item) }
        }
    }

    // ---------- Riwayat ----------
    private inner class HistoryVH(private val b: ItemOrderHistoryBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: OrderItem) = with(b) {
            val booking = item.booking
            val ctx = root.context
            val car = CarRepository.byId(booking.carId)

            tvOrderCode.text = item.orderCode
            val st = OrderUi.style(item.status)
            statusPill.backgroundTintList = ColorStateList.valueOf(root.color(R.color.surface_container_highest))
            tvStatus.setText(st.label)
            tvStatus.setTextColor(root.color(st.fg))
            icStatus.imageTintList = ColorStateList.valueOf(root.color(st.fg))

            carImage.loadCarImageOrClear(car?.image)
            tvCarName.text = car?.name ?: booking.carName
            tvDates.text = ctx.getString(
                R.string.orders_period_short,
                booking.pickupDate.format(dateFormat),
                booking.returnDate.format(dateFormat) + " " + booking.returnDate.year
            )
            tvPrice.text = booking.total.toRupiah()
            tvService.setText(if (booking.selfDrive) R.string.service_self else R.string.service_driver)

            btnRentAgain.setOnClickListener { actions.onRentAgain(item) }
            btnReview.isVisible = item.status == OrderStatus.COMPLETED
            btnReview.setOnClickListener { actions.onReview(item) }
            root.setOnClickListener { actions.onDetail(item) }
        }
    }

    private inner class HeaderVH(private val b: ItemOrderHeaderBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(count: Int) {
            b.tvHeaderCount.text = b.root.context.getString(R.string.orders_history_count, count)
        }
    }

    private inner class HelpVH(private val b: ItemOrderHelpBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind() {
            b.btnHelpAction.setOnClickListener { actions.onHelp() }
        }
    }

    private companion object {
        const val TYPE_ACTIVE = 0
        const val TYPE_HISTORY = 1
        const val TYPE_HEADER = 2
        const val TYPE_HELP = 3
    }
}

package com.rodalaju.rental.ui.notifications

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AppNotification
import com.rodalaju.rental.data.NotifCategory
import com.rodalaju.rental.data.NotifIcon
import com.rodalaju.rental.databinding.ItemNotificationBinding
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class NotificationRow(val item: AppNotification, val read: Boolean)

class NotificationAdapter(private val onClick: (AppNotification) -> Unit) :
    RecyclerView.Adapter<NotificationAdapter.VH>() {

    private var rows: List<NotificationRow> = emptyList()

    fun submit(newRows: List<NotificationRow>) {
        rows = newRows
        notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemNotificationBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(rows[position])

    inner class VH(private val b: ItemNotificationBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: NotificationRow) = with(b) {
            val ctx = root.context
            val n = row.item
            fun color(id: Int) = ContextCompat.getColor(ctx, id)

            // Warna ikon per kategori
            val (box, fg) = when (n.category) {
                NotifCategory.TRANSACTION -> R.color.secondary_fixed to R.color.on_secondary_fixed
                NotifCategory.REMINDER -> R.color.primary_fixed to R.color.on_primary_fixed
                NotifCategory.PROMO -> R.color.secondary_container to R.color.on_secondary_container
            }
            iconBox.backgroundTintList = ColorStateList.valueOf(color(box))
            icType.setImageResource(
                when (n.icon) {
                    NotifIcon.CAR -> R.drawable.ic_directions_car
                    NotifIcon.TIMER -> R.drawable.ic_schedule
                    NotifIcon.STAR -> R.drawable.ic_star
                    NotifIcon.SHIELD -> R.drawable.ic_verified_user
                    NotifIcon.INFO -> R.drawable.ic_info
                }
            )
            icType.imageTintList = ColorStateList.valueOf(color(fg))

            tvTitle.text = n.title
            tvTitle.setTypeface(null, if (row.read) Typeface.NORMAL else Typeface.BOLD)
            tvBody.text = n.body
            tvBody.isVisible = n.body.isNotBlank()
            tvPill.isVisible = n.pill != null
            tvPill.text = n.pill.orEmpty()
            tvTime.text = timeAgo(ctx, n.timeMillis)

            unreadDot.isVisible = !row.read
            root.elevation = if (row.read) 0f else ctx.resources.displayMetrics.density * 3
            root.alpha = if (row.read) 0.8f else 1f
            root.setOnClickListener { onClick(n) }
        }
    }

    companion object {
        private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale("id", "ID"))
            .withZone(ZoneId.of("Asia/Jakarta"))

        /** "10 menit yang lalu", "Kemarin", "3 hari yang lalu", atau tanggal bila sudah lama. */
        fun timeAgo(ctx: Context, millis: Long, now: Long = System.currentTimeMillis()): String {
            val minutes = (now - millis) / 60_000
            return when {
                minutes < 0 -> ctx.getString(R.string.nf_time_future)
                minutes < 1 -> ctx.getString(R.string.nf_time_now)
                minutes < 60 -> ctx.getString(R.string.nf_time_minutes, minutes.toInt())
                minutes < 24 * 60 -> ctx.getString(R.string.nf_time_hours, (minutes / 60).toInt())
                minutes < 48 * 60 -> ctx.getString(R.string.nf_time_yesterday)
                minutes < 7 * 24 * 60 -> ctx.getString(R.string.nf_time_days, (minutes / (24 * 60)).toInt())
                else -> DATE.format(Instant.ofEpochMilli(millis))
            }
        }
    }
}

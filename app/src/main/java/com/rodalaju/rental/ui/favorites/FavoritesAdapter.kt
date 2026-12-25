package com.rodalaju.rental.ui.favorites

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.rodalaju.rental.R
import com.rodalaju.rental.data.Car
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.databinding.ItemFavoriteCarBinding
import com.rodalaju.rental.databinding.ItemFavoriteFooterBinding
import com.rodalaju.rental.ui.common.toRupiah
import java.util.Locale
import com.rodalaju.rental.ui.common.loadCarImage

/** Baris pada grid Favorit: kartu mobil atau banner ajakan di bagian bawah. */
sealed interface FavoriteRow {
    data class Item(val car: Car) : FavoriteRow
    object Footer : FavoriteRow
}

interface FavoriteActions {
    /** Hati ditekan: hapus dari favorit. */
    fun onUnfavorite(car: Car)

    /** Tombol Sewa (mobil tersedia) / Detail (tidak tersedia). */
    fun onAction(car: Car)

    fun onOpen(car: Car)
    fun onExplore()
}

class FavoritesAdapter(private val actions: FavoriteActions) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows: List<FavoriteRow> = emptyList()

    fun submit(newRows: List<FavoriteRow>) {
        rows = newRows
        notifyDataSetChanged()
    }

    /** Banner memenuhi dua kolom. */
    fun isFooter(position: Int) = rows.getOrNull(position) is FavoriteRow.Footer

    override fun getItemCount() = rows.size

    override fun getItemViewType(position: Int) = if (rows[position] is FavoriteRow.Footer) TYPE_FOOTER else TYPE_CAR

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_FOOTER) {
            FooterVH(ItemFavoriteFooterBinding.inflate(inflater, parent, false))
        } else {
            CarVH(ItemFavoriteCarBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is FavoriteRow.Item -> (holder as CarVH).bind(row.car)
            FavoriteRow.Footer -> (holder as FooterVH).bind()
        }
    }

    private inner class CarVH(private val b: ItemFavoriteCarBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(car: Car) = with(b) {
            val ctx = root.context
            fun color(id: Int) = ContextCompat.getColor(ctx, id)

            carImage.loadCarImage(car.image)
            tvRating.text = String.format(Locale("id", "ID"), "%.1f", car.rating)

            if (car.available) {
                tvStatus.setText(R.string.status_available)
                statusDot.setBackgroundResource(R.drawable.bg_status_green)
            } else {
                tvStatus.text = ctx.getString(R.string.status_rented, car.availableNote)
                statusDot.setBackgroundResource(R.drawable.bg_status_amber)
            }

            tvCategory.text = car.badgeLabel.ifBlank { car.category }
            tvName.text = car.name
            tvVariant.text = car.variant.ifBlank { car.subtitle }
            tvTransmission.text = car.transmission
            tvSeats.text = ctx.getString(R.string.fav_seats, car.seats)
            tvPrice.text = car.pricePerDay.toRupiah()

            // Tersedia: Sewa (kuning). Tidak tersedia: Detail (biru tua).
            if (car.available) {
                tvAction.setText(R.string.fav_rent)
                icAction.setImageResource(R.drawable.ic_arrow_forward)
                btnAction.backgroundTintList = ColorStateList.valueOf(color(R.color.secondary_container))
                tvAction.setTextColor(color(R.color.on_secondary_container))
                icAction.imageTintList = ColorStateList.valueOf(color(R.color.on_secondary_container))
            } else {
                tvAction.setText(R.string.fav_detail)
                icAction.setImageResource(R.drawable.ic_info)
                btnAction.backgroundTintList = ColorStateList.valueOf(color(R.color.primary_container))
                tvAction.setTextColor(color(R.color.on_primary))
                icAction.imageTintList = ColorStateList.valueOf(color(R.color.on_primary))
            }

            btnAction.setOnClickListener { actions.onAction(car) }
            btnHeart.setOnClickListener { actions.onUnfavorite(car) }
            root.setOnClickListener { actions.onOpen(car) }
        }
    }

    private inner class FooterVH(private val b: ItemFavoriteFooterBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind() {
            b.tvBannerText.text = b.root.context.getString(R.string.fav_banner_text, CarRepository.cars.size)
            b.btnBannerCta.setOnClickListener { actions.onExplore() }
        }
    }

    private companion object {
        const val TYPE_CAR = 0
        const val TYPE_FOOTER = 1
    }
}

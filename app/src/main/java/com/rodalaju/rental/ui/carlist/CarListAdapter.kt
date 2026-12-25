package com.rodalaju.rental.ui.carlist

import com.rodalaju.rental.data.UserLocation
import android.content.res.ColorStateList
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.rodalaju.rental.R
import com.rodalaju.rental.data.Car
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.NoteStyle
import com.rodalaju.rental.databinding.ItemCarListBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.loadCarImage
import java.util.Locale

class CarListAdapter(
    private val onActionClick: (Car) -> Unit
) : ListAdapter<Car, CarListAdapter.VH>(DIFF) {

    /** Hanya item yang berubah yang digambar ulang (bukan seluruh daftar). */
    fun submit(newItems: List<Car>, onCommitted: (() -> Unit)? = null) =
        submitList(newItems, onCommitted)

    inner class VH(val binding: ItemCarListBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemCarListBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val car = getItem(position)
        val ctx = holder.binding.root.context

        with(holder.binding) {
            carImage.loadCarImage(car.image)
            // Unit yang sedang disewa tampil agak pudar
            carImage.colorFilter = if (car.available) null else {
                ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.35f) })
            }

            // Status
            if (car.available) {
                statusText.setText(R.string.status_available)
                statusDot.setBackgroundResource(R.drawable.bg_status_green)
            } else {
                statusText.text = ctx.getString(R.string.status_rented, car.availableNote)
                statusDot.setBackgroundResource(R.drawable.bg_status_amber)
            }

            tvOverlay.text = car.overlayTag
            tvName.text = car.name
            tvSubtitle.text = car.subtitle
            tvRating.text = car.rating.toString()
            tvReviews.text = "(${car.reviews})"

            spec1Text.text = car.transmission
            spec2Text.text = ctx.getString(R.string.car_seats, car.seats)
            spec3Text.text = car.fuel
            spec4Icon.setImageResource(car.lastSpecIcon)
            spec4Text.text = car.lastSpec

            val km = UserLocation.distanceKmTo(car)
            tvLocation.text = if (km == null) car.location
            else String.format(Locale("id", "ID"), "%s (%.1f km)", car.location, km)
            tvHost.text = car.hostLabel
            hostIcon.visibility = if (car.hostVerified) android.view.View.VISIBLE else android.view.View.GONE
            tvHost.setTextColor(ctx.color(if (car.hostVerified) R.color.primary else R.color.secondary))

            tvPrice.text = String.format(Locale("id", "ID"), "Rp %,d", car.pricePerDay)
            tvPriceNote.text = car.priceNote
            tvPriceNote.setTextColor(
                ctx.color(if (car.priceNoteStyle == NoteStyle.GREEN) R.color.status_green_text else R.color.outline)
            )

            // Tombol aksi: tersedia -> "Pesan Sekarang" (amber), tidak -> "Lihat Detail" (navy)
            if (car.available) {
                actionText.setText(R.string.list_order_now)
                actionIcon.setImageResource(R.drawable.ic_arrow_forward)
                ViewCompat.setBackgroundTintList(btnAction, ColorStateList.valueOf(ctx.color(R.color.secondary_container)))
                actionText.setTextColor(ctx.color(R.color.on_secondary_container))
                ImageViewCompat.setImageTintList(actionIcon, ColorStateList.valueOf(ctx.color(R.color.on_secondary_container)))
            } else {
                actionText.setText(R.string.list_view_detail)
                actionIcon.setImageResource(R.drawable.ic_visibility)
                ViewCompat.setBackgroundTintList(btnAction, ColorStateList.valueOf(ctx.color(R.color.primary_container)))
                actionText.setTextColor(ctx.color(R.color.on_primary))
                ImageViewCompat.setImageTintList(actionIcon, ColorStateList.valueOf(ctx.color(R.color.on_primary)))
            }
            btnAction.setOnClickListener { onActionClick(car) }

            renderFavorite(holder, CarRepository.isFavorite(car.id))
            btnFavorite.setOnClickListener {
                renderFavorite(holder, CarRepository.toggleFavorite(car.id))
            }
        }
    }

    private fun renderFavorite(holder: VH, favorite: Boolean) {
        val ctx = holder.binding.root.context
        holder.binding.ivFavorite.setImageResource(
            if (favorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        )
        val tint = ctx.color(if (favorite) R.color.error else R.color.outline)
        ImageViewCompat.setImageTintList(holder.binding.ivFavorite, ColorStateList.valueOf(tint))
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<Car>() {
            override fun areItemsTheSame(a: Car, b: Car) = a.id == b.id
            override fun areContentsTheSame(a: Car, b: Car) = a == b
        }
    }
}

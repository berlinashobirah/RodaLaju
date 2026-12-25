package com.rodalaju.rental.ui.home

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.rodalaju.rental.R
import com.rodalaju.rental.data.BadgeStyle
import com.rodalaju.rental.data.Car
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.databinding.ItemCarBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.loadCarImage
import java.util.Locale

class CarAdapter(
    private val onRentClick: (Car) -> Unit
) : ListAdapter<Car, CarAdapter.CarViewHolder>(DIFF) {

    /** Hanya item yang berubah yang digambar ulang (bukan seluruh daftar). */
    fun submit(newItems: List<Car>) = submitList(newItems)

    inner class CarViewHolder(val binding: ItemCarBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CarViewHolder =
        CarViewHolder(ItemCarBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: CarViewHolder, position: Int) {
        val car = getItem(position)
        val ctx = holder.binding.root.context

        with(holder.binding) {
            carImage.loadCarImage(car.image)

            // Badge: gelap (Terlaris) / amber (Premium)
            badgeIcon.setImageResource(car.badgeIcon)
            badgeText.text = car.badgeLabel
            val (bg, fg) = if (car.badgeStyle == BadgeStyle.DARK) {
                R.color.primary_container to R.color.on_primary
            } else {
                R.color.secondary_fixed to R.color.on_secondary_fixed
            }
            ViewCompat.setBackgroundTintList(badgeContainer, ColorStateList.valueOf(ctx.color(bg)))
            badgeText.setTextColor(ctx.color(fg))
            ImageViewCompat.setImageTintList(badgeIcon, ColorStateList.valueOf(ctx.color(fg)))

            tvName.text = car.name
            tvYear.text = ctx.getString(R.string.car_year, car.year)
            tvRating.text = car.rating.toString()
            tvReviews.text = ctx.getString(R.string.car_reviews, car.reviews)
            tvTransmission.text = car.transmissionLong
            tvSeats.text = ctx.getString(R.string.car_seats, car.seats)
            tvFuel.text = car.fuel
            tvPrice.text = String.format(Locale("id", "ID"), "Rp %,d", car.pricePerDay)

            renderFavorite(holder, CarRepository.isFavorite(car.id))
            btnFavorite.setOnClickListener {
                renderFavorite(holder, CarRepository.toggleFavorite(car.id))
            }
            btnRent.setOnClickListener { onRentClick(car) }
        }
    }

    private fun renderFavorite(holder: CarViewHolder, favorite: Boolean) {
        val ctx = holder.binding.root.context
        holder.binding.ivFavorite.setImageResource(
            if (favorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        )
        val tint = ctx.color(if (favorite) R.color.error else R.color.on_surface)
        ImageViewCompat.setImageTintList(holder.binding.ivFavorite, ColorStateList.valueOf(tint))
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<Car>() {
            override fun areItemsTheSame(a: Car, b: Car) = a.id == b.id
            override fun areContentsTheSame(a: Car, b: Car) = a == b
        }
    }
}

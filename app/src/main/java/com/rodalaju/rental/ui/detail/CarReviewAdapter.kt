package com.rodalaju.rental.ui.detail

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.rodalaju.rental.data.CarReview
import com.rodalaju.rental.databinding.ItemDriverReviewBinding
import com.rodalaju.rental.ui.common.initialsOf
import com.rodalaju.rental.ui.common.relativeTimeLabel
import com.rodalaju.rental.ui.common.showReviewPhotos
import com.rodalaju.rental.ui.common.starsText

/** Daftar ulasan mobil. Memakai ulang kartu item_driver_review (tampilannya sama). */
class CarReviewAdapter : ListAdapter<CarReview, CarReviewAdapter.VH>(DIFF) {

    class VH(val binding: ItemDriverReviewBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemDriverReviewBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val r = getItem(position)
        val ctx = holder.binding.root.context
        with(holder.binding) {
            tvInitials.text = initialsOf(r.author)
            tvReviewer.text = r.author
            val sub = listOfNotNull(
                r.createdAtMillis?.let { ctx.relativeTimeLabel(it) },
                r.tags.take(2).joinToString(" • ").ifEmpty { null }
            ).joinToString(" • ")
            tvReviewSub.text = sub
            tvReviewSub.isVisible = sub.isNotEmpty()
            tvStars.text = starsText(r.rating)
            tvReviewText.isVisible = r.text.isNotBlank()
            tvReviewText.text = "“${r.text}”"
            photoRow.showReviewPhotos(r.photos)
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<CarReview>() {
            override fun areItemsTheSame(a: CarReview, b: CarReview) = a.id == b.id
            override fun areContentsTheSame(a: CarReview, b: CarReview) = a == b
        }
    }
}

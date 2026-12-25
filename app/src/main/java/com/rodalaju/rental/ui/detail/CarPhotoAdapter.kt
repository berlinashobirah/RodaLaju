package com.rodalaju.rental.ui.detail

import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import com.rodalaju.rental.data.CarImage
import com.rodalaju.rental.ui.common.loadCarImage

class CarPhotoAdapter(private val photos: List<CarImage>) : RecyclerView.Adapter<CarPhotoAdapter.Holder>() {
    class Holder(val image: ImageView) : RecyclerView.ViewHolder(image)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        ImageView(parent.context).apply {
            layoutParams = ViewGroup.LayoutParams(-1, -1)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
    )

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.image.loadCarImage(photos[position])

    override fun getItemCount() = photos.size
}

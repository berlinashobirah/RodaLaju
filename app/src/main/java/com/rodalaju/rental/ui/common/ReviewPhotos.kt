package com.rodalaju.rental.ui.common

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.isVisible
import com.rodalaju.rental.R
import kotlin.math.roundToInt

/** Decode satu foto Base64; diperkecil sampai sisi terpanjang <= [maxSide] agar hemat memori. */
private fun decodeReviewPhoto(base64: String, maxSide: Int): Bitmap? = runCatching {
    val bytes = Base64.decode(base64, Base64.DEFAULT)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}.getOrNull()

/** Isi baris thumbnail foto ulasan. Baris disembunyikan bila tidak ada foto. */
fun LinearLayout.showReviewPhotos(photos: List<String>) {
    removeAllViews() // penting: kartu RecyclerView dipakai ulang
    val density = resources.displayMetrics.density
    val size = (72 * density).roundToInt()
    val gap = (8 * density).roundToInt()

    photos.forEach { photo ->
        val thumb = decodeReviewPhoto(photo, size * 2) ?: return@forEach
        val image = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = gap }
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundResource(R.drawable.bg_round_8)
            clipToOutline = true
            contentDescription = "Foto ulasan"
            setImageBitmap(thumb)
            setOnClickListener { openReviewPhoto(photo) }
        }
        addView(image)
    }
    isVisible = childCount > 0
}

/** Foto ditampilkan penuh; ketuk untuk menutup. */
private fun LinearLayout.openReviewPhoto(photo: String) {
    val full = decodeReviewPhoto(photo, 1600) ?: return
    val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
    val image = ImageView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setBackgroundColor(Color.BLACK)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "Foto ulasan"
        setImageBitmap(full)
        setOnClickListener { dialog.dismiss() }
    }
    dialog.setContentView(image)
    dialog.show()
}

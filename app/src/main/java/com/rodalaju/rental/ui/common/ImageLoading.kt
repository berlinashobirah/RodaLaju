package com.rodalaju.rental.ui.common

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.widget.ImageView
import com.rodalaju.rental.data.CarImage
import java.nio.ByteBuffer
import coil.dispose
import coil.imageLoader
import coil.load
import coil.request.ImageRequest
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CarRepository

/** Memuat foto mobil (JPEG dari Firestore) dengan Coil; decode di thread latar dan di-cache. */
fun ImageView.loadCarImage(image: CarImage) {
    load(image.bytes?.let { ByteBuffer.wrap(it) }) {
        memoryCacheKey(image.key)
        placeholder(ColorDrawable(context.color(R.color.surface_container)))
        fallback(ColorDrawable(context.color(R.color.surface_container)))
        crossfade(false)
    }
}

/** Untuk item yang mobilnya bisa tidak ditemukan. */
fun ImageView.loadCarImageOrClear(image: CarImage?) {
    if (image != null) {
        loadCarImage(image)
    } else {
        dispose()
        setImageDrawable(null)
    }
}

/**
 * Memanaskan cache gambar di latar belakang (panggil setelah daftar mobil dimuat): foto mobil populer + beberapa pertama dimuat lebih
 * dulu (mis. tepat setelah login / splash selesai memuat data), sehingga Beranda & Mobil
 * tampil dengan gambar yang sudah siap. Aman dipanggil berulang (yang sudah di cache dilewati).
 */
fun prefetchCarImages(context: Context, count: Int = 12) {
    val app = context.applicationContext
    val loader = app.imageLoader
    CarRepository.cars
        .sortedByDescending { it.popular }
        .take(count)
        .forEach { car ->
            val bytes = car.image.bytes ?: return@forEach
            loader.enqueue(
                ImageRequest.Builder(app).data(ByteBuffer.wrap(bytes))
                    .memoryCacheKey(car.image.key).size(960, 540).build()
            )
        }
}

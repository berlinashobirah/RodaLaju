package com.rodalaju.rental.ui.common

import android.content.Context
import android.view.View
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import java.util.WeakHashMap

fun Context.dp(value: Int): Float = value * resources.displayMetrics.density

fun Context.color(@ColorRes res: Int): Int = ContextCompat.getColor(this, res)

/** Versi singkat untuk dipakai langsung di dalam Fragment. */
fun Fragment.color(@ColorRes res: Int): Int = requireContext().color(res)

fun Fragment.dp(value: Int): Float = requireContext().dp(value)

private val pendingHide = WeakHashMap<View, Runnable>()

/**
 * Menampilkan view sebagai "toast" kustom: fade-in, tahan [durationMs], lalu fade-out.
 * [fromTranslationY] = arah masuk (negatif = dari atas, positif = dari bawah).
 */
fun View.showTemporarily(fromTranslationY: Float, durationMs: Long = 2800L) {
    pendingHide.remove(this)?.let { removeCallbacks(it) }
    animate().cancel()
    visibility = View.VISIBLE
    alpha = 0f
    translationY = fromTranslationY
    animate().alpha(1f).translationY(0f).setDuration(300L).start()

    val hide = Runnable {
        animate().alpha(0f).translationY(fromTranslationY).setDuration(300L)
            .withEndAction { visibility = View.INVISIBLE }
            .start()
    }
    pendingHide[this] = hide
    postDelayed(hide, durationMs)
}

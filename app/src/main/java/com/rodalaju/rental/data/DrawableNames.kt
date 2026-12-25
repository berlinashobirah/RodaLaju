package com.rodalaju.rental.data

import com.rodalaju.rental.R

/**
 * Menerjemahkan NAMA drawable yang tersimpan di Firestore (mis. "car_01", "ic_bolt")
 * menjadi id resource. Foto mobil tetap berada di res/drawable-nodpi; database hanya
 * menyimpan namanya, jadi tidak perlu Firebase Storage.
 */
object DrawableNames {

    private val cache = HashMap<String, Int?>()

    /** @return id resource drawable bernama [name], atau [fallback] bila tidak ada. */
    fun resOf(name: String?, fallback: Int): Int {
        if (name.isNullOrBlank()) return fallback
        val found = cache.getOrPut(name) {
            runCatching { R.drawable::class.java.getField(name).getInt(null) }.getOrNull()
        }
        return found ?: fallback
    }
}

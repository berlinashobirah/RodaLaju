package com.rodalaju.rental.ui.common

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/** Hanya angka, awalan 0 diganti 62 (08123... -> 628123...). */
fun normalizePhone(phone: String): String {
    val digits = phone.filter { it.isDigit() }
    return if (digits.startsWith("0")) "62" + digits.drop(1) else digits
}

/**
 * Buka chat WhatsApp ke [phone] dengan pesan awal [text].
 * Nomor boleh berformat 08xx (diubah ke 62xx) atau 62xx. @return false jika WhatsApp/peramban tidak ada.
 */
fun Context.openWhatsApp(phone: String, text: String): Boolean {
    val digits = normalizePhone(phone)
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits?text=" + Uri.encode(text)))
    if (this !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}

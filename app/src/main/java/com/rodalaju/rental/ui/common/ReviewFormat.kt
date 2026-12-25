package com.rodalaju.rental.ui.common

import android.content.Context
import com.rodalaju.rental.R
import java.time.Duration
import java.time.Instant

/** Inisial 1-2 huruf dari nama (untuk avatar bulat di kartu ulasan). */
fun initialsOf(name: String): String =
    name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2)
        .joinToString("") { it.first().uppercase() }.ifEmpty { "?" }

/** "Hari ini" / "3 hari lalu" / "2 minggu lalu" / "4 bulan lalu". */
fun Context.relativeTimeLabel(millis: Long): String {
    val days = Duration.between(Instant.ofEpochMilli(millis), Instant.now()).toDays().toInt()
    return when {
        days < 1 -> getString(R.string.dp_time_today)
        days < 7 -> getString(R.string.dp_time_days, days)
        days < 30 -> getString(R.string.dp_time_weeks, days / 7)
        else -> getString(R.string.dp_time_months, days / 30)
    }
}

fun starsText(rating: Int): String = "★".repeat(rating.coerceIn(0, 5)) + "☆".repeat(5 - rating.coerceIn(0, 5))

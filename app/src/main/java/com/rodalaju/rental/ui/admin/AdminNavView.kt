package com.rodalaju.rental.ui.admin

import android.content.Context
import android.util.AttributeSet
import com.google.android.material.bottomnavigation.BottomNavigationView

/** Navigasi bawah admin dengan 6 menu (bawaan Material hanya 5). */
class AdminNavView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    BottomNavigationView(context, attrs) {
    override fun getMaxItemCount(): Int = 6
}

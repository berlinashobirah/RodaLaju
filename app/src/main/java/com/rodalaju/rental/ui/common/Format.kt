package com.rodalaju.rental.ui.common

import java.util.Locale

private val ID = Locale("id", "ID")

/** 1300000 -> "Rp 1.300.000" */
fun Long.toRupiah(): String = String.format(ID, "Rp %,d", this)

/** 325000 -> "-Rp 325.000" */
fun Long.toNegativeRupiah(): String = "-" + toRupiah()

/** 500000 -> "Rp 500rb" */
fun Long.toRupiahShort(): String = "Rp ${this / 1000}rb"

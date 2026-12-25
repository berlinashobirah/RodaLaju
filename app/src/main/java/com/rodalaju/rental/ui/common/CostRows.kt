package com.rodalaju.rental.ui.common

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import com.rodalaju.rental.R
import com.rodalaju.rental.data.DeliveryPricing
import com.rodalaju.rental.data.PriceBreakdown
import com.rodalaju.rental.data.PricingPolicy
import com.rodalaju.rental.databinding.ItemCostRowBinding

/**
 * Mengisi baris rincian biaya (sewa, sopir, luar kota, antar, promo) dari satu sumber,
 * dipakai Form Pemesanan, Pembayaran, dan Pesanan Berhasil agar label & angkanya sama.
 *
 * @param pendingDelivery true bila pengantaran dipilih tetapi jarak belum dicek.
 */
fun ViewGroup.fillCostRows(
    b: PriceBreakdown,
    pendingDelivery: Boolean = false
) {
    removeAllViews()
    val inflater = LayoutInflater.from(context)
    fun row(label: String, value: String, valueColor: Int = R.color.on_surface) {
        val r = ItemCostRowBinding.inflate(inflater, this, false)
        r.costLabel.text = label
        r.costValue.text = value
        r.costValue.setTextColor(ContextCompat.getColor(context, valueColor))
        addView(r.root)
    }

    row(context.getString(R.string.cost_rent, b.days, b.pricePerDay.toRupiah()), b.rent.toRupiah())
    if (b.driverFee > 0) {
        row(
            context.getString(R.string.cost_driver, b.days, (b.driverFee / b.days).toRupiah()),
            b.driverFee.toRupiah()
        )
    }
    if (b.outOfTownFee > 0) {
        row(
            context.getString(R.string.cost_out_of_town, PricingPolicy.OUT_OF_TOWN_PERCENT),
            b.outOfTownFee.toRupiah()
        )
    }
    val km = b.deliveryKm
    when {
        km != null -> row(
            context.getString(
                R.string.cost_delivery_km,
                DeliveryPricing.billedKm(km),
                DeliveryPricing.FEE_PER_KM.toRupiah()
            ),
            b.deliveryFee.toRupiah()
        )
        pendingDelivery -> row(
            context.getString(R.string.cost_delivery_pending),
            context.getString(R.string.cost_pending_value)
        )
        b.deliveryFee > 0 -> row(context.getString(R.string.cost_delivery), b.deliveryFee.toRupiah())
    }
    b.voucherCode?.let {
        row(context.getString(R.string.cost_promo, it), b.discount.toNegativeRupiah(), R.color.secondary)
    }
}

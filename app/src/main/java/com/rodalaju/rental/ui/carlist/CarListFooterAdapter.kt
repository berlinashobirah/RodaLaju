package com.rodalaju.rental.ui.carlist

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.rodalaju.rental.databinding.ItemCarListFooterBinding

/** Satu item di ujung daftar: pesan "tidak ada hasil" (bila kosong) + banner bantuan. */
class CarListFooterAdapter(
    private val onChatClick: () -> Unit
) : RecyclerView.Adapter<CarListFooterAdapter.VH>() {

    var showEmpty: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                notifyItemChanged(0)
            }
        }

    class VH(val binding: ItemCarListFooterBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemCarListFooterBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount(): Int = 1

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.binding.emptyState.visibility = if (showEmpty) View.VISIBLE else View.GONE
        holder.binding.btnChatCs.setOnClickListener { onChatClick() }
    }
}

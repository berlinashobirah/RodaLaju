package com.rodalaju.rental.ui.notifications

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AppNotification
import com.rodalaju.rental.data.NotifCategory
import com.rodalaju.rental.data.NotificationRepository
import com.rodalaju.rental.data.NotificationStore
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.OrderSummary
import com.rodalaju.rental.databinding.FragmentNotificationsBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.friendlyError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 19. Notifikasi (code_9572d9.html). Sumber: perubahan status & pengingat pengembalian yang dihitung dari
 * pesanan, serta pengumuman/promo admin (koleksi announcements). Status "dibaca" disimpan di perangkat.
 */
class NotificationsFragment : Fragment() {

    private var _binding: FragmentNotificationsBinding? = null
    private val binding get() = _binding!!

    private val adapter = NotificationAdapter { onTap(it) }
    private var items: List<AppNotification> = emptyList()
    private var readIds: MutableSet<String> = mutableSetOf()
    private var filter: NotifCategory? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentNotificationsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        with(binding) {
            rv.layoutManager = LinearLayoutManager(requireContext())
            rv.adapter = adapter
            btnBack.setOnClickListener { findNavController().popBackStack() }
            btnRetry.setOnClickListener { load() }
            btnMarkAll.setOnClickListener { markAllRead() }
        }
        renderChips()
        load()
    }

    // ---------- Muat ----------

    private fun load() {
        binding.errorBox.isVisible = false
        binding.emptyBox.isVisible = false
        binding.progress.isVisible = true
        val ctx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                items = coroutineScope {
                    val orders = async { runCatching { OrderRepository.loadMyOrders() } }
                    val announcements = async { runCatching { NotificationRepository.loadAnnouncements() } }
                    val o = orders.await()
                    val a = announcements.await()
                    // Gagal total hanya jika dua sumber sama-sama gagal.
                    if (o.isFailure && a.isFailure) throw (o.exceptionOrNull() ?: Exception())
                    val derived = o.getOrNull()
                        ?.let { NotificationFactory.fromOrders(ctx, it, System.currentTimeMillis()) }
                        .orEmpty()
                    (derived + a.getOrNull().orEmpty()).sortedByDescending { it.timeMillis }
                }
                readIds = NotificationStore.readIds(ctx).toMutableSet()
                binding.progress.isVisible = false
                render()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.progress.isVisible = false
                binding.tvError.text = friendlyError(e)
                binding.errorBox.isVisible = true
            }
        }
    }

    // ---------- Tampilan ----------

    private fun render() {
        val unread = items.count { it.id !in readIds }
        with(binding) {
            tvNew.isVisible = unread > 0
            tvNew.text = getString(R.string.nf_new, unread)
            btnMarkAll.isEnabled = unread > 0
            btnMarkAll.alpha = if (unread > 0) 1f else 0.4f
        }
        val shown = items.filter { filter == null || it.category == filter }
        adapter.submit(shown.map { NotificationRow(it, it.id in readIds) })
        binding.emptyBox.isVisible = shown.isEmpty() && !binding.progress.isVisible
    }

    private fun renderChips() {
        val row = binding.chipRow
        row.removeAllViews()
        val options = listOf<Pair<NotifCategory?, Int>>(
            null to R.string.nf_chip_all,
            NotifCategory.TRANSACTION to R.string.nf_chip_transaction,
            NotifCategory.REMINDER to R.string.nf_chip_reminder,
            NotifCategory.PROMO to R.string.nf_chip_promo
        )
        options.forEach { (category, label) ->
            val selected = category == filter
            row.addView(TextView(requireContext()).apply {
                setText(label)
                textSize = 12f
                setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setPadding(dp(14).toInt(), dp(7).toInt(), dp(14).toInt(), dp(7).toInt())
                setBackgroundResource(R.drawable.bg_pill_white)
                backgroundTintList = ColorStateList.valueOf(
                    color(if (selected) R.color.secondary_container else R.color.surface_container)
                )
                setTextColor(color(if (selected) R.color.on_secondary_container else R.color.on_surface_variant))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8).toInt() }
                setOnClickListener {
                    filter = category
                    renderChips()
                    render()
                }
            })
        }
    }

    // ---------- Aksi ----------

    private fun markRead(ids: Collection<String>) {
        NotificationStore.markRead(requireContext(), ids)
        readIds.addAll(ids)
    }

    private fun markAllRead() {
        markRead(items.map { it.id })
        render()
    }

    private fun onTap(n: AppNotification) {
        markRead(listOf(n.id))
        render()
        when {
            n.code != null -> {
                val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("RodaLaju", n.code))
                Snackbar.make(binding.root, getString(R.string.nf_code_copied, n.code), Snackbar.LENGTH_SHORT).show()
            }
            n.bookingId != null -> findNavController().navigate(
                R.id.action_notifications_to_detail,
                bundleOf(OrderSummary.BOOKING_ID to n.bookingId)
            )
        }
    }

    override fun onDestroyView() {
        binding.rv.adapter = null
        _binding = null
        super.onDestroyView()
    }
}

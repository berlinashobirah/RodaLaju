package com.rodalaju.rental.ui.booking

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import android.graphics.BitmapFactory
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.rodalaju.rental.R
import com.rodalaju.rental.data.DriverProfile
import com.rodalaju.rental.data.DriverReview
import com.rodalaju.rental.data.OrderDetail
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.OrderSummary
import com.rodalaju.rental.data.orderCodeFor
import com.rodalaju.rental.databinding.FragmentDriverProfileBinding
import com.rodalaju.rental.databinding.ItemDriverBadgeBinding
import com.rodalaju.rental.databinding.ItemDriverReviewBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.normalizePhone
import com.rodalaju.rental.ui.common.openWhatsApp
import com.rodalaju.rental.ui.common.showTemporarily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 15. Profil Driver (code_3a7197.html). Data dari Firestore: drivers/{driverId} (+ ulasan) dan pesanan
 * (untuk nomor HP, yang baru tampil setelah pesanan Dikonfirmasi). Bagian yang kosong disembunyikan.
 */
class DriverProfileFragment : Fragment() {

    private var _binding: FragmentDriverProfileBinding? = null
    private val binding get() = _binding!!

    private var bookingId: String? = null
    private var driverId: String? = null
    private var profile: DriverProfile? = null
    private var detail: OrderDetail? = null
    private var reviews: List<DriverReview> = emptyList()
    private var showAllReviews = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentDriverProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bookingId = requireArguments().getString(OrderSummary.BOOKING_ID)
        driverId = requireArguments().getString(ARG_DRIVER_ID)
        if (bookingId == null || driverId == null) {
            findNavController().popBackStack()
            return
        }
        with(binding) {
            btnBack.setOnClickListener { findNavController().popBackStack() }
            btnRetry.setOnClickListener { load() }
            btnContact.setOnClickListener { showContactOptions() }
            btnReplace.setOnClickListener { askReplacement() }
            tvReviewsAll.setOnClickListener { loadAllReviews() }
        }
        load()
    }

    // ---------- Muat dari Firestore ----------

    private fun load() {
        val bId = bookingId ?: return
        val dId = driverId ?: return
        binding.errorBox.isVisible = false
        binding.progress.isVisible = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val p = OrderRepository.loadDriver(dId)
                val d = runCatching { OrderRepository.loadDetail(bId) }.getOrNull()
                val r = OrderRepository.loadDriverReviews(dId, REVIEW_PREVIEW)
                profile = p
                detail = d
                reviews = r
                binding.progress.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                binding.bottomBar.isVisible = true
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

    private fun loadAllReviews() {
        val dId = driverId ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val before = reviews.size
            val all = OrderRepository.loadDriverReviews(dId, REVIEW_ALL)
            if (_binding == null) return@launch
            showAllReviews = true
            reviews = all
            render()
            if (all.size <= before) showToast(getString(R.string.dp_reviews_all_shown))
        }
    }

    // ---------- Tampilan ----------

    private fun render() {
        val p = profile ?: return
        renderHero(p)
        renderSpecs(p)
        renderVerification(p)
        renderAbout(p)
        renderReviews(p)
        renderActions()
    }

    private fun renderHero(p: DriverProfile) = with(binding) {
        tvName.text = p.name
        val ageCity = listOfNotNull(p.age?.let { getString(R.string.dp_age, it) }, p.city).joinToString(" • ")
        tvAgeCity.text = ageCity
        tvAgeCity.isVisible = ageCity.isNotEmpty()

        ratingBox.isVisible = p.rating != null
        p.rating?.let { tvRating.text = String.format(Locale("id", "ID"), "%.2f", it) }
        tvTrips.isVisible = p.tripsCompleted != null
        p.tripsCompleted?.let { tvTrips.text = getString(R.string.dp_trips, it) }

        val photo = p.photo?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        imgPhoto.isVisible = photo != null
        imgPhotoPlaceholder.isVisible = photo == null
        imgPhoto.setImageBitmap(photo)
    }

    private fun renderSpecs(p: DriverProfile) = with(binding) {
        specExp.isVisible = p.experienceYears != null
        p.experienceYears?.let { tvExp.text = getString(R.string.dp_exp_value, it) }
        specSpecialty.isVisible = p.specialty != null
        tvSpecialty.text = p.specialty.orEmpty()
        specRow.isVisible = specExp.isVisible || specSpecialty.isVisible
    }

    private fun renderVerification(p: DriverProfile) {
        val list = binding.verifyList
        list.removeAllViews()
        var count = 0
        fun add(icon: Int, title: String, sub: String, right: String? = null) {
            val row = ItemDriverBadgeBinding.inflate(layoutInflater, list, false)
            row.icBadge.setImageResource(icon)
            row.tvBadgeTitle.text = title
            row.tvBadgeSub.text = sub
            row.tvBadgeRight.isVisible = right != null
            row.tvBadgeRight.text = right.orEmpty()
            list.addView(row.root)
            count++
        }

        var simActive = false
        if (p.simVerified) {
            val type = p.simType ?: "A"
            val expired = p.simExpiry?.isBefore(LocalDate.now()) == true
            simActive = !expired
            add(
                R.drawable.ic_badge,
                getString(if (expired) R.string.dp_sim_expired else R.string.dp_sim_title, type),
                getString(R.string.dp_sim_sub),
                p.simExpiry?.let { getString(R.string.dp_sim_until, it.year) }
            )
        }
        if (p.skckVerified) {
            add(R.drawable.ic_verified_user, getString(R.string.dp_skck_title), getString(R.string.dp_skck_sub))
        }
        p.certificates.forEach { add(R.drawable.ic_check_circle, it, getString(R.string.dp_cert_sub)) }

        binding.verifyCard.isVisible = count > 0
        binding.tvVerifyFull.isVisible = simActive && p.skckVerified
    }

    private fun renderAbout(p: DriverProfile) = with(binding) {
        tvBio.isVisible = p.bio != null
        tvBio.text = p.bio?.let { "“$it”" }.orEmpty()
        tvLangTitle.isVisible = p.languages.isNotEmpty()
        fillChips(chipsLang, p.languages, highlighted = false)
        tvRouteTitle.isVisible = p.routes.isNotEmpty()
        fillChips(chipsRoute, p.routes, highlighted = true)
        aboutCard.isVisible = p.bio != null || p.languages.isNotEmpty() || p.routes.isNotEmpty()
    }

    private fun fillChips(group: ChipGroup, items: List<String>, highlighted: Boolean) {
        group.removeAllViews()
        group.isVisible = items.isNotEmpty()
        items.forEach { label ->
            group.addView(TextView(requireContext()).apply {
                text = label
                textSize = 12f
                setPadding(dp(12).toInt(), dp(6).toInt(), dp(12).toInt(), dp(6).toInt())
                setBackgroundResource(R.drawable.bg_pill_white)
                backgroundTintList = ColorStateList.valueOf(
                    color(if (highlighted) R.color.secondary_fixed else R.color.surface_container)
                )
                setTextColor(color(if (highlighted) R.color.on_secondary_fixed else R.color.on_surface))
            })
        }
    }

    private fun renderReviews(p: DriverProfile) {
        val list = binding.reviewList
        list.removeAllViews()
        reviews.forEach { r ->
            val row = ItemDriverReviewBinding.inflate(layoutInflater, list, false)
            row.tvInitials.text = initials(r.author)
            row.tvReviewer.text = r.author
            val sub = listOfNotNull(r.carName, r.createdAtMillis?.let(::relativeTime)).joinToString(" • ")
            row.tvReviewSub.text = sub
            row.tvReviewSub.isVisible = sub.isNotEmpty()
            row.tvStars.text = "★".repeat(r.rating) + "☆".repeat(5 - r.rating)
            row.tvReviewText.isVisible = r.text.isNotBlank()
            row.tvReviewText.text = "“${r.text}”"
            // Di daftar teks dipotong; ketuk kartu untuk membaca ulasan lengkap.
            row.tvReviewText.maxLines = 3
            row.tvReviewText.ellipsize = android.text.TextUtils.TruncateAt.END
            row.root.setOnClickListener { showReviewDetail(r) }
            list.addView(row.root)
        }
        binding.tvReviewsEmpty.isVisible = reviews.isEmpty()
        // Jumlah di drivers/{id}.reviewCount bisa lebih besar dari ulasan yang benar-benar tersimpan;
        // tampilkan angka yang paling besar, dan tautan muncul selama mungkin masih ada ulasan lain.
        val total = maxOf(p.reviewCount ?: 0, reviews.size)
        binding.tvReviewsAll.isVisible = reviews.isNotEmpty() && !showAllReviews &&
            (total > reviews.size || reviews.size >= REVIEW_PREVIEW.toInt())
        binding.tvReviewsAll.text = getString(R.string.dp_reviews_all, total)
    }

    /** Ulasan lengkap (teks tidak dipotong), bintang, mobil, tanggal, dan label pujian. */
    private fun showReviewDetail(r: DriverReview) {
        val date = r.createdAtMillis?.let {
            Instant.ofEpochMilli(it).atZone(ZoneId.of("Asia/Jakarta"))
                .format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("id", "ID")))
        }
        val meta = listOfNotNull(r.carName, date).joinToString(" • ")
        val body = buildString {
            append("★".repeat(r.rating)).append("☆".repeat(5 - r.rating)).append("  ").append(r.rating).append("/5")
            if (meta.isNotEmpty()) append("\n").append(meta)
            if (r.text.isNotBlank()) append("\n\n“").append(r.text).append("”")
            if (r.tags.isNotEmpty()) append("\n\n").append(getString(R.string.dp_review_tags)).append(" ").append(r.tags.joinToString(", "))
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(r.author)
            .setMessage(body)
            .setPositiveButton(R.string.dp_review_close, null)
            .show()
    }

    /** Kontak hanya setelah pesanan Dikonfirmasi; ganti driver selama pesanan belum selesai / batal. */
    private fun renderActions() = with(binding) {
        val d = detail
        val raw = d?.booking?.rawStatus
        val confirmed = raw == "confirmed" || raw == "ongoing" || raw == "penalty_due"
        val terminal = raw == "completed" || raw == "cancelled" || raw == "rejected" || raw == "expired"
        btnContact.isVisible = confirmed && d?.extras?.driverPhone != null
        tvContactLocked.isVisible = d != null && !confirmed && !terminal
        btnReplace.isVisible = d != null && !terminal
    }

    private fun initials(name: String): String =
        name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2)
            .joinToString("") { it.first().uppercase() }.ifEmpty { "?" }

    private fun relativeTime(millis: Long): String {
        val days = Duration.between(Instant.ofEpochMilli(millis), Instant.now()).toDays().toInt()
        return when {
            days < 1 -> getString(R.string.dp_time_today)
            days < 7 -> getString(R.string.dp_time_days, days)
            days < 30 -> getString(R.string.dp_time_weeks, days / 7)
            else -> getString(R.string.dp_time_months, days / 30)
        }
    }

    // ---------- Aksi ----------

    private fun showToast(message: String) {
        binding.tvToast.text = message
        binding.toast.showTemporarily(fromTranslationY = dp(8), durationMs = 2200L)
    }

    /** Pilihan telepon / WhatsApp; nomor ditampilkan disamarkan. */
    private fun showContactOptions() {
        val d = detail ?: return
        val p = profile ?: return
        val phone = d.extras.driverPhone ?: return
        val digits = normalizePhone(phone)
        val masked = "+" + digits.dropLast(4) + "XXXX"
        val shortName = p.nickname ?: p.name
        val items = arrayOf(
            getString(R.string.dp_call, masked),
            getString(R.string.dp_whatsapp, masked)
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.dp_contact_title, shortName))
            .setItems(items) { _, which ->
                if (which == 0) {
                    try {
                        startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:+$digits")))
                    } catch (e: ActivityNotFoundException) {
                        showToast(getString(R.string.dp_call_error))
                    }
                } else {
                    val code = orderCodeFor(d.booking, null)
                    val text = getString(R.string.dp_wa_text, shortName, code)
                    if (!requireContext().openWhatsApp(phone, text)) {
                        showToast(getString(R.string.orders_wa_error))
                    }
                }
            }
            .show()
    }

    /** Permintaan ganti driver dikirim ke admin (disimpan di Firestore); keputusan tetap di admin. */
    private fun askReplacement() {
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            hint = getString(R.string.dp_replace_hint)
            minLines = 2
            maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val box = FrameLayout(ctx).apply {
            val side = dp(20).toInt()
            setPadding(side, dp(8).toInt(), side, 0)
            addView(
                input,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.dp_replace_title)
            .setMessage(R.string.dp_replace_msg)
            .setView(box)
            .setNegativeButton(R.string.dp_replace_cancel, null)
            .setPositiveButton(R.string.dp_replace_send) { _, _ -> sendReplacement(input.text.toString().trim()) }
            .show()
    }

    private fun sendReplacement(reason: String) {
        val bId = bookingId ?: return
        if (_binding == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (OrderRepository.hasDriverReplacementRequest(bId)) {
                    showToast(getString(R.string.dp_replace_exists))
                    return@launch
                }
                OrderRepository.requestDriverReplacement(bId, driverId, reason)
                showToast(getString(R.string.dp_replace_done))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(friendlyError(e))
            }
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        /** Kunci argumen: id dokumen drivers/{id}. */
        const val ARG_DRIVER_ID = "driverId"
        private const val REVIEW_PREVIEW = 3L
        private const val REVIEW_ALL = 30L
    }
}

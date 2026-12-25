package com.rodalaju.rental.ui.booking

import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.chip.ChipGroup
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.DriverProfile
import com.rodalaju.rental.data.OrderDetail
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.OrderSummary
import com.rodalaju.rental.data.REVIEW_MAX_CHARS
import com.rodalaju.rental.data.REVIEW_MAX_PHOTOS
import com.rodalaju.rental.data.REVIEW_PHOTO_MAX_BYTES
import com.rodalaju.rental.data.ReviewForm
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.databinding.FragmentReviewBinding
import com.rodalaju.rental.ui.common.ImageCompressor
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.showTemporarily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.rodalaju.rental.ui.common.loadCarImageOrClear

/**
 * 17. Beri Ulasan (code_c8247c.html). Hanya untuk pesanan yang sudah selesai dan satu kali per pesanan
 * (disimpan di reviews/{bookingId}). Rating driver hanya muncul untuk pesanan dengan driver.
 */
class ReviewFragment : Fragment() {

    private var _binding: FragmentReviewBinding? = null
    private val binding get() = _binding!!

    private var bookingId: String? = null
    private var detail: OrderDetail? = null
    private var driverProfile: DriverProfile? = null
    private var hasDriver = false
    private var sending = false

    private var carRating = 5
    private var driverRating = 5
    private val carTags = linkedSetOf<String>()
    private val driverTags = linkedSetOf<String>()
    private val photos = mutableListOf<ByteArray>()

    private val photoPicker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) addPhoto(uri)
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentReviewBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bookingId = requireArguments().getString(OrderSummary.BOOKING_ID)
        if (bookingId == null) {
            findNavController().popBackStack()
            return
        }
        with(binding) {
            btnBack.setOnClickListener { findNavController().popBackStack() }
            btnRetry.setOnClickListener { load() }
            btnSubmit.setOnClickListener { submit() }
            tvPhotoSub.text = getString(R.string.rv_photo_sub, REVIEW_MAX_PHOTOS)
            etReview.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = updateCounter()
            })
        }
        updateCounter()
        renderCarRating()
        renderDriverRating()
        fillTags(binding.carTags, resources.getStringArray(R.array.rv_car_tags).toList(), carTags)
        fillTags(binding.driverTags, resources.getStringArray(R.array.rv_driver_tags).toList(), driverTags)
        renderPhotos()
        load()
    }

    // ---------- Muat dari Firestore ----------

    private fun load() {
        val id = bookingId ?: return
        binding.errorBox.isVisible = false
        binding.progress.isVisible = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val d = OrderRepository.loadDetail(id)
                val reviewed = OrderRepository.hasReview(id)
                val profile = d.extras.driverId?.let { runCatching { OrderRepository.loadDriver(it) }.getOrNull() }
                detail = d
                driverProfile = profile
                binding.progress.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                render(reviewed)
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

    private fun render(reviewed: Boolean) {
        val d = detail ?: return
        val b = d.booking
        val x = d.extras
        val car = CarRepository.byId(b.carId)

        with(binding) {
            carImage.loadCarImageOrClear(car?.image)
            tvCarName.text = car?.name ?: b.carName
            tvPackage.text = getString(
                R.string.rv_package,
                b.price.days,
                getString(if (b.selfDrive) R.string.service_self else R.string.service_driver)
            )
            val doneDate = x.returnedAtMillis?.let { INSTANT_DATE_FORMAT.format(Instant.ofEpochMilli(it)) }
                ?: b.returnDate.format(DATE_FORMAT)
            tvDonePill.text = getString(R.string.rv_done_pill, doneDate)
        }

        val completed = b.rawStatus == "completed"
        val canReview = completed && !reviewed
        binding.tvState.isVisible = !canReview
        binding.tvState.setText(if (reviewed) R.string.rv_already else R.string.rv_not_completed)
        binding.formContainer.isVisible = canReview
        binding.bottomBar.isVisible = canReview

        hasDriver = !b.selfDrive && x.driverName != null
        binding.driverCard.isVisible = canReview && hasDriver
        if (hasDriver) renderDriverHeader(d)
    }

    private fun renderDriverHeader(d: OrderDetail) = with(binding) {
        val x = d.extras
        val p = driverProfile
        tvDriverName.text = p?.name ?: x.driverName
        val rating = p?.rating ?: x.driverRating
        val trips = p?.tripsCompleted ?: x.driverTrips
        tvDriverSub.text = when {
            rating != null && trips != null -> getString(
                R.string.rv_driver_sub_rating,
                String.format(Locale("id", "ID"), "%.2f", rating),
                trips
            )
            else -> getString(R.string.rv_driver_sub)
        }
        icDriverVerified.isVisible = p?.simVerified == true && p.skckVerified
        val photo = p?.photo?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        imgDriver.isVisible = photo != null
        imgDriver.setImageBitmap(photo)
    }

    private fun renderCarRating() {
        renderStars(binding.carStars, carRating) { carRating = it; renderCarRating() }
        binding.tvCarScore.text = getString(R.string.rv_score, carRating)
    }

    private fun renderDriverRating() {
        renderStars(binding.driverStars, driverRating) { driverRating = it; renderDriverRating() }
        binding.tvDriverScore.text = getString(R.string.rv_score, driverRating)
    }

    private fun renderStars(container: LinearLayout, rating: Int, onPick: (Int) -> Unit) {
        container.removeAllViews()
        val size = dp(44).toInt()
        val pad = dp(6).toInt()
        for (i in 1..5) {
            container.addView(ImageView(requireContext()).apply {
                setImageResource(R.drawable.ic_star)
                imageTintList = ColorStateList.valueOf(
                    color(if (i <= rating) R.color.secondary_container else R.color.outline_variant)
                )
                setPadding(pad, pad, pad, pad)
                contentDescription = getString(R.string.rv_star_cd, i)
                layoutParams = LinearLayout.LayoutParams(size, size)
                setOnClickListener { onPick(i) }
            })
        }
    }

    /** Chip pilihan (bisa lebih dari satu): terpilih = latar kuning. */
    private fun fillTags(group: ChipGroup, items: List<String>, selected: MutableSet<String>) {
        group.removeAllViews()
        items.forEach { label ->
            val chip = TextView(requireContext()).apply {
                text = label
                textSize = 12f
                setPadding(dp(12).toInt(), dp(7).toInt(), dp(12).toInt(), dp(7).toInt())
                setBackgroundResource(R.drawable.bg_pill_white)
            }
            fun style() {
                val on = label in selected
                chip.backgroundTintList = ColorStateList.valueOf(
                    color(if (on) R.color.secondary_fixed else R.color.surface_container)
                )
                chip.setTextColor(color(if (on) R.color.on_secondary_fixed else R.color.on_surface_variant))
            }
            style()
            chip.setOnClickListener {
                if (!selected.add(label)) selected.remove(label)
                style()
            }
            group.addView(chip)
        }
    }

    private fun updateCounter() {
        val length = _binding?.etReview?.text?.length ?: 0
        _binding?.tvCounter?.text = getString(R.string.rv_counter, length, REVIEW_MAX_CHARS)
    }

    // ---------- Foto ----------

    private fun addPhoto(uri: android.net.Uri) {
        if (photos.size >= REVIEW_MAX_PHOTOS) return
        val ctx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { ImageCompressor.fromUri(ctx, uri, REVIEW_PHOTO_MAX_BYTES, 1280) }.getOrNull()
            }
            if (_binding == null) return@launch
            if (bytes == null) {
                showToast(getString(R.string.rv_photo_error), null)
                return@launch
            }
            photos += bytes
            renderPhotos()
        }
    }

    private fun renderPhotos() {
        val row = binding.photoRow
        row.removeAllViews()
        val ctx = requireContext()
        val size = dp(88).toInt()
        val gap = dp(10).toInt()

        photos.forEachIndexed { index, bytes ->
            val slot = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = gap }
            }
            val image = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_round_12)
                clipToOutline = true
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts))
                contentDescription = null
            }
            slot.addView(image, FrameLayout.LayoutParams(size, size))
            val remove = ImageButton(ctx).apply {
                setBackgroundResource(R.drawable.bg_circle_icon)
                backgroundTintList = ColorStateList.valueOf(color(R.color.surface_container_lowest))
                setImageResource(R.drawable.ic_close)
                imageTintList = ColorStateList.valueOf(color(R.color.on_surface))
                val pad = dp(5).toInt()
                setPadding(pad, pad, pad, pad)
                contentDescription = getString(R.string.rv_photo_remove)
                setOnClickListener {
                    photos.removeAt(index)
                    renderPhotos()
                }
            }
            slot.addView(
                remove,
                FrameLayout.LayoutParams(dp(24).toInt(), dp(24).toInt(), Gravity.TOP or Gravity.END)
                    .apply { setMargins(0, dp(4).toInt(), dp(4).toInt(), 0) }
            )
            row.addView(slot)
        }

        if (photos.size < REVIEW_MAX_PHOTOS) {
            val add = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.bg_card_low_12)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(size, size)
                setOnClickListener { photoPicker.launch("image/*") }
            }
            add.addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_photo_camera)
                imageTintList = ColorStateList.valueOf(color(R.color.primary))
            }, LinearLayout.LayoutParams(dp(24).toInt(), dp(24).toInt()))
            add.addView(TextView(ctx).apply {
                setText(R.string.rv_photo_add)
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(color(R.color.primary))
            })
            row.addView(add)
        }
    }

    // ---------- Kirim ----------

    private fun submit() {
        val d = detail ?: return
        if (sending) return
        sending = true
        with(binding) {
            btnSubmit.isEnabled = false
            tvSubmit.setText(R.string.rv_sending)
        }
        val form = ReviewForm(
            carRating = carRating,
            carTags = carTags.toList(),
            driverRating = if (hasDriver) driverRating else null,
            driverTags = if (hasDriver) driverTags.toList() else emptyList(),
            text = binding.etReview.text.toString().trim(),
            photos = photos.toList()
        )
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                OrderRepository.submitReview(
                    d.booking,
                    if (hasDriver) d.extras.driverId else null,
                    publicName(UserSession.name),
                    form
                )
                binding.btnSubmit.backgroundTintList = ColorStateList.valueOf(color(R.color.primary_container))
                binding.tvSubmit.setText(R.string.rv_sent_button)
                showToast(getString(R.string.rv_sent_title), getString(R.string.rv_sent_sub))
                delay(1800L)
                findNavController().popBackStack()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sending = false
                binding.btnSubmit.isEnabled = true
                binding.tvSubmit.setText(R.string.rv_submit)
                showToast(friendlyError(e), null)
            }
        }
    }

    /** "Rizky Pratama" -> "Rizky P." (nama lengkap tidak ditampilkan ke publik). */
    private fun publicName(full: String): String {
        val parts = full.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            parts.isEmpty() -> "Pelanggan"
            parts.size == 1 -> parts[0]
            else -> "${parts[0]} ${parts[1].first().uppercase()}."
        }
    }

    private fun showToast(title: String, sub: String?) {
        if (_binding == null) return
        binding.tvToastTitle.text = title
        binding.tvToastSub.isVisible = sub != null
        binding.tvToastSub.text = sub.orEmpty()
        binding.successToast.showTemporarily(fromTranslationY = -dp(24), durationMs = 3200L)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale("id", "ID"))
        val INSTANT_DATE_FORMAT: DateTimeFormatter = DATE_FORMAT.withZone(ZoneId.of("Asia/Jakarta"))
    }
}

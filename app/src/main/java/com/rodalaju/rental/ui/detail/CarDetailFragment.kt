package com.rodalaju.rental.ui.detail

import androidx.core.os.bundleOf
import androidx.navigation.fragment.findNavController
import android.view.ViewGroup
import android.view.View
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.core.widget.ImageViewCompat
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CarDetails
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.PaymentInfo
import com.rodalaju.rental.data.ReviewRepository
import com.rodalaju.rental.databinding.FragmentCarDetailBinding
import com.rodalaju.rental.databinding.ItemFacilityBinding
import com.rodalaju.rental.ui.common.guardPenalty
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.initialsOf
import com.rodalaju.rental.ui.common.relativeTimeLabel
import com.rodalaju.rental.ui.common.showReviewPhotos
import com.rodalaju.rental.ui.common.starsText
import com.rodalaju.rental.ui.common.showTemporarily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import com.rodalaju.rental.data.CarImage
import com.rodalaju.rental.data.CarPhotoRepository
import androidx.viewpager2.widget.ViewPager2
import com.rodalaju.rental.ui.common.openWhatsApp

class CarDetailFragment : Fragment() {

    private var _binding: FragmentCarDetailBinding? = null
    private val binding get() = _binding!!
    private var carId = -1

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCarDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    private fun heroPager() = binding.heroImage

    private fun showPhotos(photos: List<CarImage>) {
        if (view == null) return
        heroPager().adapter = CarPhotoAdapter(photos)
        updateCounter(0)
    }

    private fun updateCounter(position: Int) {
        val total = heroPager().adapter?.itemCount ?: 1
        binding.tvPhotoCounter.text = getString(R.string.detail_photo_counter, position + 1, total)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        carId = requireArguments().getInt(ARG_CAR_ID, -1)
        val car = CarRepository.byId(carId)
        val info = CarDetails.of(carId)
        if (car == null || info == null) {
            findNavController().popBackStack()
            return
        }

        val price = String.format(Locale("id", "ID"), "Rp %,d", car.pricePerDay)

        with(binding) {
            btnBack.setOnClickListener { findNavController().navigateUp() }
            btnMore.setOnClickListener { showMoreMenu(car.name) }
            btnAllReviews.setOnClickListener {
                findNavController().navigate(
                    R.id.action_car_detail_to_reviews,
                    bundleOf("carId" to carId)
                )
            }

            showPhotos(listOf(car.image))
            tvNewFleet.text = getString(R.string.detail_new_fleet, car.year)

            tvChip.text = info.chipLabel
            chipIcon.setImageResource(info.chipIcon)
            tvFullName.text = info.fullName
            tvRating.text = car.rating.toString()
            tvReviewCount.text = getString(R.string.detail_reviews_count, car.reviews)
            tvTrips.text = getString(R.string.detail_trips, info.trips)
            tvArea.text = info.area
            tvPrice.text = price
            tvBottomPrice.text = price

            specTransmission.text = info.transmissionDetail
            specCapacity.text = getString(R.string.spec_passengers, car.seats)
            specFuel.text = info.fuelDetail
            specYear.text = getString(R.string.spec_production, car.year)

            tvDesc1.text = info.description1
            tvDesc2.text = info.description2
        }

        heroPager().registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = updateCounter(position)
        })
        viewLifecycleOwner.lifecycleScope.launch {
            // Gagal memuat (mis. offline): sampul tetap tampil.
            val photos = runCatching { CarPhotoRepository.load(carId) }.getOrDefault(emptyList())
            if (photos.isNotEmpty()) showPhotos(photos)
        }
        loadLatestReview()
        inflateFacilities(info.facilities)
        setupTabs()
        setupFavorite()
        setupShare(car.name, price)

        // "Sewa Sekarang": toast singkat lalu lanjut ke Form Pemesanan
        // Ada denda belum lunas -> pemesanan dikunci sementara (dialog arahkan ke pembayaran denda).
        binding.btnBookNow.setOnClickListener {
            binding.btnBookNow.isEnabled = false
            guardPenalty(
                onBlocked = { _binding?.btnBookNow?.isEnabled = true },
                onClear = {
                    binding.bookingToast.showTemporarily(fromTranslationY = -dp(8), durationMs = 1200L)
                    binding.root.postDelayed({
                        if (_binding == null) return@postDelayed   // layar sudah ditutup
                        binding.btnBookNow.isEnabled = true
                        findNavController().navigate(
                            R.id.action_car_detail_to_booking_form,
                            bundleOf("carId" to carId)
                        )
                    }, 800L)
                }
            )
        }
    }

    /** Kartu "Ulasan Penyewa Terakhir": ulasan terbaru yang asli dari Firestore. */
    private fun loadLatestReview() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val all = ReviewRepository.loadCarReviews(carId)
                // Angka rating & jumlah ulasan di atas mengikuti ulasan yang benar-benar ada
                CarRepository.byId(carId)?.let { car ->
                    binding.tvRating.text = car.rating.toString()
                    binding.tvReviewCount.text = getString(R.string.detail_reviews_count, car.reviews)
                }
                val latest = all.firstOrNull()
                if (latest == null) {
                    binding.reviewPreviewCard.isVisible = false
                    binding.tvPreviewEmpty.isVisible = true
                    binding.tvPreviewEmpty.setText(R.string.detail_reviews_none)
                    return@launch
                }
                with(binding) {
                    tvPreviewInitials.text = initialsOf(latest.author)
                    tvPreviewName.text = latest.author
                    val meta = latest.createdAtMillis?.let { requireContext().relativeTimeLabel(it) }
                    tvPreviewMeta.text = meta.orEmpty()
                    tvPreviewMeta.isVisible = !meta.isNullOrEmpty()
                    tvPreviewStars.text = starsText(latest.rating)
                    tvPreviewText.isVisible = latest.text.isNotBlank()
                    tvPreviewText.text = "“${latest.text}”"
                    previewPhotoRow.showReviewPhotos(latest.photos)
                    tvPreviewEmpty.isVisible = false
                    reviewPreviewCard.isVisible = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.tvPreviewEmpty.setText(R.string.detail_reviews_failed)
            }
        }
    }

    private fun inflateFacilities(items: List<com.rodalaju.rental.data.Facility>) {
        binding.facilityContainer.removeAllViews()
        items.forEach { f ->
            val row = ItemFacilityBinding.inflate(LayoutInflater.from(requireContext()), binding.facilityContainer, false)
            row.facilityIcon.setImageResource(f.icon)
            row.facilityTitle.text = f.title
            row.facilityDesc.text = f.desc
            binding.facilityContainer.addView(row.root)
        }
    }

    private fun setupTabs() {
        fun select(desc: Boolean) {
            binding.contentDesc.visibility = if (desc) android.view.View.VISIBLE else android.view.View.GONE
            binding.contentTerms.visibility = if (desc) android.view.View.GONE else android.view.View.VISIBLE
            styleTab(binding.tabDesc, desc)
            styleTab(binding.tabTerms, !desc)
        }
        binding.tabDesc.setOnClickListener { select(true) }
        binding.tabTerms.setOnClickListener { select(false) }
        select(true)
    }

    private fun styleTab(tab: TextView, selected: Boolean) {
        tab.setBackgroundResource(if (selected) R.drawable.bg_mode_selected else 0)
        tab.setTextColor(color(if (selected) R.color.primary else R.color.on_surface_variant))
    }

    private fun setupFavorite() {
        fun render() {
            val fav = CarRepository.isFavorite(carId)
            binding.ivFavorite.setImageResource(if (fav) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
            ImageViewCompat.setImageTintList(
                binding.ivFavorite,
                ColorStateList.valueOf(color(if (fav) R.color.error else R.color.on_surface))
            )
        }
        binding.btnFavorite.setOnClickListener {
            val nowFav = CarRepository.toggleFavorite(carId)
            render()
            Snackbar.make(
                binding.root,
                if (nowFav) R.string.detail_saved else R.string.detail_unsaved,
                Snackbar.LENGTH_SHORT
            ).show()
        }
        render()
    }

    private fun setupShare(name: String, price: String) {
        binding.btnShare.setOnClickListener {
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, getString(R.string.share_text, name, price))
            startActivity(Intent.createChooser(send, getString(R.string.share_chooser)))
        }
    }

    /** Menu titik tiga: pintasan ke aksi yang sudah ada di layar ini + tanya CS lewat WhatsApp. */
    private fun showMoreMenu(carName: String) {
        val menu = PopupMenu(requireContext(), binding.btnMore)
        val fav = CarRepository.isFavorite(carId)
        menu.menu.add(0, MENU_SHARE, 0, R.string.detail_menu_share)
        menu.menu.add(0, MENU_FAVORITE, 1, if (fav) R.string.detail_menu_unfavorite else R.string.detail_menu_favorite)
        menu.menu.add(0, MENU_REVIEWS, 2, R.string.detail_menu_reviews)
        menu.menu.add(0, MENU_CS, 3, R.string.detail_menu_cs)
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_SHARE -> binding.btnShare.performClick()
                MENU_FAVORITE -> binding.btnFavorite.performClick()
                MENU_REVIEWS -> binding.btnAllReviews.performClick()
                MENU_CS -> {
                    val text = getString(R.string.detail_menu_cs_text, carName)
                    if (!requireContext().openWhatsApp(PaymentInfo.CS_WHATSAPP, text)) {
                        Toast.makeText(requireContext(), R.string.detail_menu_cs_error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            true
        }
        menu.show()
    }

    companion object {
        /** Nama argumen di nav_graph.xml */
        const val ARG_CAR_ID = "carId"

        private const val MENU_SHARE = 1
        private const val MENU_FAVORITE = 2
        private const val MENU_REVIEWS = 3
        private const val MENU_CS = 4
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

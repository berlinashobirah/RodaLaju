package com.rodalaju.rental.ui.detail

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.CarReview
import com.rodalaju.rental.data.ReviewRepository
import com.rodalaju.rental.databinding.FragmentCarReviewsBinding
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.starsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/** Semua ulasan penyewa untuk satu mobil (dibuka dari "Lihat Semua" di Detail Mobil). */
class CarReviewsFragment : Fragment() {

    private var _binding: FragmentCarReviewsBinding? = null
    private val binding get() = _binding!!
    private val adapter = CarReviewAdapter()
    private var carId = -1

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCarReviewsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        carId = requireArguments().getInt(ARG_CAR_ID, -1)
        val car = CarRepository.byId(carId)
        if (car == null) {
            findNavController().popBackStack()
            return
        }

        binding.tvCarName.text = car.name
        binding.btnBack.setOnClickListener { findNavController().navigateUp() }
        binding.btnRetry.setOnClickListener { load(force = true) }
        with(binding.rvReviews) {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@CarReviewsFragment.adapter
            setHasFixedSize(true)
        }
        load(force = false)
    }

    private fun load(force: Boolean) {
        showLoading()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val list = ReviewRepository.loadCarReviews(carId, force)
                render(list)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(friendlyError(e))
            }
        }
    }

    private fun showLoading() = with(binding) {
        progress.isVisible = true
        errorState.isVisible = false
        emptyState.isVisible = false
        summaryCard.isVisible = false
        rvReviews.isVisible = false
    }

    private fun showError(message: String) = with(binding) {
        progress.isVisible = false
        errorState.isVisible = true
        tvError.text = message
    }

    private fun render(list: List<CarReview>) = with(binding) {
        progress.isVisible = false
        errorState.isVisible = false
        emptyState.isVisible = list.isEmpty()
        summaryCard.isVisible = list.isNotEmpty()
        rvReviews.isVisible = list.isNotEmpty()
        adapter.submitList(list)
        if (list.isEmpty()) return@with

        val avg = list.map { it.rating }.average()
        tvAverage.text = String.format(Locale("id", "ID"), "%.1f", avg)
        tvAverageStars.text = starsText(avg.roundToInt())
        tvTotal.text = getString(R.string.cr_count, list.size)

        val bars: List<Triple<Int, ProgressBar, TextView>> = listOf(
            Triple(5, bar5, cnt5), Triple(4, bar4, cnt4), Triple(3, bar3, cnt3),
            Triple(2, bar2, cnt2), Triple(1, bar1, cnt1)
        )
        bars.forEach { (star, bar, label) ->
            val n = list.count { it.rating == star }
            bar.progress = n * 100 / list.size
            label.text = n.toString()
        }
    }

    override fun onDestroyView() {
        binding.rvReviews.adapter = null
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val ARG_CAR_ID = "carId"
    }
}

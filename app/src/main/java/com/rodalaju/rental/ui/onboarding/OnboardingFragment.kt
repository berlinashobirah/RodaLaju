package com.rodalaju.rental.ui.onboarding

import androidx.navigation.fragment.findNavController
import android.view.ViewGroup
import android.view.LayoutInflater
import android.os.Bundle
import android.transition.TransitionManager
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import com.rodalaju.rental.R
import com.rodalaju.rental.data.OnboardingSlide
import com.rodalaju.rental.databinding.FragmentOnboardingBinding
import kotlin.math.abs

class OnboardingFragment : Fragment() {

    private var _binding: FragmentOnboardingBinding? = null
    private val binding get() = _binding!!
    private val slides = OnboardingSlide.defaults()
    private lateinit var dots: List<View>
    private var current = 0

    private val swipeDetector by lazy {
        GestureDetector(requireContext(), object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (abs(dx) > abs(dy) * 2 && abs(vx) > 800f) {
                    if (dx < 0) goTo(current + 1) else goTo(current - 1)
                    return true
                }
                return false
            }
        })
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentOnboardingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        dots = listOf(binding.dot1, binding.dot2, binding.dot3)

        binding.primaryBtn.setOnClickListener {
            if (current < slides.lastIndex) goTo(current + 1) else openLogin()
        }
        binding.secondaryBtn.setOnClickListener { openLogin() }
        // "Lewati" melompat ke slide terakhir
        binding.skipBtn.setOnClickListener { goTo(slides.lastIndex) }

        // Geser kiri/kanan untuk pindah slide
        binding.root.setOnTouchListener { _, event ->
            swipeDetector.onTouchEvent(event)
            false
        }

        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (current > 0) {
                        goTo(current - 1)
                    } else {
                        isEnabled = false
                        requireActivity().onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        )

        render(animate = false)
    }

    private fun goTo(index: Int) {
        if (index !in slides.indices || index == current) return
        current = index
        render(animate = true)
    }

    private fun render(animate: Boolean) {
        if (animate) TransitionManager.beginDelayedTransition(binding.slidePanel)
        val s = slides[current]
        with(binding) {
            slideImage.setImageResource(s.image)
            badgeIcon.setImageResource(s.badgeIcon)
            badgeText.setText(s.badgeText)
            pillIcon.setImageResource(s.pillIcon)
            pillText.setText(s.pillText)
            kickerIcon.setImageResource(s.kickerIcon)
            kickerText.setText(s.kicker)
            slideTitle.setText(s.title)
            slideDesc.setText(s.description)

            tile1Icon.setImageResource(s.tiles[0].icon); tile1Label.setText(s.tiles[0].label)
            tile2Icon.setImageResource(s.tiles[1].icon); tile2Label.setText(s.tiles[1].label)
            tile3Icon.setImageResource(s.tiles[2].icon); tile3Label.setText(s.tiles[2].label)

            // Tombol utama: slide terakhir -> "Jelajahi Mobil"
            val last = current == slides.lastIndex
            primaryBtn.setText(if (last) R.string.ob_explore else R.string.ob_next)
            primaryBtn.setIconResource(if (last) R.drawable.ic_search else R.drawable.ic_arrow_forward)
        }

        TransitionManager.beginDelayedTransition(binding.dotsContainer)
        dots.forEachIndexed { index, dot ->
            val active = index == current
            dot.layoutParams = dot.layoutParams.apply {
                width = resources.getDimensionPixelSize(
                    if (active) R.dimen.dot_active_width else R.dimen.dot_inactive_width
                )
            }
            dot.setBackgroundResource(if (active) R.drawable.bg_dot_active else R.drawable.bg_dot_inactive)
        }
    }

    private fun openLogin() {
        findNavController().navigate(R.id.action_onboarding_to_login)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

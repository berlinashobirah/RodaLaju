package com.rodalaju.rental.ui.splash

import android.animation.Animator
import android.animation.ObjectAnimator
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.core.view.WindowCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AppData
import com.rodalaju.rental.data.AuthRepository
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.ui.common.prefetchCarImages
import com.rodalaju.rental.databinding.FragmentSplashBinding
import com.rodalaju.rental.ui.common.color
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Layar awal. Sudah login -> Beranda, belum -> Onboarding (lihat nav_graph.xml). */
class SplashFragment : Fragment() {

    private var _binding: FragmentSplashBinding? = null
    private val binding get() = _binding!!
    private val animators = mutableListOf<Animator>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSplashBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Latar navy gelap: bar sistem ikut warna, ikon status putih
        val window = requireActivity().window
        window.statusBarColor = color(R.color.primary)
        window.navigationBarColor = color(R.color.primary)
        WindowCompat.getInsetsController(window, binding.root).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        // "Sewa Mudah, " putih + "Perjalanan Nyaman" amber
        val first = getString(R.string.splash_tagline_1)
        val second = getString(R.string.splash_tagline_2)
        binding.tvTagline.text = SpannableStringBuilder(first + second).apply {
            setSpan(
                ForegroundColorSpan(color(R.color.secondary_container)),
                first.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }

        pulse(binding.dotLive)
        pulse(binding.logoGlow)
        pulse(binding.tvLoading)

        viewLifecycleOwner.lifecycleScope.launch {
            delay(SPLASH_DELAY_MS)
            route()
        }
    }

    /** Sudah login -> langsung ke Beranda; belum -> Onboarding. */
    private suspend fun route() {
        if (AuthRepository.isLoggedIn) {
            runCatching { AuthRepository.loadProfile() }
            AppData.preload()
            context?.let { prefetchCarImages(it) }   // foto mobil dimuat setelah daftar mobil tersedia
            val nav = findNavController()
            nav.navigate(R.id.action_splash_to_home)
            if (UserSession.role == "admin") nav.navigate(R.id.adminDashboardFragment)
        } else {
            findNavController().navigate(R.id.action_splash_to_onboarding)
        }
    }

    private fun pulse(view: View) {
        ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0.4f).apply {
            duration = 1000L
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
            animators += this
        }
    }

    override fun onDestroyView() {
        animators.forEach { it.cancel() }
        animators.clear()

        // Kembalikan warna bar sistem sesuai tema aplikasi
        activity?.window?.let { window ->
            window.statusBarColor = color(R.color.surface)
            window.navigationBarColor = color(R.color.surface)
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = true
                isAppearanceLightNavigationBars = false
            }
        }
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        const val SPLASH_DELAY_MS = 2800L
    }
}

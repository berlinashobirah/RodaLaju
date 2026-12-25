package com.rodalaju.rental.ui.main

import com.rodalaju.rental.data.UserLocation
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import androidx.navigation.fragment.NavHostFragment
import com.rodalaju.rental.R
import com.rodalaju.rental.databinding.ActivityMainBinding

/**
 * Satu-satunya Activity. Semua layar adalah Fragment yang diatur oleh
 * res/navigation/nav_graph.xml (Navigation Component).
 * Bottom navigation penyewa hanya tampil di 5 tab utama; bottom navigation admin
 * (Dashboard, Mobil, Pesanan, Driver, Pengguna, Laporan) hanya tampil di halaman admin.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var navController: NavController

    private val tabIds = setOf(
        R.id.nav_home, R.id.nav_cars, R.id.nav_orders, R.id.nav_favorites, R.id.nav_profile
    )

    private val adminTabIds = setOf(
        R.id.adminDashboardFragment, R.id.adminCarsFragment, R.id.adminOrdersFragment,
        R.id.adminDriversFragment, R.id.adminMoreFragment, R.id.adminReportsFragment
    )

    /** Layar berisi form: layout menyesuaikan saat keyboard muncul. */
    private val formIds = setOf(R.id.loginFragment, R.id.registerFragment, R.id.bookingFormFragment, R.id.handoverFragment, R.id.checkInFragment)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UserLocation.init(this)   // lokasi pilihan penyewa (Beranda & Daftar Mobil)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val host = supportFragmentManager.findFragmentById(R.id.navHost) as NavHostFragment
        navController = host.navController

        binding.bottomNav.setOnItemSelectedListener { item -> navigateToTab(item.itemId) }
        binding.adminNav.setOnItemSelectedListener { item -> navigateToAdminTab(item.itemId) }

        navController.addOnDestinationChangedListener { _, destination, _ ->
            val isTab = destination.id in tabIds
            binding.bottomNav.visibility = if (isTab) View.VISIBLE else View.GONE
            if (isTab) binding.bottomNav.menu.findItem(destination.id)?.isChecked = true

            val isAdminTab = destination.id in adminTabIds
            binding.adminNav.visibility = if (isAdminTab) View.VISIBLE else View.GONE
            if (isAdminTab) binding.adminNav.menu.findItem(destination.id)?.isChecked = true

            window.setSoftInputMode(
                if (destination.id in formIds) WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                else WindowManager.LayoutParams.SOFT_INPUT_ADJUST_UNSPECIFIED
            )
        }
    }

    private fun navigateToTab(id: Int): Boolean {
        if (navController.currentDestination?.id == id) return true
        val options = NavOptions.Builder()
            .setLaunchSingleTop(true)
            .setRestoreState(true)
            .setPopUpTo(R.id.nav_home, false, true)
            .build()
        return try {
            navController.navigate(id, null, options)
            true
        } catch (e: IllegalArgumentException) {
            false
        }
    }

    /** Pindah antar halaman admin; Dashboard menjadi dasar tumpukan sehingga Kembali selalu keluar dari mode admin. */
    private fun navigateToAdminTab(id: Int): Boolean {
        if (navController.currentDestination?.id == id) return true
        val options = NavOptions.Builder()
            .setLaunchSingleTop(true)
            .setRestoreState(true)
            .setPopUpTo(R.id.adminDashboardFragment, false, true)
            .build()
        return try {
            navController.navigate(id, null, options)
            true
        } catch (e: IllegalArgumentException) {
            false
        }
    }

    /** Pindah tab dari fragment (mis. "Lihat Semua" di Beranda). */
    fun openTab(itemId: Int) {
        binding.bottomNav.selectedItemId = itemId
    }
}

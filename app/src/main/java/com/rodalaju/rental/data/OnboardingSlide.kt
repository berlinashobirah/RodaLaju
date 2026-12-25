package com.rodalaju.rental.data

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.rodalaju.rental.R

/** Tile kecil (ikon + label) di bawah teks slide. */
data class SlideTile(@DrawableRes val icon: Int, @StringRes val label: Int)

/** Data statis (in-memory) slide onboarding. Tanpa database. */
data class OnboardingSlide(
    @DrawableRes val image: Int,
    @DrawableRes val badgeIcon: Int,
    @StringRes val badgeText: Int,
    @DrawableRes val pillIcon: Int,
    @StringRes val pillText: Int,
    @DrawableRes val kickerIcon: Int,
    @StringRes val kicker: Int,
    @StringRes val title: Int,
    @StringRes val description: Int,
    val tiles: List<SlideTile>
) {
    companion object {
        fun defaults(): List<OnboardingSlide> = listOf(
            OnboardingSlide(
                image = R.drawable.car_innova_zenix,
                badgeIcon = R.drawable.ic_verified, badgeText = R.string.ob1_badge,
                pillIcon = R.drawable.ic_verified, pillText = R.string.ob1_pill,
                kickerIcon = R.drawable.ic_directions_car, kicker = R.string.ob1_kicker,
                title = R.string.ob1_title, description = R.string.ob1_desc,
                tiles = listOf(
                    SlideTile(R.drawable.ic_event_seat, R.string.ob1_t1),
                    SlideTile(R.drawable.ic_settings, R.string.ob1_t2),
                    SlideTile(R.drawable.ic_local_gas_station, R.string.ob1_t3)
                )
            ),
            OnboardingSlide(
                image = R.drawable.car_fortuner,
                badgeIcon = R.drawable.ic_bolt, badgeText = R.string.ob2_badge,
                pillIcon = R.drawable.ic_lock, pillText = R.string.ob2_pill,
                kickerIcon = R.drawable.ic_wallet, kicker = R.string.ob2_kicker,
                title = R.string.ob2_title, description = R.string.ob2_desc,
                tiles = listOf(
                    SlideTile(R.drawable.ic_qr_code_scanner, R.string.ob2_t1),
                    SlideTile(R.drawable.ic_receipt_long, R.string.ob2_t2),
                    SlideTile(R.drawable.ic_verified_user, R.string.ob2_t3)
                )
            ),
            OnboardingSlide(
                image = R.drawable.photo_family,
                badgeIcon = R.drawable.ic_star, badgeText = R.string.ob3_badge,
                pillIcon = R.drawable.ic_health_and_safety, pillText = R.string.ob3_pill,
                kickerIcon = R.drawable.ic_smile, kicker = R.string.ob3_kicker,
                title = R.string.ob3_title, description = R.string.ob3_desc,
                tiles = listOf(
                    SlideTile(R.drawable.ic_key, R.string.ob3_t1),
                    SlideTile(R.drawable.ic_badge, R.string.ob3_t2),
                    SlideTile(R.drawable.ic_support_agent, R.string.ob3_t3)
                )
            )
        )
    }
}

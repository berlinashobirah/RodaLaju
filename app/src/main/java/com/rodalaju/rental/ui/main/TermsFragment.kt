package com.rodalaju.rental.ui.main

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.text.HtmlCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.CancellationPolicy
import com.rodalaju.rental.data.DeliveryPricing
import com.rodalaju.rental.data.PaymentInfo
import com.rodalaju.rental.data.PricingPolicy
import com.rodalaju.rental.data.RentalRules
import com.rodalaju.rental.databinding.FragmentTermsBinding
import com.rodalaju.rental.databinding.ItemTermsCardBinding
import com.rodalaju.rental.databinding.ItemTermsLineBinding
import com.rodalaju.rental.databinding.ItemTermsRowBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.openWhatsApp
import com.rodalaju.rental.ui.common.toRupiah

/**
 * 21. Syarat & Ketentuan (code_5950b8.html). Isi mengikuti dokumen perancangan dan memakai konstanta
 * tarif yang sama dengan perhitungan harga, jadi angkanya selalu cocok dengan yang ditagihkan.
 */
class TermsFragment : Fragment() {

    private enum class Mode { SELF, DRIVER }

    private class Section(val icon: Int, val title: Int, val subtitle: String, val build: (LinearLayout) -> Unit)

    private var _binding: FragmentTermsBinding? = null
    private val binding get() = _binding!!
    private var mode = Mode.SELF
    private val expanded = mutableSetOf(0, 1)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentTermsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        with(binding) {
            btnBack.setOnClickListener { findNavController().popBackStack() }
            tabSelf.setOnClickListener { mode = Mode.SELF; refresh() }
            tabDriver.setOnClickListener { mode = Mode.DRIVER; refresh() }
            btnContact.setOnClickListener { contactCs() }
        }
        refresh()
    }

    private fun refresh() {
        renderTabs()
        binding.notice.isVisible = mode == Mode.DRIVER
        rebuildCards()
    }

    // ---------- Tab layanan ----------

    private fun renderTabs() = with(binding) {
        styleTab(tabSelf, icTabSelf, tvTabSelf, mode == Mode.SELF)
        styleTab(tabDriver, icTabDriver, tvTabDriver, mode == Mode.DRIVER)
    }

    private fun styleTab(root: View, icon: android.widget.ImageView, label: TextView, selected: Boolean) {
        if (selected) {
            root.setBackgroundResource(R.drawable.bg_round_8)
            root.backgroundTintList = ColorStateList.valueOf(color(R.color.surface_container_lowest))
            root.elevation = dp(1)
        } else {
            root.background = null
            root.elevation = 0f
        }
        val fg = color(if (selected) R.color.primary else R.color.on_surface_variant)
        icon.imageTintList = ColorStateList.valueOf(fg)
        label.setTextColor(fg)
        label.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
    }

    // ---------- Akordeon ----------

    private fun sections(): List<Section> = listOf(
        // 1. Jaminan (menyesuaikan tab layanan)
        Section(
            R.drawable.ic_badge, R.string.tm_s1_title,
            getString(if (mode == Mode.SELF) R.string.tm_s1_sub_self else R.string.tm_s1_sub_driver)
        ) { body ->
            if (mode == Mode.SELF) {
                body.line(R.string.tm_s1_self_1)
                body.line(R.string.tm_s1_self_2)
                body.callout(R.string.tm_s1_self_alt)
            } else {
                body.line(R.string.tm_s1_driver_1)
                body.line(R.string.tm_s1_driver_2)
                body.line(R.string.tm_s1_driver_3)
            }
        },
        // 2. Biaya & pembayaran
        Section(R.drawable.ic_payments, R.string.tm_s2_title, getString(R.string.tm_s2_sub)) { body ->
            body.rows {
                row(getString(R.string.tm_s2_duration), getString(R.string.tm_s2_duration_value, RentalRules.MAX_DAYS))
                row(
                    getString(R.string.tm_s2_driver_in),
                    getString(R.string.tm_per_day, PricingPolicy.DRIVER_IN_TOWN_PER_DAY.toRupiah())
                )
                row(
                    getString(R.string.tm_s2_driver_out),
                    getString(R.string.tm_per_day, PricingPolicy.DRIVER_OUT_TOWN_PER_DAY.toRupiah())
                )
                row(
                    getString(R.string.tm_s2_out_town),
                    getString(R.string.tm_s2_out_town_value, PricingPolicy.OUT_OF_TOWN_PERCENT)
                )
                row(
                    getString(R.string.tm_s2_delivery),
                    getString(R.string.tm_per_km, DeliveryPricing.FEE_PER_KM.toRupiah())
                )
            }
            body.line(R.string.tm_s2_note)
        },
        // 3. Keterlambatan
        Section(R.drawable.ic_schedule, R.string.tm_s3_title, getString(R.string.tm_s3_sub)) { body ->
            body.rows {
                row(
                    getString(R.string.tm_s3_grace),
                    getString(R.string.tm_s3_grace_value, PricingPolicy.LATE_TOLERANCE_HOURS)
                )
                row(
                    getString(R.string.tm_s3_late),
                    getString(R.string.tm_per_hour, PricingPolicy.LATE_FEE_PER_HOUR.toRupiah())
                )
            }
            body.note(R.string.tm_s3_note)
        },
        // 4. BBM
        Section(R.drawable.ic_directions_car, R.string.tm_s4_title, getString(R.string.tm_s4_sub)) { body ->
            body.line(R.string.tm_s4_line)
            body.rows {
                row(
                    getString(R.string.tm_s4_short),
                    getString(R.string.tm_s4_short_value, PricingPolicy.FUEL_SERVICE_FEE.toRupiah())
                )
                row(
                    getString(R.string.tm_s4_strip),
                    getString(R.string.tm_per_strip, PricingPolicy.FUEL_PER_STRIP.toRupiah())
                )
            }
        },
        // 5. Kebersihan
        Section(R.drawable.ic_verified, R.string.tm_s5_title, getString(R.string.tm_s5_sub)) { body ->
            body.rows {
                row(getString(R.string.tm_s5_light), getString(R.string.tm_s5_light_value))
                row(getString(R.string.tm_s5_stain), PricingPolicy.STAIN_FEE.toRupiah())
            }
        },
        // 6. Kerusakan & kehilangan
        Section(R.drawable.ic_security, R.string.tm_s6_title, getString(R.string.tm_s6_sub)) { body ->
            body.rows {
                row(
                    getString(R.string.tm_s6_scratch),
                    getString(R.string.tm_per_panel, PricingPolicy.SCRATCH_PER_PANEL.toRupiah())
                )
                row(
                    getString(R.string.tm_s6_dent),
                    getString(R.string.tm_s6_dent_value, PricingPolicy.DENT_MIN_PER_PANEL.toRupiah())
                )
                row(getString(R.string.tm_s6_key), PricingPolicy.LOST_KEY.toRupiah())
                row(getString(R.string.tm_s6_stnk), PricingPolicy.LOST_STNK.toRupiah())
                row(getString(R.string.tm_s6_plate), PricingPolicy.LOST_PLATE.toRupiah())
            }
            body.line(R.string.tm_s6_line1)
            body.line(R.string.tm_s6_line2)
            body.line(R.string.tm_s6_line3)
        },
        // 7. Pembatalan
        Section(R.drawable.ic_close, R.string.tm_s7_title, getString(R.string.tm_s7_sub)) { body ->
            body.rows {
                row(
                    getString(R.string.tm_s7_over48),
                    getString(R.string.tm_s7_over48_value, CancellationPolicy.ADMIN_FEE.toRupiah())
                )
                row(getString(R.string.tm_s7_mid), getString(R.string.tm_s7_mid_value))
                row(getString(R.string.tm_s7_under24), getString(R.string.tm_s7_under24_value))
            }
            body.note(R.string.tm_s7_note)
        }
    )

    private fun rebuildCards() {
        val container = binding.cardContainer
        container.removeAllViews()
        sections().forEachIndexed { index, section ->
            val card = ItemTermsCardBinding.inflate(layoutInflater, container, false)
            card.tcIcon.setImageResource(section.icon)
            card.tcTitle.setText(section.title)
            card.tcSub.text = section.subtitle
            section.build(card.tcBody)

            fun showState(animate: Boolean) {
                val open = index in expanded
                card.tcBody.isVisible = open
                val rotation = if (open) 180f else 0f
                if (animate) card.tcChevron.animate().rotation(rotation).setDuration(180L).start()
                else card.tcChevron.rotation = rotation
            }
            showState(animate = false)
            card.tcHeader.setOnClickListener {
                if (index in expanded) expanded.remove(index) else expanded.add(index)
                showState(animate = true)
            }
            container.addView(card.root)
        }
    }

    // ---------- Pembantu isi kartu ----------

    private fun html(res: Int): CharSequence =
        HtmlCompat.fromHtml(getString(res), HtmlCompat.FROM_HTML_MODE_COMPACT)

    /** Poin dengan tanda centang; teks boleh memuat <b>tebal</b>. */
    private fun LinearLayout.line(res: Int) {
        val row = ItemTermsLineBinding.inflate(layoutInflater, this, false)
        row.tvLine.text = html(res)
        addView(row.root)
    }

    /** Kotak penegasan (mis. jaminan alternatif). */
    private fun LinearLayout.callout(res: Int) {
        addView(TextView(requireContext()).apply {
            text = html(res)
            textSize = 13f
            setTextColor(color(R.color.on_surface_variant))
            setBackgroundResource(R.drawable.bg_card_low_12)
            val pad = dp(12).toInt()
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10).toInt() }
        })
    }

    private fun LinearLayout.note(res: Int) {
        addView(TextView(requireContext()).apply {
            setText(res)
            textSize = 12f
            setTextColor(color(R.color.on_surface_variant))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10).toInt() }
        })
    }

    /** Tabel label-nilai di dalam kotak abu-abu bersudut. */
    private fun LinearLayout.rows(fill: LinearLayout.() -> Unit) {
        val box = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card_low_12)
            val pad = dp(12).toInt()
            setPadding(pad, dp(4).toInt(), pad, dp(4).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10).toInt() }
        }
        box.fill()
        addView(box)
    }

    private fun LinearLayout.row(label: String, value: String) {
        val row = ItemTermsRowBinding.inflate(layoutInflater, this, false)
        row.tvLabel.text = label
        row.tvValue.text = value
        addView(row.root)
    }

    // ---------- Kontak ----------

    private fun contactCs() {
        if (!requireContext().openWhatsApp(PaymentInfo.CS_WHATSAPP, getString(R.string.tm_contact_wa_text))) {
            Snackbar.make(binding.root, R.string.tm_wa_error, Snackbar.LENGTH_SHORT).show()
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

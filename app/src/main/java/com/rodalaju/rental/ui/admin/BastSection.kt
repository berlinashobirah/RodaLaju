package com.rodalaju.rental.ui.admin

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.util.Base64
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.rodalaju.rental.R
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Berita Acara Serah Terima (bookings/{id}/handover) dan Pengembalian (bookings/{id}/checkin)
 * pada Detail Pesanan admin. Kartu hanya muncul bila dokumen "info"-nya ada, jadi pesanan yang
 * belum diserahterimakan tidak menampilkan apa-apa. Foto dan tanda tangan (Base64, satu dokumen
 * per gambar) dimuat setelah kartunya tampil; ketuk gambar untuk memperbesar.
 */
object BastSection {

    private val WIB: ZoneId = ZoneId.of("Asia/Jakarta")
    private val WHEN: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale("id", "ID"))

    private val PARTS = listOf(
        "front" to R.string.ho_part_front,
        "right" to R.string.ho_part_right,
        "left" to R.string.ho_part_left,
        "glass" to R.string.ho_part_glass,
        "tires" to R.string.ho_part_tires,
        "interior" to R.string.ho_part_interior
    )

    private val ANGLES = listOf(
        "front" to R.string.ho_angle_front,
        "right" to R.string.ho_angle_right,
        "left" to R.string.ho_angle_left,
        "rear_cabin" to R.string.ho_angle_rear
    )

    /** Menambahkan kartu Berita Acara ke [body] (di bawah kartu yang sudah ada). */
    fun attach(fragment: Fragment, body: LinearLayout, bookingId: String) {
        val ctx = fragment.requireContext()
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            val ui = Ui(ctx)
            val booking = FirebaseFirestore.getInstance().collection("bookings").document(bookingId)
            var failed = false

            suspend fun info(dir: String): DocumentSnapshot? = try {
                booking.collection(dir).document("info").get().await().takeIf { it.exists() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                null
            }

            val handover = info("handover")
            val checkin = info("checkin")

            if (handover != null) renderHandover(ui, body, booking, handover)
            if (checkin != null) renderCheckin(ui, body, booking, checkin)
            if (failed) {
                val card = ui.card(ctx.getString(R.string.bast_failed_title), null)
                card.addView(ui.text(ctx.getString(R.string.bast_failed), 13f, R.color.on_surface_variant), ui.full(8))
                body.addView(card, ui.full(12))
            }
        }
    }

    // ---------- Serah Terima ----------

    private suspend fun renderHandover(ui: Ui, body: LinearLayout, booking: DocumentReference, info: DocumentSnapshot) {
        val ctx = ui.ctx
        val dir = booking.collection("handover")
        val toDriver = info.getString("handoverTo") == "driver"
        val customer = info.getString("customerName").orEmpty()
        val receiver = info.getString("receiverName")?.takeIf { it.isNotBlank() } ?: customer
        val admin = info.getString("adminName").orEmpty()

        val card = ui.card(ctx.getString(R.string.bast_ho_title), whenText(info))
        ui.divider(card)

        ui.row(
            card, R.string.bast_handed_to,
            ctx.getString(if (toDriver) R.string.bast_to_driver else R.string.bast_to_customer, receiver)
        )
        info.getLong("odometerKm")?.let { ui.row(card, R.string.bast_odometer, ctx.getString(R.string.bast_km, km(it))) }
        info.getLong("fuelBars")?.let { bars ->
            val max = info.getLong("fuelMax") ?: 8L
            ui.row(card, R.string.bast_fuel, ctx.getString(R.string.bast_fuel_value, bars.toInt(), max.toInt()))
        }

        // Kondisi bodi
        val conditions = info.get("conditions") as? Map<*, *>
        if (conditions != null) {
            ui.heading(card, R.string.bast_condition)
            PARTS.forEach { (key, label) ->
                val m = conditions[key] as? Map<*, *> ?: return@forEach
                val ok = m["ok"] == true
                val note = m["note"]?.toString()?.takeIf { it.isNotBlank() }
                ui.check(card, ctx.getString(label), ok, if (ok) ctx.getString(R.string.bast_cond_ok) else (note ?: ctx.getString(R.string.bast_cond_note_empty)))
            }
        }

        // Kelengkapan
        val docs = info.get("docs") as? Map<*, *>
        if (docs != null) {
            ui.heading(card, R.string.bast_docs)
            listOf(
                "stnk" to R.string.bast_doc_stnk,
                "toolkit" to R.string.bast_doc_toolkit,
                "keys" to R.string.bast_doc_keys,
                "guarantee" to R.string.bast_doc_guarantee
            ).forEach { (key, label) ->
                val has = docs[key] as? Boolean ?: return@forEach
                ui.check(card, ctx.getString(label), has, ctx.getString(if (has) R.string.bast_doc_yes else R.string.bast_doc_no))
            }
        }

        body.addView(card, ui.full(12))

        // Gambar dimuat paralel setelah kartu tampil.
        val damageParts = PARTS.filter { (key, _) -> ((conditions?.get(key) as? Map<*, *>)?.get("photo")) == true }
        val (angles, damages, signs) = coroutineScope {
            val a = ANGLES.map { (key, _) -> async { image(dir.document("photo_$key")) } }
            val d = damageParts.map { (key, _) -> async { image(dir.document("damage_$key")) } }
            val s = listOf("sign_customer", "sign_admin").map { async { image(dir.document(it)) } }
            Triple(a.awaitAll(), d.awaitAll(), s.awaitAll())
        }

        ui.photos(card, R.string.bast_photos, ANGLES.mapIndexed { i, (_, label) -> ctx.getString(label) to angles[i] })
        ui.photos(card, R.string.bast_damage_photos, damageParts.mapIndexed { i, (_, label) -> ctx.getString(label) to damages[i] })
        ui.signatures(
            card,
            listOf(
                Triple(ctx.getString(if (toDriver) R.string.ho_sign_driver else R.string.ho_sign_customer), receiver, signs[0]),
                Triple(ctx.getString(R.string.ho_sign_admin), admin, signs[1])
            )
        )
    }

    // ---------- Pengembalian ----------

    private suspend fun renderCheckin(ui: Ui, body: LinearLayout, booking: DocumentReference, info: DocumentSnapshot) {
        val ctx = ui.ctx
        val dir = booking.collection("checkin")
        val customer = info.getString("customerName").orEmpty()
        val admin = info.getString("adminName").orEmpty()

        val card = ui.card(ctx.getString(R.string.bast_ci_title), whenText(info))
        ui.divider(card)

        info.getLong("startKm")?.let { ui.row(card, R.string.bast_km_start, ctx.getString(R.string.bast_km, km(it))) }
        info.getLong("endKm")?.let { ui.row(card, R.string.bast_km_end, ctx.getString(R.string.bast_km, km(it))) }
        info.getLong("usedKm")?.let { ui.row(card, R.string.bast_km_used, ctx.getString(R.string.bast_km, km(it))) }

        val fuelStart = info.getLong("fuelStart")?.toInt()
        val fuelEnd = info.getLong("fuelEnd")?.toInt()
        if (fuelStart != null && fuelEnd != null) {
            val short = fuelStart - fuelEnd
            ui.row(
                card, R.string.bast_fuel,
                ctx.getString(R.string.bast_fuel_change, fuelStart, fuelEnd) +
                    if (short > 0) "  •  " + ctx.getString(R.string.bast_fuel_short, short) else "",
                if (short > 0) R.color.error else R.color.on_surface
            )
        }

        val lateMinutes = info.getLong("lateMinutes") ?: 0L
        if (lateMinutes > 0) {
            ui.row(
                card, R.string.bast_punctuality,
                ctx.getString(R.string.bast_late_value, (lateMinutes / 60).toInt(), (lateMinutes % 60).toInt()),
                R.color.error
            )
        } else {
            ui.row(card, R.string.bast_punctuality, ctx.getString(R.string.bast_on_time))
        }

        val damage = info.getString("damage")
        val damageText = when (damage) {
            "scratch" -> ctx.getString(R.string.bast_dmg_scratch, (info.getLong("scratchPanels") ?: 1L).toInt())
            "dent" -> ctx.getString(R.string.bast_dmg_dent)
            else -> ctx.getString(R.string.bast_dmg_none)
        }
        ui.row(card, R.string.bast_damage, damageText, if (damage == "scratch" || damage == "dent") R.color.error else R.color.on_surface)
        info.getString("damageNote")?.takeIf { it.isNotBlank() }?.let { ui.row(card, R.string.bast_note, it) }

        val stain = info.getBoolean("stain") == true
        ui.row(
            card, R.string.bast_cleanliness,
            ctx.getString(if (stain) R.string.bast_stain_yes else R.string.bast_stain_no),
            if (stain) R.color.error else R.color.on_surface
        )

        val missing = info.get("missing") as? Map<*, *>
        val lost = buildList {
            if (missing?.get("stnk") == true) add(ctx.getString(R.string.bast_item_stnk))
            if (missing?.get("keys") == true) add(ctx.getString(R.string.bast_item_keys))
            if (missing?.get("toolkit") == true) add(ctx.getString(R.string.bast_item_toolkit))
        }
        ui.row(
            card, R.string.bast_missing,
            if (lost.isEmpty()) ctx.getString(R.string.bast_missing_none) else lost.joinToString(", "),
            if (lost.isEmpty()) R.color.on_surface else R.color.error
        )

        // Rincian biaya tambahan
        ui.heading(card, R.string.bast_charges)
        val charges = (info.get("charges") as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
        if (charges.isEmpty()) {
            card.addView(ui.text(ctx.getString(R.string.bast_charges_none), 14f, R.color.on_surface_variant), ui.full(6))
        } else {
            charges.forEach { c ->
                val amount = (c["amount"] as? Number)?.toLong() ?: return@forEach
                ui.charge(card, c["title"]?.toString().orEmpty(), c["detail"]?.toString(), amount)
            }
            ui.divider(card)
            info.getLong("total")?.let { ui.row(card, R.string.bast_charge_total, it.toRupiah()) }
            info.getLong("due")?.let { ui.row(card, R.string.bast_charge_due, it.toRupiah(), if (it > 0) R.color.error else R.color.on_surface) }
        }

        body.addView(card, ui.full(12))

        val (odometer, damagePhoto, signs) = coroutineScope {
            val o = async { image(dir.document("odometer")) }
            val d = async { image(dir.document("damage")) }
            val s = listOf("sign_customer", "sign_admin").map { async { image(dir.document(it)) } }
            Triple(o.await(), d.await(), s.awaitAll())
        }

        ui.photos(
            card, R.string.bast_photos,
            listOf(
                ctx.getString(R.string.ci_odo_photo) to odometer,
                ctx.getString(R.string.bast_damage_photo) to damagePhoto
            )
        )
        ui.signatures(
            card,
            listOf(
                Triple(ctx.getString(R.string.ho_sign_customer), customer, signs[0]),
                Triple(ctx.getString(R.string.ho_sign_admin), admin, signs[1])
            )
        )
    }

    // ---------- Util ----------

    private fun whenText(info: DocumentSnapshot): String? =
        info.getTimestamp("createdAt")?.toDate()?.time?.let {
            Instant.ofEpochMilli(it).atZone(WIB).format(WHEN) + " WIB"
        }

    private fun km(value: Long): String = String.format(Locale("id", "ID"), "%,d", value)

    /** Satu dokumen gambar (field "data" = Base64); null bila tidak ada / gagal dibaca. */
    private suspend fun image(ref: DocumentReference): Bitmap? {
        return try {
            val data = ref.get().await().getString("data") ?: return null
            withContext(Dispatchers.Default) {
                val bytes = Base64.decode(data, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Pembangun tampilan kecil (sama gaya dengan kartu di Detail Pesanan). */
    private class Ui(val ctx: Context) {

        fun px(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
        fun color(@ColorRes res: Int) = ContextCompat.getColor(ctx, res)
        fun full(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(top) }

        fun text(value: String, size: Float, @ColorRes colorRes: Int, bold: Boolean = false) = TextView(ctx).apply {
            this.text = value
            textSize = size
            setTextColor(color(colorRes))
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

        fun card(title: String, subtitle: String?): LinearLayout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card_white_12)
            setPadding(px(16), px(14), px(16), px(16))
            addView(text(title, 16f, R.color.primary, bold = true))
            if (subtitle != null) addView(text(subtitle, 12f, R.color.on_surface_variant), full(2))
        }

        fun divider(card: LinearLayout) {
            val line = android.view.View(ctx).apply { setBackgroundColor(color(R.color.divider)) }
            card.addView(line, LinearLayout.LayoutParams(-1, px(1)).apply { topMargin = px(12) })
        }

        fun heading(card: LinearLayout, @StringRes label: Int) {
            card.addView(text(ctx.getString(label), 14f, R.color.primary, bold = true), full(18))
        }

        fun row(card: LinearLayout, @StringRes label: Int, value: String, @ColorRes valueColor: Int = R.color.on_surface) {
            card.addView(text(ctx.getString(label), 12f, R.color.on_surface_variant), full(10))
            card.addView(text(value, 15f, valueColor))
        }

        /** Baris pemeriksaan: tanda centang / peringatan + nama + keterangan. */
        fun check(card: LinearLayout, label: String, ok: Boolean, detail: String) {
            val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            line.addView(
                text(if (ok) "✓" else "⚠", 15f, if (ok) R.color.primary else R.color.error, bold = true),
                LinearLayout.LayoutParams(px(24), -2)
            )
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(label, 14f, R.color.on_surface))
            col.addView(text(detail, 12f, if (ok) R.color.on_surface_variant else R.color.error))
            line.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(line, full(10))
        }

        fun charge(card: LinearLayout, title: String, detail: String?, amount: Long) {
            val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(title, 14f, R.color.on_surface))
            if (!detail.isNullOrBlank()) col.addView(text(detail, 12f, R.color.on_surface_variant))
            line.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            line.addView(text(amount.toRupiah(), 14f, R.color.on_surface, bold = true).apply { gravity = Gravity.END })
            card.addView(line, full(10))
        }

        /** Deretan foto kecil yang bisa digeser; yang gambarnya tidak ada dilewati. Grup kosong tidak ditampilkan. */
        fun photos(card: LinearLayout, @StringRes title: Int, items: List<Pair<String, Bitmap?>>) {
            val present = items.filter { it.second != null }
            if (present.isEmpty()) return
            heading(card, title)
            val strip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            present.forEach { (label, bitmap) ->
                val cell = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                cell.addView(ImageView(ctx).apply {
                    setImageBitmap(bitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundResource(R.drawable.bg_card_low_8)
                    contentDescription = label
                    setOnClickListener { bitmap?.let { b -> showFull(b) } }
                }, LinearLayout.LayoutParams(px(140), px(100)))
                cell.addView(text(label, 11f, R.color.on_surface_variant).apply { maxLines = 2 }, LinearLayout.LayoutParams(px(140), -2).apply { topMargin = px(4) })
                strip.addView(cell, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = px(10) })
            }
            card.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(strip) }, full(8))
            card.addView(text(ctx.getString(R.string.ao_proof_hint), 11f, R.color.on_surface_variant), full(4))
        }

        /** Tanda tangan berdampingan: kotak gambar + peran + nama. */
        fun signatures(card: LinearLayout, items: List<Triple<String, String, Bitmap?>>) {
            if (items.all { it.third == null }) return
            heading(card, R.string.bast_signatures)
            val rowView = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            items.forEachIndexed { index, (role, name, bitmap) ->
                val cell = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                cell.addView(ImageView(ctx).apply {
                    if (bitmap != null) setImageBitmap(bitmap)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundResource(R.drawable.bg_card_stroke)
                    setPadding(px(4), px(4), px(4), px(4))
                    contentDescription = role
                    if (bitmap != null) setOnClickListener { showFull(bitmap) }
                }, LinearLayout.LayoutParams(-1, px(90)))
                cell.addView(text(role, 12f, R.color.on_surface_variant), full(4))
                if (name.isNotBlank()) cell.addView(text(name, 13f, R.color.on_surface, bold = true))
                rowView.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (index > 0) leftMargin = px(10)
                })
            }
            card.addView(rowView, full(8))
        }

        /** Gambar selayar penuh; ketuk untuk menutup. */
        fun showFull(bitmap: Bitmap) {
            val dialog = Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            dialog.setContentView(ImageView(ctx).apply {
                setImageBitmap(bitmap)
                setBackgroundColor(android.graphics.Color.WHITE)
                setOnClickListener { dialog.dismiss() }
            })
            dialog.show()
        }
    }
}

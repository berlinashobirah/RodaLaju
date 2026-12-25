package com.rodalaju.rental.ui.admin

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.BodyNote
import com.rodalaju.rental.data.BodyPart
import com.rodalaju.rental.data.Car
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.Guarantee
import com.rodalaju.rental.data.HandoverAngle
import com.rodalaju.rental.data.HandoverDoc
import com.rodalaju.rental.data.HandoverReport
import com.rodalaju.rental.data.HandoverRepository
import com.rodalaju.rental.data.OrderDetail
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.OrderStatus
import com.rodalaju.rental.data.RentalRules
import com.rodalaju.rental.data.deriveOrderStatus
import com.rodalaju.rental.data.TakenPhoto
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.data.orderCodeFor
import com.rodalaju.rental.databinding.FragmentHandoverBinding
import com.rodalaju.rental.databinding.ItemHandoverCheckBinding
import com.rodalaju.rental.databinding.ItemHandoverDocBinding
import com.rodalaju.rental.databinding.ItemHandoverPhotoBinding
import com.rodalaju.rental.ui.common.ImageCompressor
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.loadCarImage
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Serah Terima (Check Out) oleh admin. Dibuka dengan argumen "bookingId" untuk pesanan berstatus
 * confirmed (driver sudah ditugaskan bila pakai sopir). Admin mengisi level BBM, memeriksa bodi,
 * memotret 4 sudut, mencentang dokumen & jaminan, lalu kedua pihak tanda tangan. Setelah dikirim,
 * data tersimpan di bookings/{id}/handover dan status pesanan menjadi "ongoing" (sewa dimulai).
 */
class HandoverFragment : Fragment() {

    private sealed class Target {
        data class Angle(val angle: HandoverAngle) : Target()
        data class Damage(val part: BodyPart) : Target()
    }

    private class PartUi(val part: BodyPart, @StringRes val title: Int, @StringRes val hint: Int, @StringRes val ok: Int)

    private var _binding: FragmentHandoverBinding? = null
    private val binding get() = _binding!!

    private var bookingId: String? = null
    private var detail: OrderDetail? = null
    private var car: Car? = null
    private var plate: String? = null
    private var code = ""
    private var customerName = "Penyewa"

    /** Diantar + sopir: unit diserahkan ke sopir (bukan penyewa) sebelum sopir berangkat. */
    private var toDriver = false
    private var driverName = ""

    private var fuelBars = HandoverRepository.FUEL_BARS
    private val notes = LinkedHashMap<BodyPart, BodyNote>()
    private val photos = LinkedHashMap<HandoverAngle, TakenPhoto>()
    private val docs = LinkedHashSet<HandoverDoc>()
    private val docOrder = mutableListOf<HandoverDoc>()

    private var pending: Target? = null
    private var busy = false

    private val parts = listOf(
        PartUi(BodyPart.FRONT, R.string.ho_part_front, R.string.ho_part_front_hint, R.string.ho_ok_smooth),
        PartUi(BodyPart.RIGHT, R.string.ho_part_right, R.string.ho_part_right_hint, R.string.ho_ok_smooth),
        PartUi(BodyPart.LEFT, R.string.ho_part_left, R.string.ho_part_left_hint, R.string.ho_ok_smooth),
        PartUi(BodyPart.GLASS, R.string.ho_part_glass, R.string.ho_part_glass_hint, R.string.ho_ok_complete),
        PartUi(BodyPart.TIRES, R.string.ho_part_tires, R.string.ho_part_tires_hint, R.string.ho_ok_safe),
        PartUi(BodyPart.INTERIOR, R.string.ho_part_interior, R.string.ho_part_interior_hint, R.string.ho_ok_clean)
    )

    private val cameraLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
            if (saved) onPicked(captureUri()) else pending = null
        }

    private val galleryLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) onPicked(uri) else pending = null
        }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHandoverBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (UserSession.role != "admin") {
            Toast.makeText(requireContext(), R.string.ad_denied, Toast.LENGTH_SHORT).show()
            findNavController().popBackStack()
            return
        }
        bookingId = requireArguments().getString("bookingId")
        with(binding) {
            btnBack.setOnClickListener { findNavController().popBackStack() }
            btnRetry.setOnClickListener { load() }
            btnShare.setOnClickListener { share() }
            btnSubmit.setOnClickListener { submit() }
            btnCustomerClear.setOnClickListener { signCustomer.clear() }
            btnAdminClear.setOnClickListener { signAdmin.clear() }
            signCustomer.onChanged = { signed -> tvCustomerHint.isVisible = !signed; recCustomer.isVisible = signed }
            signAdmin.onChanged = { signed -> tvAdminHint.isVisible = !signed; recAdmin.isVisible = signed }
            tvAdminName.text = getString(R.string.ho_admin_suffix, UserSession.name)
        }
        buildFuelBar()
        load()
    }

    // ---------- Muat ----------

    private fun load() {
        binding.errorBox.isVisible = false
        binding.progress.isVisible = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val id = bookingId ?: error(getString(R.string.asd_not_found))
                val d = OrderRepository.loadDetail(id)
                val payment = runCatching { OrderRepository.loadPayment(id) }.getOrNull()
                val status = deriveOrderStatus(d.booking.rawStatus, payment, d.booking.createdAtMillis, System.currentTimeMillis())
                if (status != OrderStatus.CONFIRMED) error(getString(R.string.ho_not_ready))
                if (!d.booking.selfDrive && d.extras.driverName == null) error(getString(R.string.ho_need_driver))
                code = orderCodeFor(d.booking, payment)
                customerName = d.extras.customerName ?: "Penyewa"
                toDriver = d.booking.handoverToDriver
                driverName = d.extras.driverName.orEmpty()
                car = CarRepository.byId(d.booking.carId)
                plate = d.extras.plate
                    ?: car?.plate?.takeIf { it.isNotBlank() }
                    ?: OrderRepository.plateOf(d.booking.carId)
                detail = d

                binding.progress.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                binding.bottomBar.isVisible = true
                bindSummary(d)
                renderFuel()
                renderBody()
                renderPhotos()
                buildDocs(d)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.progress.isVisible = false
                binding.scroll.visibility = View.INVISIBLE
                binding.bottomBar.isVisible = false
                binding.tvError.text = friendlyError(e)
                binding.errorBox.isVisible = true
            }
        }
    }

    private fun bindSummary(d: OrderDetail) {
        val b = d.booking
        val today = LocalDate.now(WIB)
        with(binding) {
            tvService.setText(if (b.selfDrive) R.string.service_self else R.string.service_driver)
            tvCode.text = code
            tvCar.text = b.carName
            val fuel = car?.fuel?.takeIf { it.isNotBlank() }
            tvPlate.text = when {
                plate != null && fuel != null -> getString(R.string.ho_plate_fuel, plate, fuel)
                plate != null -> plate
                else -> getString(R.string.ho_plate_unknown)
            }
            car?.let { imgCar.loadCarImage(it.image) }

            val destination = d.extras.address ?: getString(R.string.ho_pickup_deliver)
            if (toDriver) {
                // Penerima unit = sopir; penyewa baru bertemu sopir di lokasi.
                tvTenantLabel.setText(R.string.ho_to_driver_label)
                tvCustomer.text = driverName
                tvCustomerSub.text = getString(R.string.ho_to_driver_sub, destination, customerName)
                tvSignCustomerLabel.setText(R.string.ho_sign_driver)
                tvCustomerName.text = driverName
                btnSubmit.setText(R.string.ho_submit_driver)
            } else {
                tvCustomer.text = customerName
                tvCustomerSub.text = if (b.deliverToAddress) destination else getString(R.string.ho_pickup_pool)
                tvCustomerName.text = customerName
            }

            tvHandoverDate.text = today.format(LONG_DATE)
            // Jadwal ambil = jam yang dipilih penyewa. Bila diantar sopir, serah terima harus selesai
            // sebelum sopir berangkat: jam ambil dikurangi lama perjalanan.
            val now = LocalDateTime.now(WIB)
            val scheduled = LocalDateTime.of(b.pickupDate, b.pickupTime)
            val travel = (d.extras.routeMinutes ?: 0).toLong()
            val handoverDue = if (toDriver) scheduled.minusMinutes(travel) else scheduled
            val timing = when {
                now.isBefore(handoverDue.minusHours(12)) -> R.string.ho_time_early
                now.isAfter(handoverDue) -> R.string.ho_time_late
                else -> R.string.ho_time_on_schedule
            }
            val timingText = getString(timing)
            val pickupClock = RentalRules.timeText(b.pickupTime)
            tvHandoverTime.text = when {
                toDriver && d.extras.routeMinutes != null -> getString(
                    R.string.ho_time_value_driver, nowTime(), timingText,
                    pickupClock, handoverDue.toLocalTime().format(HOUR_MINUTE)
                )
                else -> getString(R.string.ho_time_value_sched, nowTime(), timingText, pickupClock)
            }
        }
    }

    // ---------- 1. Level BBM ----------

    private fun buildFuelBar() {
        val ctx = requireContext()
        binding.fuelBar.removeAllViews()
        for (i in 1..HandoverRepository.FUEL_BARS) {
            val seg = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i > 1) marginStart = dp(5).toInt()
                }
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.bg_round_2)
                setTextAppearance(R.style.TextAppearance_RodaLaju_LabelSm)
                text = when (i) { 1 -> "E"; HandoverRepository.FUEL_BARS -> "F"; else -> "" }
                contentDescription = getString(R.string.ho_fuel_value, i)
                setOnClickListener {
                    if (busy) return@setOnClickListener
                    fuelBars = i
                    renderFuel()
                }
            }
            binding.fuelBar.addView(seg)
        }
        renderFuel()
    }

    private fun renderFuel() {
        if (_binding == null) return
        for (i in 0 until binding.fuelBar.childCount) {
            val seg = binding.fuelBar.getChildAt(i) as TextView
            val on = i < fuelBars
            seg.backgroundTintList = ColorStateList.valueOf(color(if (on) R.color.secondary_container else R.color.surface_variant))
            seg.setTextColor(color(if (on) R.color.on_secondary_container else R.color.outline))
        }
        binding.tvFuel.text =
            if (fuelBars == HandoverRepository.FUEL_BARS) getString(R.string.ho_fuel_full)
            else getString(R.string.ho_fuel_value, fuelBars)
    }

    // ---------- 2. Kondisi bodi ----------

    private fun renderBody() {
        if (_binding == null) return
        binding.bodyList.removeAllViews()
        parts.forEach { ui ->
            val row = ItemHandoverCheckBinding.inflate(layoutInflater, binding.bodyList, false)
            val note = notes[ui.part]
            if (note == null) {
                row.root.setBackgroundResource(R.drawable.bg_card_low_8)
                row.icState.setImageResource(R.drawable.ic_check_circle)
                row.icState.imageTintList = ColorStateList.valueOf(color(R.color.tertiary))
                row.tvTitle.setText(ui.title)
                row.tvTitle.setTextColor(color(R.color.on_surface))
                row.tvSub.setText(ui.hint)
                row.tvSub.setTextColor(color(R.color.outline))
                row.tvChip.setText(ui.ok)
                row.tvChip.backgroundTintList = ColorStateList.valueOf(color(R.color.surface_container_highest))
                row.tvChip.setTextColor(color(R.color.on_surface_variant))
                row.noteBox.isVisible = false
            } else {
                row.root.setBackgroundResource(R.drawable.bg_card_low_8)
                row.root.backgroundTintList = ColorStateList.valueOf(color(R.color.error_container))
                row.icState.setImageResource(R.drawable.ic_warning)
                row.icState.imageTintList = ColorStateList.valueOf(color(R.color.error))
                row.tvTitle.text = getString(R.string.ho_part_has_note, getString(ui.title))
                row.tvTitle.setTextColor(color(R.color.error))
                row.tvSub.text = note.text
                row.tvSub.setTextColor(color(R.color.on_surface_variant))
                row.tvChip.setText(R.string.ho_note_chip)
                row.tvChip.backgroundTintList = ColorStateList.valueOf(color(R.color.error))
                row.tvChip.setTextColor(color(R.color.on_primary))
                row.noteBox.isVisible = true
                val photo = note.photo
                row.tvAttachment.setText(if (photo != null) R.string.ho_note_photo_attached else R.string.ho_note_photo_none)
                row.btnAttachment.setText(if (photo != null) R.string.ho_note_view else R.string.ho_note_add_photo)
                row.btnAttachment.setOnClickListener {
                    if (photo != null) preview(photo) { capture(Target.Damage(ui.part)) }
                    else capture(Target.Damage(ui.part))
                }
            }
            row.root.setOnClickListener { if (!busy) editNote(ui) }
            binding.bodyList.addView(row.root)
        }
        val count = notes.size
        binding.tvBodyBadge.text = if (count == 0) getString(R.string.ho_all_clear) else getString(R.string.ho_notes_count, count)
        binding.tvBodyBadge.backgroundTintList =
            ColorStateList.valueOf(color(if (count == 0) R.color.surface_container_high else R.color.secondary_container_25))
        binding.tvBodyBadge.setTextColor(color(if (count == 0) R.color.on_surface_variant else R.color.on_secondary_container))
    }

    private fun editNote(ui: PartUi) {
        val ctx = requireContext()
        val existing = notes[ui.part]
        val pad = dp(20).toInt()
        val input = EditText(ctx).apply {
            hint = getString(R.string.ho_note_dialog_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
            setText(existing?.text.orEmpty())
            setSelection(text.length)
        }
        val wrap = FrameLayout(ctx).apply {
            setPadding(pad, dp(8).toInt(), pad, 0)
            addView(input)
        }
        val builder = MaterialAlertDialogBuilder(ctx)
            .setTitle(ui.title)
            .setView(wrap)
            .setNegativeButton(R.string.ad_cancel, null)
            .setPositiveButton(R.string.ho_note_save) { _, _ ->
                val text = input.text.toString().trim()
                if (text.isEmpty()) {
                    snack(R.string.ho_note_empty)
                } else {
                    notes[ui.part] = BodyNote(text, existing?.photo)
                    renderBody()
                }
            }
        if (existing != null) {
            builder.setNeutralButton(R.string.ho_note_clear) { _, _ ->
                notes.remove(ui.part)
                renderBody()
            }
        }
        builder.show()
    }

    // ---------- 3. Foto 4 sudut ----------

    private fun slot(angle: HandoverAngle): ItemHandoverPhotoBinding = when (angle) {
        HandoverAngle.FRONT -> binding.photoFront
        HandoverAngle.RIGHT -> binding.photoRight
        HandoverAngle.LEFT -> binding.photoLeft
        HandoverAngle.REAR_CABIN -> binding.photoRear
    }

    private fun label(angle: HandoverAngle): Int = when (angle) {
        HandoverAngle.FRONT -> R.string.ho_angle_front
        HandoverAngle.RIGHT -> R.string.ho_angle_right
        HandoverAngle.LEFT -> R.string.ho_angle_left
        HandoverAngle.REAR_CABIN -> R.string.ho_angle_rear
    }

    private fun renderPhotos() {
        if (_binding == null) return
        HandoverAngle.values().forEach { angle ->
            val s = slot(angle)
            val photo = photos[angle]
            s.tvEmptyLabel.setText(label(angle))
            s.tvLabel.setText(label(angle))
            s.emptyState.isVisible = photo == null
            s.filledState.isVisible = photo != null
            if (photo != null) {
                s.imgPhoto.setImageBitmap(decodeSmall(photo.bytes))
                s.tvTime.text = timeOf(photo.takenAtMillis)
            } else {
                s.imgPhoto.setImageDrawable(null)
            }
            s.root.contentDescription = getString(label(angle))
            s.root.setOnClickListener {
                if (busy) return@setOnClickListener
                if (photo != null) preview(photo.bytes) { capture(Target.Angle(angle)) } else capture(Target.Angle(angle))
            }
        }
        binding.tvPhotoBadge.text = getString(R.string.ho_photos_count, photos.size)
    }

    // ---------- 4. Dokumen & jaminan ----------

    private fun buildDocs(d: OrderDetail) {
        binding.docList.removeAllViews()
        docOrder.clear()
        val name = customerName
        fun add(doc: HandoverDoc, title: String, sub: String, tag: String? = null) {
            docOrder += doc
            val row = ItemHandoverDocBinding.inflate(layoutInflater, binding.docList, false)
            row.tvTitle.text = title
            row.tvSub.text = sub
            row.tvTag.isVisible = tag != null
            row.tvTag.text = tag
            row.cbDone.isChecked = doc in docs
            row.root.setOnClickListener {
                if (busy) return@setOnClickListener
                if (!docs.add(doc)) docs.remove(doc)
                row.cbDone.isChecked = doc in docs
                renderDocsBadge()
            }
            binding.docList.addView(row.root)
        }

        add(
            HandoverDoc.STNK, getString(R.string.ho_doc_stnk),
            plate?.let { getString(R.string.ho_doc_stnk_sub, it) } ?: getString(R.string.ho_doc_stnk_sub_none)
        )
        add(HandoverDoc.TOOLKIT, getString(R.string.ho_doc_toolkit), getString(R.string.ho_doc_toolkit_sub))
        add(HandoverDoc.KEYS, getString(R.string.ho_doc_keys), getString(R.string.ho_doc_keys_sub))
        if (toDriver) {
            // Penyewa tidak ada di pool: jaminan diterima sopir di lokasi, bukan oleh admin sekarang.
            add(
                HandoverDoc.GUARANTEE, getString(R.string.ho_doc_guarantee_driver),
                getString(R.string.ho_doc_guarantee_driver_sub, name)
            )
        } else {
            val guaranteeSub = when (d.booking.guarantee) {
                Guarantee.MOTORCYCLE -> getString(R.string.ho_doc_guarantee_moto, name)
                Guarantee.CORPORATE -> getString(R.string.ho_doc_guarantee_corp)
                else -> getString(R.string.ho_doc_guarantee_ktp, name)
            }
            add(HandoverDoc.GUARANTEE, getString(R.string.ho_doc_guarantee), guaranteeSub)
        }
        docs.retainAll(docOrder.toSet())
        renderDocsBadge()
    }

    private fun renderDocsBadge() {
        binding.tvDocsBadge.text = getString(R.string.ho_docs_count, docs.size, docOrder.size)
    }

    // ---------- Kamera ----------

    private fun captureUri(): Uri {
        val ctx = requireContext()
        val dir = File(ctx.cacheDir, "proofs").apply { mkdirs() }
        return FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", File(dir, CAPTURE_FILE))
    }

    private fun capture(target: Target) {
        if (busy) return
        pending = target
        try {
            cameraLauncher.launch(captureUri())
        } catch (e: ActivityNotFoundException) {
            snack(R.string.ho_camera_missing)
            try {
                galleryLauncher.launch("image/*")
            } catch (e2: ActivityNotFoundException) {
                pending = null
            }
        }
    }

    private fun onPicked(uri: Uri) {
        val target = pending ?: return
        pending = null
        val appContext = requireContext().applicationContext
        val takenAt = System.currentTimeMillis()
        viewLifecycleOwner.lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching {
                    ImageCompressor.fromUri(appContext, uri, HandoverRepository.MAX_PHOTO_BYTES, maxSide = 1280)
                }.getOrNull()
            }
            if (_binding == null) return@launch
            if (bytes == null) {
                snack(R.string.ho_photo_failed)
                return@launch
            }
            when (target) {
                is Target.Angle -> {
                    photos[target.angle] = TakenPhoto(bytes, takenAt)
                    renderPhotos()
                }
                is Target.Damage -> {
                    val note = notes[target.part] ?: return@launch
                    notes[target.part] = note.copy(photo = bytes)
                    renderBody()
                }
            }
        }
    }

    private fun preview(bytes: ByteArray, onRetake: () -> Unit) {
        val ctx = requireContext()
        val image = ImageView(ctx).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(decodeSmall(bytes))
        }
        MaterialAlertDialogBuilder(ctx)
            .setView(image)
            .setNegativeButton(R.string.ao_detail_close, null)
            .setPositiveButton(R.string.ho_odo_rephoto) { _, _ -> onRetake() }
            .show()
    }

    private fun decodeSmall(bytes: ByteArray): Bitmap? = runCatching {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 })
    }.getOrNull()

    // ---------- Kirim ----------

    /** Pesan error + section yang perlu dilengkapi; null bila semua lengkap. */
    private fun firstProblem(): Pair<Int, View>? = when {
        photos.size < HandoverAngle.values().size -> R.string.ho_need_photos to binding.sectionPhotos
        docs.size < docOrder.size -> R.string.ho_need_docs to binding.sectionDocs
        !binding.signCustomer.isSigned || !binding.signAdmin.isSigned ->
            (if (toDriver) R.string.ho_need_sign_driver else R.string.ho_need_sign) to binding.sectionSign
        else -> null
    }

    private fun submit() {
        if (busy) return
        val d = detail ?: return
        firstProblem()?.let { (message, section) ->
            binding.scroll.smoothScrollTo(0, section.top - dp(8).toInt())
            snack(message)
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (toDriver) R.string.ho_confirm_title_driver else R.string.ho_confirm_title)
            .setMessage(
                if (toDriver) getString(R.string.ho_confirm_msg_driver, code, driverName)
                else getString(R.string.ho_confirm_msg, code)
            )
            .setNegativeButton(R.string.ad_cancel, null)
            .setPositiveButton(if (toDriver) R.string.ho_confirm_yes_driver else R.string.ho_confirm_yes) { _, _ -> send(d) }
            .show()
    }

    private fun send(d: OrderDetail) {
        val customerSign = binding.signCustomer.toPng() ?: return
        val adminSign = binding.signAdmin.toPng() ?: return
        val report = HandoverReport(
            fuelBars = fuelBars,
            notes = LinkedHashMap(notes),
            photos = LinkedHashMap(photos),
            docs = docs.toSet(),
            customerName = customerName,
            adminName = UserSession.name,
            customerSignature = customerSign,
            adminSignature = adminSign,
            handoverTo = if (toDriver) HandoverRepository.TO_DRIVER else HandoverRepository.TO_CUSTOMER,
            receiverName = if (toDriver) driverName else customerName
        )
        setBusy(true)
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                HandoverRepository.submit(d.booking.bookingId, report)
                Toast.makeText(appContext, if (toDriver) R.string.ho_done_driver else R.string.ho_done, Toast.LENGTH_SHORT).show()
                findNavController().popBackStack()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setBusy(false)
                Toast.makeText(appContext, friendlyError(e), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        if (_binding == null) return
        with(binding) {
            btnSubmit.isEnabled = !value
            btnShare.isEnabled = !value
            btnSubmit.setText(
                when {
                    value -> R.string.ho_submitting
                    toDriver -> R.string.ho_submit_driver
                    else -> R.string.ho_submit
                }
            )
            signCustomer.isEnabled = !value
            signAdmin.isEnabled = !value
            btnCustomerClear.isEnabled = !value
            btnAdminClear.isEnabled = !value
        }
    }

    // ---------- Bagikan ringkasan ----------

    private fun share() {
        val d = detail ?: return
        val conditions = if (notes.isEmpty()) getString(R.string.ho_all_clear)
        else notes.entries.joinToString("; ") { (part, note) ->
            getString(parts.first { it.part == part }.title) + ": " + note.text
        }
        val text = getString(
            R.string.ho_share_text,
            code,
            listOfNotNull(d.booking.carName, plate).joinToString(" • "),
            if (toDriver) "$customerName (unit diserahkan ke sopir $driverName)" else customerName,
            LocalDate.now(WIB).format(LONG_DATE) + " " + nowTime() + " WIB",
            fuelBars,
            conditions,
            photos.size,
            UserSession.name
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.ho_title) + " " + code)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.ho_share)))
        } catch (e: ActivityNotFoundException) {
        }
    }

    // ---------- Util ----------

    private fun nowTime(): String = timeOf(System.currentTimeMillis())

    private fun timeOf(millis: Long): String = Instant.ofEpochMilli(millis).atZone(WIB).format(HOUR_MINUTE)

    private fun snack(@StringRes message: Int) {
        val b = _binding ?: return
        Snackbar.make(b.root, message, Snackbar.LENGTH_SHORT).setAnchorView(b.bottomBar).show()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        const val CAPTURE_FILE = "handover_capture.jpg"
        val ID: Locale = Locale("id", "ID")
        val WIB: ZoneId = ZoneId.of("Asia/Jakarta")
        val LONG_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", ID)
        val HOUR_MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", ID)
    }
}

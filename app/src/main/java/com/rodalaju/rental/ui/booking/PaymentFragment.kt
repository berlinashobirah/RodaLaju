package com.rodalaju.rental.ui.booking

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.os.CountDownTimer
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.text.HtmlCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.transition.AutoTransition
import androidx.transition.TransitionManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.Bank
import com.rodalaju.rental.data.DocumentRepository
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.OrderSummary
import com.rodalaju.rental.data.PenaltyCharge
import com.rodalaju.rental.data.PayGroup
import com.rodalaju.rental.data.PaymentInfo
import com.rodalaju.rental.data.PaymentRepository
import com.rodalaju.rental.databinding.FragmentPaymentBinding
import com.rodalaju.rental.databinding.ItemCostRowBinding
import com.rodalaju.rental.databinding.ItemPayStepBinding
import com.rodalaju.rental.ui.common.ImageCompressor
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.fillCostRows
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.showTemporarily
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pembayaran: hitung mundur 24 jam, pilih metode (VA / QRIS / Tunai), salin nomor,
 * unggah bukti transfer, lalu kirim ke Firestore (bookings/{id}/payment/proof).
 *
 * Layar yang sama dipakai untuk melunasi denda ([OrderSummary.isPenalty]): tanpa hitung mundur dan tanpa
 * pilihan Tunai (unit sudah dikembalikan), bukti wajib diunggah, dikirim ke bookings/{id}/penalty_payment,
 * lalu penyewa kembali ke layar asal sambil menunggu admin memverifikasi.
 */
class PaymentFragment : Fragment() {

    private var _binding: FragmentPaymentBinding? = null
    private val binding get() = _binding!!
    private val vm: PaymentViewModel by viewModels()

    private lateinit var summary: OrderSummary
    private lateinit var bookingId: String
    private lateinit var orderCode: String
    private var total = 0L
    private var deadlineMillis = 0L

    private var timer: CountDownTimer? = null
    private var expired = false
    private var sending = false

    /** Mode pelunasan denda. */
    private var penalty = false

    /** Mode denda: masih memeriksa ke server apakah denda memang masih ada. */
    private var loading = false

    private val galleryLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) onProofPicked(uri, null)
        }

    private val cameraLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
            if (saved) onProofPicked(cameraUri(), CAMERA_FILE_NAME)
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPaymentBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val parsed = OrderSummary.fromBundle(requireArguments())
        if (parsed == null) {
            findNavController().popBackStack()
            return
        }
        summary = parsed
        bookingId = parsed.bookingId
        total = parsed.total
        deadlineMillis = parsed.createdAtMillis + PaymentInfo.PAYMENT_WINDOW_MS
        orderCode = parsed.orderCode
        penalty = parsed.isPenalty

        with(binding) {
            btnBack.setOnClickListener { leave() }

            tvTotal.text = total.toRupiah()
            if (penalty) setupPenaltyMode() else costContainer.fillCostRows(summary.price)
            tvOrderCode.text = orderCode
            tvAccountName.text = PaymentInfo.ACCOUNT_NAME
            tvDeadline.text = getString(R.string.pay_deadline, DEADLINE_FORMAT.format(Instant.ofEpochMilli(deadlineMillis)))
            contentCash.text = HtmlCompat.fromHtml(
                getString(R.string.pay_cash_note, total.toRupiah()),
                HtmlCompat.FROM_HTML_MODE_COMPACT
            )

            listOf(R.string.pay_step_1, R.string.pay_step_2, if (penalty) R.string.pen_step_3 else R.string.pay_step_3)
                .forEachIndexed { index, text ->
                    val row = ItemPayStepBinding.inflate(layoutInflater, stepsContainer, false)
                    row.tvStepNumber.text = (index + 1).toString()
                    row.tvStepText.setText(text)
                    stepsContainer.addView(row.root)
                }

            headerVa.setOnClickListener { toggle(PayGroup.VA) }
            headerQris.setOnClickListener { toggle(PayGroup.QRIS) }
            headerCash.setOnClickListener { toggle(PayGroup.CASH) }

            btnCopyOrder.setOnClickListener { copy(orderCode, R.string.pay_copied_order) }
            btnCopyVa.setOnClickListener {
                copy(PaymentInfo.vaNumber(vm.bank, bookingId), R.string.pay_copied_va)
            }

            uploadArea.setOnClickListener { galleryLauncher.launch("image/*") }
            btnGallery.setOnClickListener { galleryLauncher.launch("image/*") }
            btnCamera.setOnClickListener { openCamera() }
            btnClearProof.setOnClickListener {
                vm.clearProof()
                renderProof()
                toast(getString(R.string.pay_proof_removed))
            }

            btnSubmit.setOnClickListener { submit() }
        }

        renderMethods(animate = false)
        renderProof()
        applySubmitState()
        if (penalty) loadPenalty() else startCountdown()
    }

    // ---------- Mode denda ----------

    /** Ubah teks & bagian layar yang khusus tagihan sewa menjadi versi pelunasan denda. */
    private fun setupPenaltyMode() = with(binding) {
        tvTitle.setText(R.string.pen_title)
        tvTotalLabel.setText(R.string.pen_total_label)
        tvCostTitle.setText(R.string.pen_cost_title)
        tvStatus.setText(R.string.pen_status_unpaid)
        // Banner hitung mundur dipakai sebagai pengingat: denda tidak punya batas 24 jam.
        tvTimerLabel.setText(R.string.pen_banner_label)
        tvTimer.setText(R.string.pen_banner_sub)
        tvTimer.textSize = 13f
        tvDeadline.isVisible = false
        // Unit sudah dikembalikan: tidak ada "bayar tunai saat serah terima".
        cashCard.isVisible = false
        if (vm.group == PayGroup.CASH) vm.group = PayGroup.VA
        if (vm.expanded == PayGroup.CASH) vm.expanded = PayGroup.VA
        costContainer.removeAllViews()
        loading = true
    }

    /** Pastikan denda masih ada, pakai nominal terbaru dari server, dan tampilkan rinciannya. */
    private fun loadPenalty() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val booking = OrderRepository.loadBooking(bookingId)
                if (booking.rawStatus != "penalty_due" || booking.penaltyDue <= 0L) {
                    android.widget.Toast.makeText(
                        requireContext().applicationContext, R.string.pen_not_due, android.widget.Toast.LENGTH_SHORT
                    ).show()
                    findNavController().popBackStack()
                    return@launch
                }
                total = booking.penaltyDue
                binding.tvTotal.text = total.toRupiah()
                fillPenaltyRows(OrderRepository.loadPenaltyCharges(bookingId))
                loading = false
                applySubmitState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Gagal memuat: biarkan tombol terkunci, penyewa bisa keluar dan membuka ulang.
                snack(friendlyError(e))
            }
        }
    }

    private fun fillPenaltyRows(charges: List<PenaltyCharge>) {
        val container = binding.costContainer
        container.removeAllViews()
        fun row(label: String, value: Long) {
            val r = ItemCostRowBinding.inflate(layoutInflater, container, false)
            r.costLabel.text = label
            r.costValue.text = value.toRupiah()
            container.addView(r.root)
        }
        if (charges.isEmpty()) row(getString(R.string.pen_cost_fallback), total)
        else charges.forEach { row(it.title, it.amount) }
    }

    private fun submitLabel(): Int = when {
        penalty -> R.string.pen_submit
        vm.group == PayGroup.CASH -> R.string.pay_submit_cash
        else -> R.string.pay_submit
    }

    // ---------- Hitung mundur ----------

    private fun startCountdown() {
        val remaining = deadlineMillis - System.currentTimeMillis()
        if (remaining <= 0) {
            onExpired()
            return
        }
        showTime(remaining)
        timer = object : CountDownTimer(remaining, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                _binding?.let { showTime(millisUntilFinished) }
            }

            override fun onFinish() {
                _binding?.let { onExpired() }
            }
        }.start()
    }

    private fun showTime(ms: Long) {
        val s = ms / 1000
        binding.tvTimer.text = String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    }

    private fun onExpired() {
        expired = true
        binding.tvTimerLabel.setText(R.string.pay_timer_expired)
        binding.tvTimer.text = "00:00:00"
        binding.tvStatus.setText(R.string.pay_status_expired)
        applySubmitState()
    }

    // ---------- Metode pembayaran ----------

    private fun toggle(group: PayGroup) {
        vm.expanded = if (vm.expanded == group) null else group
        vm.group = group
        renderMethods(animate = true)
    }

    private fun renderMethods(animate: Boolean) {
        if (animate) {
            TransitionManager.beginDelayedTransition(binding.contentContainer, AutoTransition().setDuration(180L))
        }
        with(binding) {
            bindGroup(PayGroup.VA, contentVa, chevronVa, circleVa, iconVa)
            bindGroup(PayGroup.QRIS, contentQris, chevronQris, circleQris, iconQris)
            bindGroup(PayGroup.CASH, contentCash, chevronCash, circleCash, iconCash)

            val cash = vm.group == PayGroup.CASH
            guideCard.isVisible = !cash
            uploadCard.isVisible = !cash
            if (!sending) btnSubmit.setText(submitLabel())
        }
        renderBanks()
    }

    private fun bindGroup(group: PayGroup, content: View, chevron: View, circle: View, icon: ImageView) {
        val open = vm.expanded == group
        content.isVisible = open
        chevron.animate().rotation(if (open) 180f else 0f).setDuration(180L).start()

        val selected = vm.group == group
        circle.backgroundTintList =
            ColorStateList.valueOf(color(if (selected) R.color.primary_fixed else R.color.surface_container_high))
        icon.imageTintList =
            ColorStateList.valueOf(color(if (selected) R.color.on_primary_fixed else R.color.on_surface_variant))
    }

    private fun renderBanks() {
        val bank = vm.bank
        binding.tvBankChip.text = bank.code
        binding.tvBankTitle.text = bank.fullName
        binding.tvVaNumber.text = PaymentInfo.grouped(PaymentInfo.vaNumber(bank, bookingId))

        val others = Bank.values().filter { it != bank }
        bindOtherBank(others[0], binding.btnBankA, binding.tvBankACode, binding.tvBankAName, binding.tvBankANum)
        bindOtherBank(others[1], binding.btnBankB, binding.tvBankBCode, binding.tvBankBName, binding.tvBankBNum)
    }

    private fun bindOtherBank(bank: Bank, button: View, code: TextView, name: TextView, number: TextView) {
        code.text = bank.code
        name.text = bank.shortName
        number.text = PaymentInfo.grouped(PaymentInfo.vaNumber(bank, bookingId)).take(9) + "..."
        button.setOnClickListener {
            vm.bank = bank
            renderBanks()
        }
    }

    // ---------- Salin & toast ----------

    private fun copy(text: String, message: Int) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("RodaLaju", text))
        toast(getString(message))
    }

    private fun toast(message: String) {
        binding.tvToast.text = message
        binding.copyToast.showTemporarily(fromTranslationY = -dp(8), durationMs = 1800L)
    }

    private fun snack(@androidx.annotation.StringRes message: Int) = snack(getString(message))

    private fun snack(message: String) {
        Snackbar.make(binding.root, message, Snackbar.LENGTH_SHORT)
            .setAnchorView(binding.bottomBar)
            .show()
    }

    // ---------- Bukti pembayaran ----------

    private fun cameraUri(): Uri {
        val ctx = requireContext()
        val dir = File(ctx.cacheDir, "proofs").apply { mkdirs() }
        return FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", File(dir, CAMERA_FILE_NAME))
    }

    private fun openCamera() {
        try {
            cameraLauncher.launch(cameraUri())
        } catch (e: ActivityNotFoundException) {
            snack(R.string.pay_error_camera)
        }
    }

    /** [fixedName] diisi untuk foto kamera; untuk galeri nama & ukuran dibaca dari file. */
    private fun onProofPicked(uri: Uri, fixedName: String?) {
        val ctx = requireContext()
        var name = fixedName ?: "bukti_transfer.jpg"
        var size = -1L
        if (fixedName == null) {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        if (size > MAX_PICK_BYTES) {
            snack(R.string.pay_error_size)
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { ImageCompressor.fromUri(ctx, uri, DocumentRepository.MAX_UPLOAD_BYTES) }.getOrNull()
            }
            if (bytes == null) {
                snack(R.string.pay_error_read)
                return@launch
            }
            vm.proofBytes = bytes
            vm.proofName = name
            vm.proofSizeLabel = sizeLabel(bytes.size)
            renderProof()
            toast(getString(R.string.pay_proof_picked))
        }
    }

    private fun sizeLabel(bytes: Int): String =
        if (bytes < 1024 * 1024) "${maxOf(1, bytes / 1024)} KB"
        else String.format(Locale("id", "ID"), "%.1f MB", bytes / (1024f * 1024f))

    private fun renderProof() {
        val has = vm.proofBytes != null
        binding.proofPreview.isVisible = has
        if (has) {
            binding.tvProofName.text = vm.proofName
            binding.tvProofSize.text = vm.proofSizeLabel
        }
    }

    // ---------- Kirim ----------

    private fun applySubmitState() {
        val enabled = !expired && !sending && !loading
        with(binding.btnSubmit) {
            isEnabled = enabled
            backgroundTintList = ColorStateList.valueOf(
                color(if (enabled) R.color.primary else R.color.surface_container_high)
            )
            setTextColor(color(if (enabled) R.color.on_primary else R.color.outline))
            iconTint = ColorStateList.valueOf(color(if (enabled) R.color.on_primary else R.color.outline))
        }
    }

    private fun submit() {
        if (loading) return
        if (expired) {
            snack(R.string.pay_expired_msg)
            return
        }
        val group = vm.group
        val cash = group == PayGroup.CASH && !penalty
        val proof = vm.proofBytes
        if (!cash && proof == null) {
            snack(R.string.pay_proof_required_msg)
            return
        }

        sending = true
        applySubmitState()
        with(binding.btnSubmit) {
            icon = null
            setText(R.string.pay_sending)
        }

        val methodKey = when (group) {
            PayGroup.VA -> vm.bank.methodKey
            PayGroup.QRIS -> "qris"
            PayGroup.CASH -> "cash"
        }
        val vaNumber = if (group == PayGroup.VA) PaymentInfo.vaNumber(vm.bank, bookingId) else null

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (penalty) {
                    PaymentRepository.submitPenalty(bookingId, methodKey, total, orderCode, vaNumber, proof!!)
                    onPenaltySent()
                    return@launch
                }
                PaymentRepository.submit(bookingId, methodKey, total, orderCode, vaNumber, if (cash) null else proof)
                findNavController().navigate(
                    R.id.action_payment_to_success,
                    summary.copy(methodKey = methodKey).toBundle()
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sending = false
                applySubmitState()
                with(binding.btnSubmit) {
                    setIconResource(R.drawable.ic_arrow_forward)
                    setText(submitLabel())
                }
                snack(friendlyError(e))
            }
        }
    }

    /** Bukti denda terkirim: beri tahu penyewa lalu kembali ke layar asal (Pesanan / Detail / dialog blokir). */
    private fun onPenaltySent() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.pen_sent_title)
            .setMessage(R.string.pen_sent_msg)
            .setCancelable(false)
            .setPositiveButton(R.string.pen_sent_ok) { _, _ -> findNavController().popBackStack() }
            .show()
    }

    /** Pesanan sewa sudah tersimpan, jadi keluar dari layar ini kembali ke Beranda; layar denda kembali ke asalnya. */
    private fun leave() {
        if (penalty) findNavController().popBackStack()
        else findNavController().popBackStack(R.id.nav_home, false)
    }

    override fun onDestroyView() {
        timer?.cancel()
        timer = null
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val CAMERA_FILE_NAME = "bukti_kamera.jpg"
        private const val MAX_PICK_BYTES = 5L * 1024 * 1024

        private val DEADLINE_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("d MMM, HH:mm 'WIB'", Locale("id", "ID"))
                .withZone(ZoneId.of("Asia/Jakarta"))
    }
}

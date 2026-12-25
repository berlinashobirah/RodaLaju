package com.rodalaju.rental.ui.booking

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.rodalaju.rental.R
import com.rodalaju.rental.data.Bank
import com.rodalaju.rental.data.CarRepository
import com.rodalaju.rental.data.CustomerInfo
import com.rodalaju.rental.data.InvoiceData
import com.rodalaju.rental.data.InvoiceLine
import com.rodalaju.rental.data.OrderDetail
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.OrderSummary
import com.rodalaju.rental.data.PaymentInfo
import com.rodalaju.rental.data.PaymentState
import com.rodalaju.rental.data.PricingPolicy
import com.rodalaju.rental.data.invoiceNumberFor
import com.rodalaju.rental.data.orderCodeFor
import com.rodalaju.rental.databinding.FragmentInvoiceBinding
import com.rodalaju.rental.databinding.ItemInvoiceLineBinding
import com.rodalaju.rental.ui.common.QrCode
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.showTemporarily
import com.rodalaju.rental.ui.common.toNegativeRupiah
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
 * 16. Invoice (code_3ef451.html). Semua isi dibaca dari Firestore (pesanan, pembayaran, profil penyewa).
 * PDF dibuat di perangkat; "Unduh" menyimpan ke folder Download (Android 10+) atau membuka menu bagikan.
 */
class InvoiceFragment : Fragment() {

    private var _binding: FragmentInvoiceBinding? = null
    private val binding get() = _binding!!

    private var bookingId: String? = null
    private var data: InvoiceData? = null
    private var customerEmail: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentInvoiceBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bookingId = requireArguments().getString(OrderSummary.BOOKING_ID)
        if (bookingId == null) {
            findNavController().popBackStack()
            return
        }
        with(binding) {
            btnBack.setOnClickListener { findNavController().popBackStack() }
            btnRetry.setOnClickListener { load() }
            btnDownload.setOnClickListener { downloadPdf() }
            btnEmail.setOnClickListener { sendEmail() }
        }
        load()
    }

    // ---------- Muat dari Firestore ----------

    private fun load() {
        val id = bookingId ?: return
        binding.errorBox.isVisible = false
        binding.progress.isVisible = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val detail = OrderRepository.loadDetail(id)
                val payment = OrderRepository.loadPayment(id)
                val customer = OrderRepository.loadCustomer()
                customerEmail = customer.email
                data = buildData(detail, payment, customer)
                binding.progress.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                binding.bottomBar.isVisible = true
                render()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.progress.isVisible = false
                binding.tvError.text = friendlyError(e)
                binding.errorBox.isVisible = true
            }
        }
    }

    /** Satu sumber isi invoice untuk layar dan PDF. */
    private fun buildData(detail: OrderDetail, payment: PaymentState?, customer: CustomerInfo): InvoiceData {
        val b = detail.booking
        val x = detail.extras
        val price = b.price
        val atMillis = x.paymentVerifiedAtMillis ?: payment?.submittedAtMillis ?: b.createdAtMillis

        val lines = mutableListOf<InvoiceLine>()
        val carName = CarRepository.byId(b.carId)?.name ?: b.carName
        lines += InvoiceLine(
            getString(R.string.inv_line_rent, carName),
            getString(R.string.inv_line_rent_sub, price.days, price.pricePerDay.toRupiah()),
            price.rent
        )
        if (price.driverFee > 0) {
            val perDay = price.driverFee / price.days.coerceAtLeast(1)
            val area = if (perDay == PricingPolicy.DRIVER_OUT_TOWN_PER_DAY) R.string.inv_out_town else R.string.inv_in_town
            lines += InvoiceLine(
                getString(R.string.inv_line_driver),
                getString(R.string.inv_line_driver_sub, price.days, perDay.toRupiah(), getString(area)),
                price.driverFee
            )
        }
        if (price.outOfTownFee > 0) {
            lines += InvoiceLine(
                getString(R.string.inv_line_out),
                getString(R.string.inv_line_out_sub, PricingPolicy.OUT_OF_TOWN_PERCENT),
                price.outOfTownFee
            )
        }
        if (price.deliveryFee > 0) {
            lines += InvoiceLine(
                getString(R.string.inv_line_delivery),
                x.address?.let { getString(R.string.inv_line_delivery_sub, it) }
                    ?: getString(R.string.inv_line_delivery_fixed),
                price.deliveryFee
            )
        }
        price.voucherCode?.let {
            lines += InvoiceLine(
                getString(R.string.inv_line_promo, it),
                getString(R.string.inv_line_promo_sub),
                price.discount,
                negative = true
            )
        }

        val method = payment?.method
        val bank = Bank.values().firstOrNull { it.methodKey == method }
        val channel = when {
            bank != null -> bank.fullName
            method == "qris" -> getString(R.string.success_method_qris)
            method == "cash" -> getString(R.string.inv_channel_cash)
            else -> "-"
        }
        val channelDetail = payment?.vaNumber?.let { PaymentInfo.grouped(it) }.takeIf { bank != null }

        val invoiceNo = invoiceNumberFor(b, x.invoiceNumber, atMillis)
        return InvoiceData(
            invoiceNumber = invoiceNo,
            orderCode = orderCodeFor(b, payment),
            timeText = atMillis?.let { TIME_FORMAT.format(Instant.ofEpochMilli(it)) } ?: "-",
            channel = channel,
            channelDetail = channelDetail,
            customerName = customer.name,
            customerPhone = customer.phone,
            lines = lines,
            total = b.total,
            totalNote = getString(
                if (payment?.isVerified == true) R.string.inv_total_verified else R.string.inv_total_confirmed
            ),
            qrPayload = "RODALAJU-INV:$invoiceNo:${b.bookingId}"
        )
    }

    // ---------- Tampilan ----------

    private fun render() {
        val d = data ?: return
        with(binding) {
            tvInvoiceNumber.text = d.invoiceNumber
            tvOrderCode.text = d.orderCode
            tvTime.text = d.timeText
            tvChannel.text = d.channel
            tvChannelDetail.isVisible = d.channelDetail != null
            tvChannelDetail.text = d.channelDetail.orEmpty()
            tvCustomerName.text = d.customerName
            phoneRow.isVisible = d.customerPhone != null
            tvCustomerPhone.text = d.customerPhone.orEmpty()

            tvItemsCount.text = getString(R.string.inv_items_count, d.lines.size)
            lineContainer.removeAllViews()
            d.lines.forEach { line ->
                val row = ItemInvoiceLineBinding.inflate(layoutInflater, lineContainer, false)
                row.tvLineTitle.text = line.title
                row.tvLineSub.isVisible = line.subtitle != null
                row.tvLineSub.text = line.subtitle.orEmpty()
                row.tvLineAmount.text = if (line.negative) line.amount.toNegativeRupiah() else line.amount.toRupiah()
                if (line.negative) {
                    row.tvLineAmount.setTextColor(requireContext().getColor(R.color.secondary))
                }
                lineContainer.addView(row.root)
            }
            tvTotal.text = d.total.toRupiah()
            tvTotalNote.text = d.totalNote
            imgQr.setImageBitmap(QrCode.bitmap(d.qrPayload, 360))
        }
    }

    // ---------- Aksi ----------

    private fun showToast(message: String) {
        binding.tvToast.text = message
        binding.toast.showTemporarily(fromTranslationY = dp(8), durationMs = 2400L)
    }

    private fun fileName(d: InvoiceData) = d.invoiceNumber.replace('/', '-') + ".pdf"

    /** Membuat PDF di cache aplikasi (thread background). */
    private suspend fun createPdf(d: InvoiceData): File? = withContext(Dispatchers.IO) {
        runCatching {
            val ctx = requireContext()
            val dir = File(ctx.cacheDir, "proofs").apply { mkdirs() }
            File(dir, fileName(d)).also { InvoicePdf.write(ctx, d, it) }
        }.getOrNull()
    }

    private fun downloadPdf() {
        val d = data ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val file = createPdf(d)
            if (_binding == null) return@launch
            if (file == null) {
                showToast(getString(R.string.inv_error_pdf))
                return@launch
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ctx = requireContext()
                val saved = withContext(Dispatchers.IO) { saveToDownloads(ctx, file, fileName(d)) }
                if (_binding == null) return@launch
                if (saved) showToast(getString(R.string.inv_saved)) else shareFile(file, d, email = false)
            } else {
                // Android 9 ke bawah: simpan lewat menu bagikan (tanpa izin penyimpanan tambahan).
                shareFile(file, d, email = false)
            }
        }
    }

    private fun sendEmail() {
        val d = data ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val file = createPdf(d)
            if (_binding == null) return@launch
            if (file == null) {
                showToast(getString(R.string.inv_error_pdf))
                return@launch
            }
            shareFile(file, d, email = true)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun saveToDownloads(ctx: Context, file: File, name: String): Boolean = runCatching {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
        val out = resolver.openOutputStream(uri) ?: return@runCatching false
        out.use { stream -> file.inputStream().use { it.copyTo(stream) } }
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        true
    }.getOrDefault(false)

    /** Menu bagikan; untuk email, penerima & subjek terisi otomatis dengan PDF terlampir. */
    private fun shareFile(file: File, d: InvoiceData, email: Boolean) {
        val ctx = requireContext()
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.inv_email_subject, d.invoiceNumber))
            putExtra(Intent.EXTRA_TEXT, getString(R.string.inv_email_body, d.invoiceNumber, d.orderCode))
            if (email) customerEmail?.let { putExtra(Intent.EXTRA_EMAIL, arrayOf(it)) }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(send, getString(R.string.inv_share_title)))
        } catch (e: ActivityNotFoundException) {
            showToast(getString(R.string.inv_no_app))
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        val TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm 'WIB'", Locale("id", "ID"))
                .withZone(ZoneId.of("Asia/Jakarta"))
    }
}

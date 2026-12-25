package com.rodalaju.rental.ui.upload

import androidx.navigation.fragment.findNavController
import android.view.ViewGroup
import android.view.LayoutInflater
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AuthRepository
import com.rodalaju.rental.data.DocumentRepository
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.databinding.FragmentUploadDocumentBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.friendlyError
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/** Upload e-KTP (wajib) dan SIM A (opsional). Foto hanya ditampilkan di memori, tidak disimpan ke database. */
class UploadDocumentFragment : Fragment() {

    private enum class Doc { KTP, SIM }

    private var _binding: FragmentUploadDocumentBinding? = null
    private val binding get() = _binding!!
    private var pendingCameraDoc: Doc = Doc.KTP

    private var pendingGalleryDoc: Doc = Doc.KTP

    // Isi foto (JPEG) yang menunggu diunggah ke Firestore
    private var ktpBytes: ByteArray? = null
    private var simBytes: ByteArray? = null

    private val galleryLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) onImageUri(pendingGalleryDoc, uri)
        }

    private val cameraLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
            if (bitmap != null) onImageBitmap(pendingCameraDoc, bitmap)
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentUploadDocumentBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.btnBack.setOnClickListener { findNavController().navigateUp() }

        binding.btnKtpCamera.setOnClickListener { openCamera(Doc.KTP) }
        binding.btnKtpGallery.setOnClickListener { openGallery(Doc.KTP) }
        binding.btnSimCamera.setOnClickListener { openCamera(Doc.SIM) }
        binding.btnSimGallery.setOnClickListener { openGallery(Doc.SIM) }

        binding.btnSubmit.setOnClickListener { saveDocuments() }
        // "Lewati Verifikasi" -> langsung ke Beranda
        binding.btnSkip.setOnClickListener { openMain() }

        updateSubmitState()
    }

    private fun openCamera(doc: Doc) {
        pendingCameraDoc = doc
        cameraLauncher.launch(null)
    }

    private fun openGallery(doc: Doc) {
        pendingGalleryDoc = doc
        galleryLauncher.launch("image/*")
    }

    private fun onImageUri(doc: Doc, uri: Uri) {
        var name = "dokumen.jpg"
        var size = -1L
        requireContext().contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        if (size > MAX_BYTES) {
            Snackbar.make(binding.root, R.string.upload_error_size, Snackbar.LENGTH_SHORT).show()
            return
        }
        val preview = previewOf(doc)
        try {
            preview.setImageURI(uri)
        } catch (e: Exception) {
            Snackbar.make(binding.root, R.string.upload_error_read, Snackbar.LENGTH_SHORT).show()
            return
        }
        keep(doc, runCatching { bytesOf(uri) }.getOrNull())
        markUploaded(doc, name)
    }

    private fun onImageBitmap(doc: Doc, bitmap: Bitmap) {
        previewOf(doc).setImageBitmap(bitmap)
        keep(doc, bytesOf(bitmap))
        markUploaded(doc, if (doc == Doc.KTP) "ktp_kamera.jpg" else "sim_kamera.jpg")
    }

    private fun previewOf(doc: Doc): ImageView =
        if (doc == Doc.KTP) binding.ktpPreview else binding.simPreview

    private fun markUploaded(doc: Doc, fileName: String) {
        val (empty, preview, success, successText) = if (doc == Doc.KTP) {
            Quad(binding.ktpEmpty, binding.ktpPreview, binding.ktpSuccess, binding.ktpSuccessText)
        } else {
            Quad(binding.simEmpty, binding.simPreview, binding.simSuccess, binding.simSuccessText)
        }
        empty.visibility = View.GONE
        preview.visibility = View.VISIBLE
        success.visibility = View.VISIBLE
        @StringRes val msg = if (doc == Doc.KTP) R.string.upload_ktp_success else R.string.upload_sim_success
        successText.text = getString(msg, fileName)

        updateSubmitState()
    }

    private data class Quad(
        val a: View, val b: ImageView, val c: View, val d: TextView
    )

    /** Tombol simpan aktif hanya jika KTP sudah diunggah (SIM opsional). */
    private fun updateSubmitState() {
        val enabled = UserSession.ktpUploaded || ktpBytes != null
        with(binding.btnSubmit) {
            isEnabled = enabled
            backgroundTintList = ColorStateList.valueOf(
                color(if (enabled) R.color.primary else R.color.surface_container_high)
            )
            setTextColor(color(if (enabled) R.color.on_primary else R.color.outline))
            iconTint = ColorStateList.valueOf(
                color(if (enabled) R.color.on_primary else R.color.outline)
            )
        }
    }

    private fun keep(doc: Doc, bytes: ByteArray?) {
        if (doc == Doc.KTP) ktpBytes = bytes else simBytes = bytes
    }

    /** JPEG hasil kompres selalu di bawah batas Firestore (lihat DocumentRepository). */
    private fun bytesOf(bitmap: Bitmap): ByteArray {
        var bmp = shrink(bitmap, 1280)
        var quality = 85
        while (true) {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            val bytes = out.toByteArray()
            if (bytes.size <= DocumentRepository.MAX_UPLOAD_BYTES) return bytes
            if (quality > 45) {
                quality -= 10
            } else {
                // kualitas sudah rendah: kecilkan dimensi lalu coba lagi
                bmp = Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * 0.8f).toInt().coerceAtLeast(1),
                    (bmp.height * 0.8f).toInt().coerceAtLeast(1),
                    true
                )
                quality = 75
            }
        }
    }

    private fun shrink(bitmap: Bitmap, maxSide: Int): Bitmap {
        val scale = maxSide.toFloat() / maxOf(bitmap.width, bitmap.height)
        if (scale >= 1f) return bitmap
        return Bitmap.createScaledBitmap(
            bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true
        )
    }

    /** Baca foto dari galeri (dikecilkan saat dibaca), lalu kompres jadi JPEG kecil. */
    private fun bytesOf(uri: Uri): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        requireContext().contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2400) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = requireContext().contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        return bytesOf(decoded)
    }

    /** Simpan foto yang dipilih ke Firestore, lalu lanjut ke Beranda. */
    private fun saveDocuments() {
        val uid = AuthRepository.currentUid ?: return
        binding.btnSubmit.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                ktpBytes?.let { DocumentRepository.upload(uid, "ktp", it) }
                simBytes?.let { DocumentRepository.upload(uid, "sim", it) }
                Snackbar.make(binding.root, R.string.upload_saved, Snackbar.LENGTH_SHORT).show()
                delay(900L)
                openMain()
            } catch (e: Exception) {
                binding.btnSubmit.isEnabled = true
                Snackbar.make(binding.root, friendlyError(e), Snackbar.LENGTH_LONG).show()
            }
        }
    }

    private fun openMain() {
        findNavController().navigate(R.id.action_upload_to_home)
    }

    private companion object {
        const val MAX_BYTES = 5L * 1024 * 1024
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

package com.rodalaju.rental.ui.main

import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AuthRepository
import com.rodalaju.rental.data.DocumentRepository
import com.rodalaju.rental.databinding.FragmentMyDocumentsBinding
import com.rodalaju.rental.ui.common.ImageCompressor
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.showTemporarily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Dokumen Saya: lihat foto KTP & SIM A yang tersimpan dan unggah ulang (galeri atau kamera).
 * Unggah ulang menghapus status verifikasi lama sehingga admin memeriksa lagi.
 */
class MyDocumentsFragment : Fragment() {

    private enum class Doc(val type: String) { KTP("ktp"), SIM("sim") }

    private var _binding: FragmentMyDocumentsBinding? = null
    private val binding get() = _binding!!
    private var pending = Doc.KTP
    private var uploading = false

    private val galleryLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) upload(pending, uri)
        }

    private val cameraLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
            if (saved) upload(pending, cameraUri(pending))
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMyDocumentsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        with(binding) {
            btnBack.setOnClickListener { findNavController().popBackStack() }
            btnKtpGallery.setOnClickListener { pickGallery(Doc.KTP) }
            btnKtpCamera.setOnClickListener { openCamera(Doc.KTP) }
            btnSimGallery.setOnClickListener { pickGallery(Doc.SIM) }
            btnSimCamera.setOnClickListener { openCamera(Doc.SIM) }
        }
        loadImage(Doc.KTP)
        loadImage(Doc.SIM)
    }

    private fun imageOf(doc: Doc): ImageView = if (doc == Doc.KTP) binding.ivKtp else binding.ivSim
    private fun stateOf(doc: Doc): TextView = if (doc == Doc.KTP) binding.tvKtpState else binding.tvSimState

    /** Ambil foto dari Firestore; bila belum ada tampilkan keterangannya. */
    private fun loadImage(doc: Doc) {
        val uid = AuthRepository.currentUid ?: return
        val image = imageOf(doc)
        val state = stateOf(doc)
        image.isVisible = false
        state.isVisible = true
        state.setText(R.string.pf_docs_loading)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = runCatching { DocumentRepository.load(uid, doc.type) }
            if (_binding == null) return@launch
            val bitmap = result.getOrNull()
            when {
                bitmap != null -> {
                    image.setImageBitmap(bitmap)
                    image.isVisible = true
                    state.isVisible = false
                }
                result.isFailure -> state.setText(R.string.pf_docs_error)
                else -> state.setText(R.string.pf_docs_empty)
            }
        }
    }

    private fun pickGallery(doc: Doc) {
        if (uploading) return
        pending = doc
        galleryLauncher.launch("image/*")
    }

    private fun cameraUri(doc: Doc): Uri {
        val ctx = requireContext()
        val dir = File(ctx.cacheDir, "proofs").apply { mkdirs() }
        return FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", File(dir, "dokumen_${doc.type}.jpg"))
    }

    private fun openCamera(doc: Doc) {
        if (uploading) return
        pending = doc
        try {
            cameraLauncher.launch(cameraUri(doc))
        } catch (e: ActivityNotFoundException) {
            showToast(getString(R.string.pf_docs_camera_error))
        }
    }

    private fun upload(doc: Doc, uri: Uri) {
        val uid = AuthRepository.currentUid ?: return
        val ctx = requireContext().applicationContext
        uploading = true
        showToast(getString(R.string.pf_docs_uploading))
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    runCatching {
                        ImageCompressor.fromUri(ctx, uri, DocumentRepository.MAX_UPLOAD_BYTES, 1600)
                    }.getOrNull()
                }
                if (bytes == null) {
                    showToast(getString(R.string.pf_docs_read_error))
                    return@launch
                }
                DocumentRepository.upload(uid, doc.type, bytes)
                if (_binding != null) {
                    showToast(getString(R.string.pf_docs_saved))
                    loadImage(doc)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(friendlyError(e))
            } finally {
                uploading = false
            }
        }
    }

    private fun showToast(message: String) {
        if (_binding == null) return
        binding.tvToast.text = message
        binding.toast.showTemporarily(fromTranslationY = dp(8), durationMs = 2400L)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

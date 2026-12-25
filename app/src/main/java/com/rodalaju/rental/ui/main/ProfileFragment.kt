package com.rodalaju.rental.ui.main

import android.content.DialogInterface
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AuthRepository
import com.rodalaju.rental.data.OrderRepository
import com.rodalaju.rental.data.PaymentInfo
import com.rodalaju.rental.data.ProfileRepository
import com.rodalaju.rental.data.RentalRules
import com.rodalaju.rental.data.SimRepository
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.databinding.FragmentProfileBinding
import com.rodalaju.rental.databinding.ItemProfileDocBinding
import com.rodalaju.rental.databinding.ItemProfileRowBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.openWhatsApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 20. Profil (code_7b6e1a.html): kartu pengguna, status verifikasi KTP & SIM, menu akun / informasi /
 * bantuan, dan keluar. Status dokumen dibaca dari users/{uid} (diisi admin).
 */
class ProfileFragment : Fragment() {

    private enum class DocState { MISSING, WAITING, VALID, REJECTED, EXPIRED }

    private var _binding: FragmentProfileBinding? = null
    private val binding get() = _binding!!
    private var phone: String? = null

    /** Baris "Dasbor Admin" (pemisah + baris); hanya tampil untuk akun admin. */
    private var adminViews: List<View> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        with(binding) {
            btnNotification.setOnClickListener {
                findNavController().navigate(R.id.action_global_notifications)
            }
            btnLogout.setOnClickListener { confirmLogout() }
        }
        buildMenus()
        adminViews.forEach { it.isVisible = UserSession.role == "admin" }
        showVersion()
        renderUser()
        renderDocs()
    }

    override fun onStart() {
        super.onStart()
        // Status dokumen dapat berubah (diverifikasi admin / diunggah ulang di Dokumen Saya).
        viewLifecycleOwner.lifecycleScope.launch {
            SimRepository.refresh()
            val customer = runCatching { OrderRepository.loadCustomer() }.getOrNull()
            if (_binding == null) return@launch
            phone = customer?.phone
            adminViews.forEach { it.isVisible = UserSession.role == "admin" }
            renderUser()
            renderDocs()
        }
    }

    // ---------- Kartu pengguna & dokumen ----------

    private fun renderUser() = with(binding) {
        tvProfileName.text = UserSession.name
        tvProfileEmail.text = AuthRepository.currentEmail.orEmpty()
        tvProfilePhone.isVisible = !phone.isNullOrBlank()
        tvProfilePhone.text = phone.orEmpty()
        badgeVerified.isVisible = ktpState() == DocState.VALID && simState() == DocState.VALID
    }

    private fun ktpState(): DocState = when {
        !UserSession.ktpUploaded -> DocState.MISSING
        UserSession.ktpStatus == "rejected" -> DocState.REJECTED
        UserSession.ktpStatus == "verified" -> DocState.VALID
        else -> DocState.WAITING
    }

    private fun simState(): DocState {
        val expiry = UserSession.simExpiry
        return when {
            !UserSession.simUploaded -> DocState.MISSING
            UserSession.simStatus == "rejected" -> DocState.REJECTED
            expiry != null && expiry.isBefore(LocalDate.now()) -> DocState.EXPIRED
            UserSession.simStatus == "verified" -> DocState.VALID
            else -> DocState.WAITING
        }
    }

    private fun renderDocs() {
        val container = binding.docContainer
        container.removeAllViews()
        val monthYear = DateTimeFormatter.ofPattern("MMM yyyy", Locale("id", "ID"))
        val ktp = ktpState()
        val sim = simState()
        val expiryText = UserSession.simExpiry?.format(monthYear).orEmpty()

        addDocRow(
            R.string.pf_ktp_title, ktp,
            getString(
                when (ktp) {
                    DocState.MISSING -> R.string.pf_ktp_missing
                    DocState.WAITING -> R.string.pf_ktp_waiting
                    DocState.VALID -> R.string.pf_ktp_valid
                    else -> R.string.pf_ktp_rejected
                }
            )
        )
        addDocRow(
            R.string.pf_sim_title, sim,
            when (sim) {
                DocState.MISSING -> getString(R.string.pf_sim_missing)
                DocState.WAITING -> getString(R.string.pf_sim_waiting)
                DocState.VALID ->
                    if (UserSession.simExpiry != null) getString(R.string.pf_sim_valid_until, expiryText)
                    else getString(R.string.pf_sim_valid)
                DocState.REJECTED -> getString(R.string.pf_sim_rejected)
                DocState.EXPIRED -> getString(R.string.pf_sim_expired, expiryText)
            }
        )

        val uploaded = listOf(ktp, sim).count { it == DocState.VALID || it == DocState.WAITING }
        binding.tvDocCount.text = getString(R.string.pf_doc_count, uploaded)

        // Lepas Kunci hanya jika SIM A sah (aturan sama dengan form pemesanan).
        val canSelfDrive = RentalRules.selfDriveBlock(LocalDate.now()) == null
        with(binding) {
            tvDocBanner.setText(if (canSelfDrive) R.string.pf_banner_ok else R.string.pf_banner_no_sim)
            docBanner.backgroundTintList = ColorStateList.valueOf(
                color(if (canSelfDrive) R.color.secondary_fixed else R.color.error_container)
            )
            val fg = color(if (canSelfDrive) R.color.on_secondary_fixed else R.color.on_error_container)
            tvDocBanner.setTextColor(fg)
            icDocBanner.setImageResource(if (canSelfDrive) R.drawable.ic_check_circle else R.drawable.ic_info)
            icDocBanner.imageTintList = ColorStateList.valueOf(fg)
        }
        renderUser()
    }

    private fun addDocRow(title: Int, state: DocState, subtitle: String) {
        val row = ItemProfileDocBinding.inflate(layoutInflater, binding.docContainer, false)
        row.docTitle.setText(title)
        row.docSub.text = subtitle

        val (bg, fg, icon, label) = when (state) {
            DocState.VALID -> Chip(R.color.secondary_fixed, R.color.on_secondary_fixed, R.drawable.ic_check_circle, R.string.pf_state_valid)
            DocState.WAITING -> Chip(R.color.surface_container_high, R.color.on_surface_variant, R.drawable.ic_schedule, R.string.pf_state_waiting)
            DocState.MISSING -> Chip(R.color.error_container, R.color.on_error_container, R.drawable.ic_info, R.string.pf_state_missing)
            DocState.REJECTED -> Chip(R.color.error_container, R.color.on_error_container, R.drawable.ic_info, R.string.pf_state_rejected)
            DocState.EXPIRED -> Chip(R.color.error_container, R.color.on_error_container, R.drawable.ic_info, R.string.pf_state_expired)
        }
        row.docChip.backgroundTintList = ColorStateList.valueOf(color(bg))
        row.docChipIcon.setImageResource(icon)
        row.docChipIcon.imageTintList = ColorStateList.valueOf(color(fg))
        row.docChipText.setText(label)
        row.docChipText.setTextColor(color(fg))
        row.root.setOnClickListener { openDocuments() }
        binding.docContainer.addView(row.root)
    }

    private data class Chip(val bg: Int, val fg: Int, val icon: Int, val label: Int)

    // ---------- Menu ----------

    private fun buildMenus() {
        val account = binding.groupAccount
        addRow(account, R.drawable.ic_person, R.string.pf_edit_profile) { editProfile() }
        addRow(account, R.drawable.ic_badge, R.string.pf_my_docs, R.string.pf_my_docs_sub) { openDocuments() }
        addRow(account, R.drawable.ic_lock, R.string.pf_password) { confirmPasswordReset() }

        // Dasbor Admin: disembunyikan untuk akun biasa (akses data tetap dibatasi Firestore rules).
        val divider = View(requireContext()).apply {
            setBackgroundColor(color(R.color.surface_container_highest))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1).toInt()
            ).apply { marginStart = dp(66).toInt() }
        }
        val adminRow = ItemProfileRowBinding.inflate(layoutInflater, account, false)
        adminRow.rowIcon.setImageResource(R.drawable.ic_security)
        adminRow.rowTitle.setText(R.string.pf_admin)
        adminRow.rowSubtitle.isVisible = true
        adminRow.rowSubtitle.setText(R.string.pf_admin_sub)
        adminRow.rowIconBox.backgroundTintList = ColorStateList.valueOf(color(R.color.secondary_container))
        adminRow.rowIcon.imageTintList = ColorStateList.valueOf(color(R.color.on_secondary_container))
        adminRow.root.setOnClickListener { findNavController().navigate(R.id.action_profile_to_admin) }
        adminViews = listOf(divider, adminRow.root)
        account.addView(divider)
        account.addView(adminRow.root)

        val info = binding.groupInfo
        addRow(info, R.drawable.ic_info, R.string.pf_terms) {
            findNavController().navigate(R.id.action_profile_to_terms)
        }
        addRow(info, R.drawable.ic_security, R.string.pf_privacy) {
            showInfo(R.string.pf_privacy, getString(R.string.pf_privacy_body))
        }

        val help = binding.groupHelp
        addRow(help, R.drawable.ic_help_outline, R.string.pf_faq) {
            showInfo(R.string.pf_faq, getString(R.string.pf_faq_body))
        }
        addRow(
            help, R.drawable.ic_chat, R.string.pf_cs, R.string.pf_cs_sub,
            trailing = R.drawable.ic_open_in_new, highlight = true
        ) { contactCs() }
    }

    private fun addRow(
        group: LinearLayout,
        icon: Int,
        title: Int,
        subtitle: Int? = null,
        trailing: Int = R.drawable.ic_chevron_right,
        highlight: Boolean = false,
        onClick: () -> Unit
    ) {
        if (group.childCount > 0) {
            group.addView(View(requireContext()).apply {
                setBackgroundColor(color(R.color.surface_container_highest))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1).toInt()
                ).apply { marginStart = dp(66).toInt() }
            })
        }
        val row = ItemProfileRowBinding.inflate(layoutInflater, group, false)
        row.rowIcon.setImageResource(icon)
        row.rowTitle.setText(title)
        row.rowSubtitle.isVisible = subtitle != null
        subtitle?.let { row.rowSubtitle.setText(it) }
        row.rowTrailing.setImageResource(trailing)
        if (highlight) {
            row.rowIconBox.backgroundTintList = ColorStateList.valueOf(color(R.color.secondary_container))
            row.rowIcon.imageTintList = ColorStateList.valueOf(color(R.color.on_secondary_container))
        }
        row.root.setOnClickListener { onClick() }
        group.addView(row.root)
    }

    private fun snack(message: String) {
        val bar = Snackbar.make(binding.root, message, Snackbar.LENGTH_SHORT)
        requireActivity().findViewById<View>(R.id.bottomNav)?.takeIf { it.isVisible }?.let { bar.setAnchorView(it) }
        bar.show()
    }

    private fun openDocuments() {
        findNavController().navigate(R.id.action_profile_to_documents)
    }

    // ---------- Edit profil ----------

    private fun editProfile() {
        val ctx = requireContext()
        val name = EditText(ctx).apply {
            hint = getString(R.string.pf_edit_name)
            setText(UserSession.name)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setSingleLine()
        }
        val phoneField = EditText(ctx).apply {
            hint = getString(R.string.pf_edit_phone)
            setText(phone.orEmpty())
            inputType = InputType.TYPE_CLASS_PHONE
            setSingleLine()
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val side = dp(20).toInt()
            setPadding(side, dp(8).toInt(), side, 0)
            addView(name)
            addView(phoneField)
        }
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.pf_edit_title)
            .setView(box)
            .setNegativeButton(R.string.pf_cancel, null)
            .setPositiveButton(R.string.pf_edit_save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val newName = name.text.toString().trim()
                val newPhone = phoneField.text.toString().trim()
                when {
                    newName.isEmpty() -> name.error = getString(R.string.pf_edit_name_error)
                    !ProfileRepository.isValidPhone(newPhone) -> phoneField.error = getString(R.string.pf_edit_phone_error)
                    else -> saveProfile(newName, newPhone) { dialog.dismiss() }
                }
            }
        }
        dialog.show()
    }

    private fun saveProfile(name: String, newPhone: String, onDone: () -> Unit) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                ProfileRepository.update(name, newPhone)
                phone = newPhone
                onDone()
                if (_binding != null) {
                    renderUser()
                    snack(getString(R.string.pf_edit_saved))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_binding != null) snack(friendlyError(e))
            }
        }
    }

    // ---------- Kata sandi ----------

    private fun confirmPasswordReset() {
        val email = AuthRepository.currentEmail ?: return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.pf_pw_title)
            .setMessage(getString(R.string.pf_pw_msg, email))
            .setNegativeButton(R.string.pf_cancel, null)
            .setPositiveButton(R.string.pf_pw_send) { _, _ -> sendPasswordReset(email) }
            .show()
    }

    private fun sendPasswordReset(email: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                AuthRepository.sendPasswordReset(email)
                if (_binding != null) snack(getString(R.string.pf_pw_sent, email))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_binding != null) snack(friendlyError(e))
            }
        }
    }

    // ---------- Informasi, bantuan, keluar ----------

    private fun showInfo(title: Int, body: String) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(body)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun contactCs() {
        if (!requireContext().openWhatsApp(PaymentInfo.CS_WHATSAPP, getString(R.string.pf_cs_text))) {
            snack(getString(R.string.pf_wa_error))
        }
    }

    private fun confirmLogout() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.pf_logout_title)
            .setMessage(R.string.pf_logout_msg)
            .setNegativeButton(R.string.pf_cancel, null)
            .setPositiveButton(R.string.pf_logout_confirm) { _, _ ->
                AuthRepository.logout()
                findNavController().navigate(R.id.action_profile_to_login)
            }
            .show()
    }

    private fun showVersion() {
        val ctx = requireContext()
        @Suppress("DEPRECATION")
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        binding.tvVersion.text = getString(
            R.string.pf_version, info.versionName ?: "-", PackageInfoCompat.getLongVersionCode(info).toInt()
        )
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

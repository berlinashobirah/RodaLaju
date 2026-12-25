package com.rodalaju.rental.ui.admin

import android.app.DatePickerDialog
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Patterns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AdminUser
import com.rodalaju.rental.data.DocumentRepository
import com.rodalaju.rental.data.ProfileRepository
import com.rodalaju.rental.data.UserAdminRepository
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.data.UserTier
import com.rodalaju.rental.databinding.DialogUserAddBinding
import com.rodalaju.rental.databinding.DialogUserReasonBinding
import com.rodalaju.rental.databinding.FragmentAdminUsersBinding
import com.rodalaju.rental.databinding.ItemUserReviewBinding
import com.rodalaju.rental.databinding.ItemUserRowBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.dp
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.openWhatsApp
import com.rodalaju.rental.ui.common.toRupiah
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Kelola Pengguna (admin), tab "Lainnya" di bottom navigation admin.
 *  - Antrean "Verifikasi Identitas Baru": foto e-KTP / SIM, setujui atau tolak.
 *  - Daftar pelanggan: ringkasan transaksi, status dokumen, blokir / buka blokir, detail, hubungi.
 *  - Tambah akun manual (akun pelanggan baru dibuat admin).
 * Data dari Firestore (users + bookings) lewat [UserAdminRepository].
 */
class AdminUsersFragment : Fragment() {

    private enum class Filter(@StringRes val label: Int) {
        ALL(R.string.au_chip_all),
        PENDING(R.string.au_chip_pending),
        VERIFIED(R.string.au_chip_verified),
        BLOCKED(R.string.au_chip_blocked)
    }

    private var _binding: FragmentAdminUsersBinding? = null
    private val binding get() = _binding!!

    private var users: List<AdminUser> = emptyList()
    private var filter = Filter.ALL
    private var query = ""
    private var busy = false
    private val chips = LinkedHashMap<Filter, TextView>()

    /** Foto dokumen yang sudah dimuat ("uid:ktp" / "uid:sim") agar tidak diunduh ulang saat daftar digambar ulang. */
    private val docCache = HashMap<String, Bitmap>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentAdminUsersBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (UserSession.role != "admin") {
            Toast.makeText(requireContext(), R.string.ad_denied, Toast.LENGTH_SHORT).show()
            findNavController().popBackStack()
            return
        }
        with(binding) {
            btnRefresh.setOnClickListener { load(spinner = false) }
            btnRetry.setOnClickListener { load(spinner = true) }
            btnAdd.setOnClickListener { showAddDialog() }
            btnClear.setOnClickListener { etSearch.setText("") }
            btnReset.setOnClickListener {
                etSearch.setText("")
                filter = Filter.ALL
                render()
            }
            etSearch.doAfterTextChanged {
                query = it?.toString().orEmpty().trim().lowercase()
                btnClear.isVisible = query.isNotEmpty()
                render()
            }
        }
        buildChips()
        load(spinner = true)
    }

    // ---------- Muat ----------

    private fun load(spinner: Boolean) {
        if (spinner) {
            binding.errorBox.isVisible = false
            binding.progress.isVisible = true
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                users = UserAdminRepository.load()
                binding.progress.isVisible = false
                binding.errorBox.isVisible = false
                binding.scroll.visibility = View.VISIBLE
                binding.btnAdd.isVisible = true
                render()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _binding?.let { b ->
                    b.progress.isVisible = false
                    if (users.isEmpty()) {
                        b.scroll.visibility = View.INVISIBLE
                        b.btnAdd.isVisible = false
                        b.errorBox.isVisible = true
                    } else {
                        toast(friendlyError(e))
                    }
                }
            }
        }
    }

    /** Jalankan satu aksi tulis (satu per satu), tampilkan hasilnya, lalu muat ulang daftar. */
    private fun act(successMessage: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        binding.progress.isVisible = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                block()
                toast(successMessage)
                load(spinner = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(friendlyError(e))
            } finally {
                busy = false
                _binding?.progress?.isVisible = false
            }
        }
    }

    // ---------- Tampilan ----------

    private fun matches(u: AdminUser): Boolean {
        if (query.isEmpty()) return true
        return listOf(u.name, u.email, u.phone, u.code).any { it.lowercase().contains(query) }
    }

    private fun render() {
        if (_binding == null) return
        renderChips()
        val found = users.filter { matches(it) }
        val pending = found.filter { it.needsReview }
        val others = found.filter {
            !it.needsReview && when (filter) {
                Filter.ALL -> true
                Filter.PENDING -> false
                Filter.VERIFIED -> it.verified && !it.blocked
                Filter.BLOCKED -> it.blocked
            }
        }

        val showPending = (filter == Filter.ALL || filter == Filter.PENDING) && pending.isNotEmpty()
        binding.pendingSection.isVisible = showPending
        binding.pendingContainer.removeAllViews()
        if (showPending) {
            binding.tvPendingBadge.text = getString(R.string.au_pending_badge, pending.size)
            pending.forEach { binding.pendingContainer.addView(bindReview(it).root) }
        }

        binding.listSection.isVisible = others.isNotEmpty()
        binding.listContainer.removeAllViews()
        others.forEach { binding.listContainer.addView(bindRow(it).root) }
        binding.tvCount.text = getString(R.string.au_list_count, others.size)

        val empty = !showPending && others.isEmpty()
        binding.emptyBox.isVisible = empty
        binding.tvEmptySub.setText(if (users.isEmpty()) R.string.au_none_yet else R.string.au_empty_sub)
        binding.btnReset.isVisible = users.isNotEmpty()
    }

    private fun buildChips() {
        Filter.values().forEach { key ->
            val chip = layoutInflater.inflate(R.layout.item_quick_chip, binding.chipRow, false) as TextView
            chip.setOnClickListener {
                filter = key
                render()
            }
            binding.chipRow.addView(chip)
            chips[key] = chip
        }
    }

    private fun renderChips() {
        chips.forEach { (key, view) ->
            val count = when (key) {
                Filter.ALL -> users.size
                Filter.PENDING -> users.count { it.needsReview }
                Filter.VERIFIED -> users.count { it.verified && !it.blocked && !it.needsReview }
                Filter.BLOCKED -> users.count { it.blocked }
            }
            view.text = getString(key.label, count)
            val selected = key == filter
            view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected_amber else R.drawable.bg_chip_unselected)
            view.setTextColor(color(if (selected) R.color.on_secondary_container else R.color.on_surface_variant))
        }
    }

    private fun initialsOf(name: String): String {
        val words = name.trim().split(" ").filter { it.isNotEmpty() }
        return words.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
    }

    private fun dateOf(millis: Long?): String =
        millis?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().format(DATE) }
            ?: getString(R.string.au_dash)

    private fun docState(uploaded: Boolean, status: String?, expired: Boolean = false): String = when {
        !uploaded -> getString(R.string.au_ds_none)
        status == "rejected" -> getString(R.string.au_ds_rejected)
        status == "verified" && expired -> getString(R.string.au_ds_expired)
        status == "verified" -> getString(R.string.au_ds_valid)
        else -> getString(R.string.au_ds_checking)
    }

    // ---------- Kartu antrean verifikasi ----------

    private fun bindReview(u: AdminUser): ItemUserReviewBinding {
        val b = ItemUserReviewBinding.inflate(layoutInflater, binding.pendingContainer, false)
        b.tvInitials.text = initialsOf(u.name)
        b.tvName.text = u.name
        b.tvCode.text = u.code
        b.tvSubmitted.text = getString(R.string.au_registered, dateOf(u.createdAtMillis))

        // Mode: dengan SIM (review manual) atau tanpa SIM (hanya layanan Dengan Sopir)
        if (u.simUploaded) {
            b.tvMode.setText(R.string.au_mode_manual)
            b.tvMode.backgroundTintList = ColorStateList.valueOf(color(R.color.secondary_fixed))
            b.tvMode.setTextColor(color(R.color.on_secondary_fixed))
        } else {
            b.tvMode.setText(R.string.au_mode_nosim)
            b.tvMode.backgroundTintList = ColorStateList.valueOf(color(R.color.surface_container_high))
            b.tvMode.setTextColor(color(R.color.on_surface_variant))
        }

        loadDoc(u.uid, "ktp", b.imgKtp, b.tvKtpState, R.string.au_doc_ktp)
        b.boxSim.isVisible = u.simUploaded
        b.noteNoSim.isVisible = !u.simUploaded
        if (u.simUploaded) loadDoc(u.uid, "sim", b.imgSim, b.tvSimState, R.string.au_doc_sim)

        b.btnApprove.setText(if (u.simUploaded) R.string.au_approve else R.string.au_approve_ktp)
        b.btnApprove.setOnClickListener { confirmApprove(u) }
        b.btnReject.setOnClickListener { confirmReject(u) }
        return b
    }

    private fun loadDoc(uid: String, type: String, img: ImageView, state: TextView, @StringRes title: Int) {
        val key = "$uid:$type"
        docCache[key]?.let {
            showDoc(img, state, it, title)
            return
        }
        state.setText(R.string.au_doc_loading)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val bmp = DocumentRepository.load(uid, type)
                if (bmp == null) {
                    state.setText(R.string.au_doc_missing)
                } else {
                    docCache[key] = bmp
                    showDoc(img, state, bmp, title)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.setText(R.string.au_doc_failed)
            }
        }
    }

    private fun showDoc(img: ImageView, state: TextView, bmp: Bitmap, @StringRes title: Int) {
        img.setImageBitmap(bmp)
        state.setText(R.string.au_doc_tap)
        img.setOnClickListener { previewDoc(bmp, getString(title)) }
    }

    private fun previewDoc(bmp: Bitmap, title: String) {
        val ctx = context ?: return
        val view = ImageView(ctx).apply {
            setImageBitmap(bmp)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = ctx.dp(8).toInt()
            setPadding(pad, pad, pad, pad)
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(title)
            .setView(view)
            .setPositiveButton(R.string.au_close, null)
            .show()
    }

    // ---------- Setujui / tolak ----------

    private fun confirmApprove(u: AdminUser) {
        val needSim = u.simUploaded && u.simStatus != "verified"
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.au_approve_title, u.name))
            .setMessage(if (needSim) R.string.au_approve_msg_both else R.string.au_approve_msg_ktp)
            .setPositiveButton(R.string.au_approve_do) { _, _ ->
                if (needSim) pickSimExpiry(u) { expiry -> approve(u, expiry) } else approve(u, null)
            }
            .setNegativeButton(R.string.au_cancel, null)
            .show()
    }

    /** Tanggal berakhirnya SIM menentukan apakah penyewa boleh Lepas Kunci (lihat RentalRules). */
    private fun pickSimExpiry(u: AdminUser, onPicked: (LocalDate) -> Unit) {
        val start = u.simExpiry ?: LocalDate.now().plusYears(3)
        DatePickerDialog(
            requireContext(),
            { _, year, month, day -> onPicked(LocalDate.of(year, month + 1, day)) },
            start.year, start.monthValue - 1, start.dayOfMonth
        ).apply {
            datePicker.minDate = System.currentTimeMillis() - 1000L
            show()
        }
    }

    private fun approve(u: AdminUser, simExpiry: LocalDate?) {
        val ktp = u.ktpUploaded && u.ktpStatus != "verified"
        val sim = u.simUploaded && u.simStatus != "verified"
        act(getString(R.string.au_approved, u.name)) {
            UserAdminRepository.approve(u.uid, ktp, sim, simExpiry)
        }
    }

    private fun confirmReject(u: AdminUser) {
        val keys = mutableListOf<String>()
        val labels = mutableListOf<String>()
        if (u.ktpUploaded && u.ktpStatus == null) {
            keys += "ktp"
            labels += getString(R.string.au_doc_ktp)
        }
        if (u.simUploaded && u.simStatus == null) {
            keys += "sim"
            labels += getString(R.string.au_doc_sim)
        }
        if (keys.isEmpty()) return
        val checked = BooleanArray(keys.size) { true }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.au_reject_title, u.name))
            .setMultiChoiceItems(labels.toTypedArray(), checked) { _, index, isChecked -> checked[index] = isChecked }
            .setPositiveButton(R.string.au_reject_do) { _, _ ->
                val chosen = keys.filterIndexed { i, _ -> checked[i] }
                if (chosen.isEmpty()) {
                    toast(getString(R.string.au_reject_none))
                } else {
                    act(getString(R.string.au_rejected, u.name)) {
                        UserAdminRepository.reject(u.uid, "ktp" in chosen, "sim" in chosen)
                    }
                }
            }
            .setNegativeButton(R.string.au_cancel, null)
            .show()
    }

    // ---------- Kartu pengguna ----------

    private fun bindRow(u: AdminUser): ItemUserRowBinding {
        val b = ItemUserRowBinding.inflate(layoutInflater, binding.listContainer, false)
        b.tvInitials.text = initialsOf(u.name)
        b.tvName.text = u.name
        b.tvEmail.text = u.email
        b.tvEmail.isVisible = u.email.isNotBlank()

        // Lencana avatar + lencana keanggotaan
        b.icVerified.isVisible = u.verified && !u.blocked
        when {
            u.blocked -> {
                b.avatarBadge.isVisible = true
                b.avatarBadge.setImageResource(R.drawable.ic_block)
                b.avatarBadge.backgroundTintList = ColorStateList.valueOf(color(R.color.error))
                b.avatarBadge.imageTintList = ColorStateList.valueOf(color(R.color.on_primary))
                b.tvInitials.alpha = 0.55f
                setPill(b.tvTier, R.string.au_blocked, R.color.error_container, R.color.on_error_container)
            }
            u.tier == UserTier.GOLD -> {
                b.avatarBadge.isVisible = true
                b.avatarBadge.setImageResource(R.drawable.ic_star)
                b.avatarBadge.backgroundTintList = ColorStateList.valueOf(color(R.color.secondary_container))
                b.avatarBadge.imageTintList = ColorStateList.valueOf(color(R.color.primary))
                setPill(b.tvTier, R.string.au_tier_gold, R.color.secondary_fixed, R.color.on_secondary_fixed)
            }
            u.tier == UserTier.SILVER ->
                setPill(b.tvTier, R.string.au_tier_silver, R.color.surface_container_high, R.color.on_surface_variant)
            else ->
                setPill(b.tvTier, R.string.au_tier_new, R.color.primary_fixed, R.color.on_primary_fixed)
        }
        b.tvMeta.text = getString(R.string.au_trips, u.completedTrips)

        // Ringkasan
        b.tvSpent.text = u.totalSpent.toRupiah()
        b.tvDocs.text = getString(
            R.string.au_docs_line,
            docState(u.ktpUploaded, u.ktpStatus),
            docState(u.simUploaded, u.simStatus, u.simExpired)
        )
        b.boxBlock.isVisible = u.blocked
        if (u.blocked) {
            b.tvBlockReason.text = u.blockReason?.let { getString(R.string.au_block_reason, it) }
                ?: getString(R.string.au_block_reason_none)
        }

        // Aksi
        b.btnDetail.setOnClickListener { showDetail(u) }
        if (u.blocked) {
            b.btnSecondary.setText(R.string.au_btn_unblock)
            b.btnSecondary.setIconResource(R.drawable.ic_lock_open)
            b.btnSecondary.setOnClickListener { confirmUnblock(u) }
        } else {
            b.btnSecondary.setText(R.string.au_btn_contact)
            b.btnSecondary.setIconResource(R.drawable.ic_chat)
            b.btnSecondary.setOnClickListener { contact(u) }
        }
        b.btnMenu.setOnClickListener { showMenu(u, it) }
        return b
    }

    private fun setPill(view: TextView, @StringRes text: Int, @ColorRes bg: Int, @ColorRes fg: Int) {
        view.setText(text)
        view.backgroundTintList = ColorStateList.valueOf(color(bg))
        view.setTextColor(color(fg))
    }

    private fun showMenu(u: AdminUser, anchor: View) {
        val menu = PopupMenu(requireContext(), anchor)
        menu.menu.add(0, MENU_DETAIL, 0, R.string.au_menu_detail)
        if (u.blocked) menu.menu.add(0, MENU_UNBLOCK, 1, R.string.au_menu_unblock)
        else menu.menu.add(0, MENU_BLOCK, 1, R.string.au_menu_block)
        if (!u.needsReview && (u.ktpUploaded || u.simUploaded)) {
            menu.menu.add(0, MENU_RECHECK, 2, R.string.au_menu_recheck)
        }
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_DETAIL -> showDetail(u)
                MENU_BLOCK -> showBlockDialog(u)
                MENU_UNBLOCK -> confirmUnblock(u)
                MENU_RECHECK -> confirmRecheck(u)
            }
            true
        }
        menu.show()
    }

    // ---------- Detail & hubungi ----------

    private fun showDetail(u: AdminUser) {
        fun line(@StringRes label: Int, value: String) =
            getString(R.string.au_detail_line, getString(label), value.ifBlank { getString(R.string.au_dash) })

        val simText = docState(u.simUploaded, u.simStatus, u.simExpired).let { state ->
            val expiry = u.simExpiry
            if (expiry != null && u.simStatus == "verified") {
                getString(R.string.au_sim_until, state, expiry.format(DATE))
            } else state
        }
        val lines = mutableListOf(
            line(R.string.au_l_code, u.code),
            line(R.string.au_l_email, u.email),
            line(R.string.au_l_phone, u.phone),
            line(R.string.au_l_joined, dateOf(u.createdAtMillis)),
            line(R.string.au_l_ktp, docState(u.ktpUploaded, u.ktpStatus)),
            line(R.string.au_l_sim, simText),
            line(R.string.au_l_done, u.completedTrips.toString()),
            line(R.string.au_l_active, u.activeTrips.toString()),
            line(R.string.au_l_spent, u.totalSpent.toRupiah())
        )
        if (u.blocked) {
            lines += u.blockReason?.let { getString(R.string.au_block_reason, it) }
                ?: getString(R.string.au_block_reason_none)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(u.name)
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton(R.string.au_close, null)
            .setNeutralButton(R.string.au_btn_contact) { _, _ -> contact(u) }
            .show()
    }

    private fun contact(u: AdminUser) {
        if (u.phone.isBlank()) {
            toast(getString(R.string.au_no_phone))
            return
        }
        val ok = requireContext().openWhatsApp(u.phone, getString(R.string.au_wa_text, u.name))
        if (!ok) toast(getString(R.string.au_wa_fail))
    }

    // ---------- Blokir ----------

    private fun showBlockDialog(u: AdminUser) {
        val form = DialogUserReasonBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.au_block_title, u.name))
            .setView(form.root)
            .setPositiveButton(R.string.au_block_do, null)   // diisi di bawah agar dialog tidak menutup saat input salah
            .setNegativeButton(R.string.au_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val reason = form.etReason.text?.toString().orEmpty().trim()
                if (reason.length < 5) {
                    form.etReason.error = getString(R.string.au_reason_short)
                } else {
                    dialog.dismiss()
                    act(getString(R.string.au_blocked_done, u.name)) {
                        UserAdminRepository.setBlocked(u.uid, true, reason)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmUnblock(u: AdminUser) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.au_unblock_title, u.name))
            .setMessage(R.string.au_unblock_msg)
            .setPositiveButton(R.string.au_btn_unblock) { _, _ ->
                act(getString(R.string.au_unblocked, u.name)) {
                    UserAdminRepository.setBlocked(u.uid, false, null)
                }
            }
            .setNegativeButton(R.string.au_cancel, null)
            .show()
    }

    private fun confirmRecheck(u: AdminUser) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.au_recheck_title, u.name))
            .setMessage(R.string.au_recheck_msg)
            .setPositiveButton(R.string.au_recheck_do) { _, _ ->
                act(getString(R.string.au_recheck_done, u.name)) {
                    UserAdminRepository.resetReview(u.uid)
                }
            }
            .setNegativeButton(R.string.au_cancel, null)
            .show()
    }

    // ---------- Tambah akun manual ----------

    private fun showAddDialog() {
        val form = DialogUserAddBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.au_add_title)
            .setView(form.root)
            .setPositiveButton(R.string.au_add_do, null)
            .setNegativeButton(R.string.au_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = form.etName.text?.toString().orEmpty().trim()
                val email = form.etEmail.text?.toString().orEmpty().trim()
                val phone = form.etPhone.text?.toString().orEmpty().trim()
                val password = form.etPassword.text?.toString().orEmpty()

                form.etName.error = if (name.isEmpty()) getString(R.string.au_err_name) else null
                form.etEmail.error = if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) getString(R.string.au_err_email) else null
                form.etPhone.error = if (!ProfileRepository.isValidPhone(phone)) getString(R.string.au_err_phone) else null
                form.etPassword.error = if (password.length < 6) getString(R.string.au_err_password) else null

                val valid = listOf(form.etName, form.etEmail, form.etPhone, form.etPassword).all { it.error == null }
                if (valid) {
                    dialog.dismiss()
                    val appContext = requireContext().applicationContext
                    act(getString(R.string.au_added, name)) {
                        UserAdminRepository.createAccount(appContext, name, email, phone, password)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun toast(text: String) {
        context?.let { Toast.makeText(it, text, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        chips.clear()
        docCache.clear()
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        val ID: Locale = Locale("id", "ID")
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", ID)

        const val MENU_DETAIL = 1
        const val MENU_BLOCK = 2
        const val MENU_UNBLOCK = 3
        const val MENU_RECHECK = 4
    }
}

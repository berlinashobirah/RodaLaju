package com.rodalaju.rental.ui.admin

import android.app.DatePickerDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.fragment.app.setFragmentResult
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.rodalaju.rental.R
import com.rodalaju.rental.data.DriverAdminRepository
import com.rodalaju.rental.data.DriverForm
import com.rodalaju.rental.databinding.DialogDriverFormBinding
import com.rodalaju.rental.ui.common.friendlyError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Bottom sheet tambah / edit driver (admin). Profil publik ditulis ke drivers/{id}; NIK, nomor WhatsApp,
 * dan rekening BCA ke drivers/{id}/private/info (hanya admin). Layar pemanggil diberi tahu lewat
 * Fragment Result [REQUEST_KEY].
 */
class DriverFormSheet : BottomSheetDialogFragment() {

    private var _binding: DialogDriverFormBinding? = null
    private val binding get() = _binding!!

    private val simTypes = listOf("A", "B1", "B2")
    private val statusKeys = listOf("active", "leave")

    private var driverId: String? = null
    private var birth: LocalDate? = null
    private var simExpiry: LocalDate = LocalDate.now().plusYears(3)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = DialogDriverFormBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            state = BottomSheetBehavior.STATE_EXPANDED
            skipCollapsed = true
        }
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        driverId = arguments?.getString(ARG_ID)
        val existing = driverId?.let { DriverAdminRepository.byId(it) }

        with(binding) {
            tvTitle.setText(if (existing == null) R.string.drf_title_new else R.string.drf_title_edit)
            btnClose.setOnClickListener { dismiss() }
            btnSave.setOnClickListener { save() }

            fill(spSimType, simTypes.map { "SIM $it" })
            fill(spStatus, listOf(R.string.drf_status_active, R.string.drf_status_leave).map { getString(it) })

            tvBirth.setOnClickListener { pickDate(birth ?: LocalDate.of(1990, 1, 1)) { birth = it; showDates() } }
            tvSimExpiry.setOnClickListener { pickDate(simExpiry) { simExpiry = it; showDates() } }

            if (existing != null) {
                val p = existing.profile
                etName.setText(p.name)
                etCity.setText(p.city.orEmpty())
                etSpecialty.setText(p.specialty.orEmpty())
                etCerts.setText(p.certificates.joinToString(", "))
                etExp.setText(p.experienceYears?.toString().orEmpty())
                spSimType.setSelection(simTypes.indexOf(p.simType ?: "A").coerceAtLeast(0))
                spStatus.setSelection(if (existing.onLeave) 1 else 0)
                cbSim.isChecked = p.simVerified
                cbSkck.isChecked = p.skckVerified
                birth = existing.birthDate
                p.simExpiry?.let { simExpiry = it }
                etPhone.setText(existing.phone.orEmpty())
                // Data privat lain (NIK, rekening) dibaca terpisah.
                viewLifecycleOwner.lifecycleScope.launch {
                    val priv = DriverAdminRepository.loadPrivate(p.id)
                    if (_binding == null || priv == null) return@launch
                    etNik.setText(priv.nik.orEmpty())
                    if (etPhone.text.isNullOrBlank()) etPhone.setText(priv.phone.orEmpty())
                    etBank.setText(priv.bankAccount.orEmpty())
                }
            }
            showDates()
        }
    }

    private fun fill(sp: Spinner, items: List<String>) {
        sp.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, items)
    }

    private fun showDates() {
        if (_binding == null) return
        binding.tvBirth.text = birth?.format(DATE).orEmpty()
        binding.tvSimExpiry.text = simExpiry.format(DATE)
    }

    private fun pickDate(initial: LocalDate, onPicked: (LocalDate) -> Unit) {
        DatePickerDialog(
            requireContext(),
            { _, y, m, d -> onPicked(LocalDate.of(y, m + 1, d)) },
            initial.year, initial.monthValue - 1, initial.dayOfMonth
        ).show()
    }

    private fun save() {
        with(binding) {
            val name = etName.text.toString().trim().replace(Regex("\\s+"), " ")
            val nik = etNik.text.toString().filter(Char::isDigit)
            val phone = etPhone.text.toString().filter { it.isDigit() || it == '+' }
            val phoneDigits = phone.count(Char::isDigit)
            val exp = etExp.text.toString().toIntOrNull()
            val bank = etBank.text.toString().filter(Char::isDigit)
            var ok = true
            if (name.isEmpty()) { etName.error = getString(R.string.drf_err_name); ok = false }
            if (nik.isNotEmpty() && nik.length != 16) { etNik.error = getString(R.string.drf_err_nik); ok = false }
            if (phoneDigits !in 9..15) { etPhone.error = getString(R.string.drf_err_phone); ok = false }
            if (etExp.text.isNotEmpty() && (exp == null || exp !in 0..60)) { etExp.error = getString(R.string.drf_err_exp); ok = false }
            if (bank.isNotEmpty() && bank.length !in 6..20) { etBank.error = getString(R.string.drf_err_bank); ok = false }
            if (simExpiry.isBefore(LocalDate.now())) {
                Toast.makeText(requireContext(), R.string.drf_err_sim_expired, Toast.LENGTH_LONG).show(); ok = false
            }
            val b = birth
            if (b != null && b.isAfter(LocalDate.now().minusYears(21))) {
                Toast.makeText(requireContext(), R.string.drf_err_birth, Toast.LENGTH_LONG).show(); ok = false
            }
            if (!ok) return

            val form = DriverForm(
                id = driverId,
                name = name,
                birthDate = birth,
                city = etCity.text.toString().trim(),
                simType = simTypes[spSimType.selectedItemPosition],
                simExpiry = simExpiry,
                simVerified = cbSim.isChecked,
                skckVerified = cbSkck.isChecked,
                experienceYears = exp,
                specialty = etSpecialty.text.toString().trim(),
                certificates = etCerts.text.toString().split(",").map { it.trim() }.filter { it.isNotEmpty() },
                status = statusKeys[spStatus.selectedItemPosition],
                nik = nik,
                phone = phone,
                bankAccount = bank
            )
            val isNew = driverId == null
            btnSave.isEnabled = false
            btnSave.setText(R.string.drf_saving)
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val saved = withTimeoutOrNull(15_000L) { DriverAdminRepository.save(form); true }
                    if (saved == true) {
                        Toast.makeText(
                            requireContext(),
                            if (isNew) R.string.drf_saved_new else R.string.drf_saved_edit,
                            Toast.LENGTH_SHORT
                        ).show()
                        setFragmentResult(REQUEST_KEY, bundleOf())
                        dismiss()
                    } else {
                        restoreButton()
                        Toast.makeText(requireContext(), R.string.ac_save_timeout, Toast.LENGTH_LONG).show()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    restoreButton()
                    Toast.makeText(requireContext(), friendlyError(e), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun restoreButton() {
        if (_binding == null) return
        binding.btnSave.isEnabled = true
        binding.btnSave.setText(R.string.drf_save)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val TAG = "DriverFormSheet"
        const val REQUEST_KEY = "driver_form_result"
        private const val ARG_ID = "driverId"
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale("id", "ID"))

        /** [driverId] null = driver baru. */
        fun newInstance(driverId: String? = null) = DriverFormSheet().apply {
            arguments = bundleOf(ARG_ID to driverId)
        }
    }
}

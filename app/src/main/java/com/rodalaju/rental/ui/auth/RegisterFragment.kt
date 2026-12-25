package com.rodalaju.rental.ui.auth

import androidx.navigation.fragment.findNavController
import android.view.ViewGroup
import android.view.LayoutInflater
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.util.Patterns
import android.view.View
import android.widget.EditText
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AuthRepository
import com.rodalaju.rental.databinding.FragmentRegisterBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.friendlyError
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class RegisterFragment : Fragment() {

    private var _binding: FragmentRegisterBinding? = null
    private val binding get() = _binding!!
    private var passwordVisible = false
    private lateinit var bars: List<View>

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentRegisterBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        passwordVisible = false


        bars = listOf(binding.bar1, binding.bar2, binding.bar3, binding.bar4)

        binding.btnBack.setOnClickListener { findNavController().navigateUp() }
        binding.btnLoginLink.setOnClickListener { findNavController().popBackStack() }
        binding.btnTogglePassword.setOnClickListener { togglePasswordVisibility() }

        binding.password.addTextChangedListener(watcher {
            checkPasswordStrength(it)
            checkPasswordMatch()
        })
        binding.confirmPassword.addTextChangedListener(watcher { checkPasswordMatch() })

        binding.btnRegister.setOnClickListener { submit() }

        checkPasswordStrength("")
    }

    private fun watcher(onChanged: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = onChanged(s?.toString().orEmpty())
    }

    private fun togglePasswordVisibility() {
        passwordVisible = !passwordVisible
        val method = if (passwordVisible) {
            HideReturnsTransformationMethod.getInstance()
        } else {
            PasswordTransformationMethod.getInstance()
        }
        binding.password.transformationMethod = method
        binding.password.setSelection(binding.password.text?.length ?: 0)
        binding.btnTogglePassword.setImageResource(
            if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility
        )
    }

    /** Skor 0-4 -> 4 bar (amber), label + warna status. */
    private fun checkPasswordStrength(value: String) {
        bars.forEach { tintBar(it, R.color.surface_container_highest) }

        if (value.isEmpty()) {
            setStrength(R.string.strength_empty, R.color.outline_variant)
            return
        }

        var score = 0
        if (value.length >= 8) score++
        if (value.any { it.isUpperCase() }) score++
        if (value.any { it.isDigit() }) score++
        if (value.any { !it.isLetterOrDigit() }) score++

        val barColor = if (score <= 1) R.color.error else R.color.secondary_container
        bars.take(score.coerceAtLeast(1)).forEach { tintBar(it, barColor) }

        when (score) {
            0, 1 -> setStrength(R.string.strength_weak, R.color.error)
            2 -> setStrength(R.string.strength_fair, R.color.secondary)
            3 -> setStrength(R.string.strength_strong, R.color.tertiary)
            else -> setStrength(R.string.strength_very, R.color.tertiary)
        }
    }

    private fun tintBar(bar: View, @ColorRes colorRes: Int) {
        ViewCompat.setBackgroundTintList(bar, ColorStateList.valueOf(color(colorRes)))
    }

    private fun setStrength(@StringRes text: Int, @ColorRes colorRes: Int) {
        binding.strengthStatus.setText(text)
        binding.strengthStatus.setTextColor(color(colorRes))
        ImageViewCompat.setImageTintList(binding.strengthIcon, ColorStateList.valueOf(color(colorRes)))
    }

    private fun checkPasswordMatch() {
        val pwd = binding.password.text.toString()
        val confirm = binding.confirmPassword.text.toString()

        val (indicator, message, messageColor) = when {
            confirm.isEmpty() -> Triple(R.color.outline_variant, R.string.match_default, R.color.on_surface_variant)
            pwd == confirm -> Triple(R.color.tertiary, R.string.match_ok, R.color.tertiary)
            else -> Triple(R.color.error, R.string.match_bad, R.color.error)
        }
        ImageViewCompat.setImageTintList(binding.matchIcon, ColorStateList.valueOf(color(indicator)))
        binding.matchMessage.setText(message)
        binding.matchMessage.setTextColor(color(messageColor))
        ImageViewCompat.setImageTintList(
            binding.matchMessageIcon, ColorStateList.valueOf(color(messageColor))
        )
    }

    private fun submit() {
        val name = binding.fullName.text.toString().trim()
        val email = binding.email.text.toString().trim()
        val phone = binding.phone.text.toString().filter { it.isDigit() }.removePrefix("0")
        val password = binding.password.text.toString()
        val confirm = binding.confirmPassword.text.toString()

        when {
            name.isEmpty() -> fail(binding.fullName, R.string.error_name_required)
            !Patterns.EMAIL_ADDRESS.matcher(email).matches() -> fail(binding.email, R.string.error_email_invalid)
            phone.length !in 9..12 -> fail(binding.phone, R.string.error_phone_invalid)
            password.length < 8 -> fail(binding.password, R.string.error_password_short)
            password != confirm -> fail(binding.confirmPassword, R.string.error_password_mismatch)
            !binding.agreementCheckbox.isChecked ->
                Snackbar.make(binding.root, R.string.error_agreement, Snackbar.LENGTH_SHORT).show()
            else -> {
                binding.btnRegister.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        AuthRepository.register(name, email, "+62$phone", password)
                        Snackbar.make(binding.root, R.string.reg_success, Snackbar.LENGTH_SHORT).show()
                        delay(1200L)
                        goToUpload()
                    } catch (e: Exception) {
                        binding.btnRegister.isEnabled = true
                        Snackbar.make(binding.root, friendlyError(e), Snackbar.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun fail(field: EditText, @StringRes message: Int) {
        field.error = getString(message)
        field.requestFocus()
    }

    /** Alur desain: Registrasi -> Unggah Dokumen -> Selesai. */
    private fun goToUpload() {
        findNavController().navigate(R.id.action_register_to_upload)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

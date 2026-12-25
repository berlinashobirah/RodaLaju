package com.rodalaju.rental.ui.auth

import androidx.navigation.fragment.findNavController
import android.view.ViewGroup
import android.view.LayoutInflater
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.util.Patterns
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import androidx.annotation.ColorRes
import androidx.fragment.app.Fragment
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.rodalaju.rental.R
import com.rodalaju.rental.data.AppData
import com.rodalaju.rental.data.AuthRepository
import com.rodalaju.rental.data.UserSession
import com.rodalaju.rental.databinding.FragmentLoginBinding
import com.rodalaju.rental.ui.common.color
import com.rodalaju.rental.ui.common.friendlyError
import com.rodalaju.rental.ui.common.prefetchCarImages
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class LoginFragment : Fragment() {

    private var _binding: FragmentLoginBinding? = null
    private val binding get() = _binding!!
    private var passwordVisible = false
    private var isAdmin = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentLoginBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        passwordVisible = false
        if (isAdmin) selectRole(admin = true)


        binding.roleCustomer.setOnClickListener { selectRole(admin = false) }
        binding.roleAdmin.setOnClickListener { selectRole(admin = true) }

        // Ikon ikut berwarna saat field fokus (seperti highlightField() di HTML)
        binding.identityInput.setOnFocusChangeListener { _, focus -> highlight(binding.iconIdentity, focus) }
        binding.passwordInput.setOnFocusChangeListener { _, focus -> highlight(binding.iconPassword, focus) }

        binding.btnTogglePassword.setOnClickListener { togglePasswordVisibility() }
        binding.passwordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else {
                false
            }
        }
        binding.btnLogin.setOnClickListener { submit() }
        binding.btnForgot.setOnClickListener { forgotPassword() }
        binding.btnRegister.setOnClickListener {
            findNavController().navigate(R.id.action_login_to_register)
        }
    }

    private fun selectRole(admin: Boolean) {
        isAdmin = admin
        styleRole(binding.roleCustomer, binding.iconCustomer, binding.textCustomer, selected = !admin)
        styleRole(binding.roleAdmin, binding.iconAdmin, binding.textAdmin, selected = admin)

        binding.roleBadge.setText(if (admin) R.string.badge_admin else R.string.badge_customer)
        ViewCompat.setBackgroundTintList(
            binding.roleBadge,
            ColorStateList.valueOf(color(if (admin) R.color.secondary_fixed else R.color.primary_fixed))
        )
        binding.roleBadge.setTextColor(
            color(if (admin) R.color.on_secondary_container else R.color.primary_container)
        )
        binding.btnLogin.setText(if (admin) R.string.login_submit_admin else R.string.login_submit)
    }

    private fun styleRole(container: View, icon: ImageView, label: android.widget.TextView, selected: Boolean) {
        container.setBackgroundResource(if (selected) R.drawable.bg_pill_primary_container else 0)
        val c = color(if (selected) R.color.on_primary else R.color.on_surface_variant)
        ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(c))
        label.setTextColor(c)
    }

    private fun highlight(icon: ImageView, active: Boolean) {
        @ColorRes val c = if (active) R.color.primary_container else R.color.outline
        ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(color(c)))
    }

    private fun togglePasswordVisibility() {
        passwordVisible = !passwordVisible
        with(binding.passwordInput) {
            transformationMethod = if (passwordVisible) {
                HideReturnsTransformationMethod.getInstance()
            } else {
                PasswordTransformationMethod.getInstance()
            }
            setSelection(text?.length ?: 0)
        }
        binding.btnTogglePassword.setImageResource(
            if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility
        )
    }

    private fun forgotPassword() {
        val email = binding.identityInput.text.toString().trim()
        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            Snackbar.make(binding.root, R.string.login_forgot_empty, Snackbar.LENGTH_SHORT).show()
            binding.identityInput.requestFocus()
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                AuthRepository.sendPasswordReset(email)
                Snackbar.make(binding.root, getString(R.string.login_forgot_sent, email), Snackbar.LENGTH_LONG).show()
            } catch (e: Exception) {
                Snackbar.make(binding.root, friendlyError(e), Snackbar.LENGTH_LONG).show()
            }
        }
    }

    private fun submit() {
        val email = binding.identityInput.text.toString().trim()
        val password = binding.passwordInput.text.toString()

        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            binding.identityInput.error = getString(R.string.error_identifier_invalid)
            binding.identityInput.requestFocus()
            return
        }
        if (password.length < MIN_PASSWORD) {
            binding.passwordInput.error = getString(R.string.error_password_short)
            binding.passwordInput.requestFocus()
            return
        }

        with(binding.btnLogin) {
            isEnabled = false
            icon = null
            setText(R.string.login_verifying)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val profile = AuthRepository.login(email, password)

                // Tab "Admin" hanya untuk akun ber-role admin (role disimpan di Firestore)
                if (isAdmin && profile.role != "admin") {
                    AuthRepository.logout()
                    resetLoginButton()
                    Snackbar.make(binding.root, "Akun ini bukan akun admin.", Snackbar.LENGTH_LONG).show()
                    return@launch
                }

                with(binding.btnLogin) {
                    setText(R.string.login_success)
                    setIconResource(R.drawable.ic_check_circle)
                    backgroundTintList = ColorStateList.valueOf(color(R.color.secondary))
                }
                AppData.preload()   // muat daftar mobil & favorit dari Firestore
                context?.let { prefetchCarImages(it) }
                delay(600L)
                onLoggedIn()
            } catch (e: Exception) {
                resetLoginButton()
                Snackbar.make(binding.root, friendlyError(e), Snackbar.LENGTH_LONG).show()
            }
        }
    }

    private fun onLoggedIn() {
        resetLoginButton()
        val nav = findNavController()
        // Selalu masuk ke Beranda dulu (login dihapus dari back stack)...
        nav.navigate(R.id.action_login_to_home)
        // ...lalu untuk akun admin lanjut ke Dashboard Admin, sehingga tombol kembali
        // di dashboard tetap punya tujuan (Beranda) dan tidak membuat layar kosong.
        if (UserSession.role == "admin") nav.navigate(R.id.adminDashboardFragment)
    }

    private fun resetLoginButton() {
        with(binding.btnLogin) {
            isEnabled = true
            setText(if (isAdmin) R.string.login_submit_admin else R.string.login_submit)
            setIconResource(R.drawable.ic_arrow_forward)
            backgroundTintList = ColorStateList.valueOf(color(R.color.primary_container))
        }
    }

    private companion object {
        const val MIN_PASSWORD = 8
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

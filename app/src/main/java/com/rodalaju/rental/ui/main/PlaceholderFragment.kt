package com.rodalaju.rental.ui.main

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.rodalaju.rental.R
import com.rodalaju.rental.databinding.FragmentPlaceholderBinding

/** Tab yang belum dibuat (Pesanan, Favorit). Judul diambil dari label di nav_graph.xml. */
class PlaceholderFragment : Fragment() {

    private var _binding: FragmentPlaceholderBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPlaceholderBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val title = findNavController().currentDestination?.label?.toString().orEmpty()
        binding.tvPlaceholder.text = getString(R.string.placeholder_soon, title)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

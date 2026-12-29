package com.genzlabs.clipperstudio.ui.studios

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.databinding.FragmentStudiosHubBinding

class StudiosHubFragment : Fragment() {
    private var _binding: FragmentStudiosHubBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentStudiosHubBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.cardVoiceStudio.setOnClickListener { findNavController().navigate(R.id.action_studios_to_voice) }
        binding.cardMotionLab.setOnClickListener { findNavController().navigate(R.id.action_studios_to_motion) }
        binding.cardAgents.setOnClickListener { findNavController().navigate(R.id.action_studios_to_agents) }
        binding.cardPhotoStudio.setOnClickListener { findNavController().navigate(R.id.action_studios_to_photo) }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

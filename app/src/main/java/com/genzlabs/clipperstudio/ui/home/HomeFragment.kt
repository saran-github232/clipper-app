package com.genzlabs.clipperstudio.ui.home

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.data.db.dao.ProjectDao
import com.genzlabs.clipperstudio.data.db.entity.ProjectEntity
import com.genzlabs.clipperstudio.databinding.FragmentHomeBinding
import com.genzlabs.clipperstudio.media.OverlayRenderer
import com.genzlabs.clipperstudio.ui.common.TimecodeFormatter
import com.genzlabs.clipperstudio.ui.timeline.TimelineEditorActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class HomeFragment : Fragment() {
    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    @Inject lateinit var projectDao: ProjectDao
    @Inject lateinit var overlayRenderer: OverlayRenderer

    private var projects: List<ProjectEntity> = emptyList()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.tvFreeStorage.text = "${TimecodeFormatter.formatBytes(overlayRenderer.freeBytes())} free"

        binding.tileBatch.setOnClickListener { findNavController().navigate(R.id.batchFragment) }
        binding.tileVoice.setOnClickListener { findNavController().navigate(R.id.voiceStudioFragment) }
        binding.tileMotion.setOnClickListener { findNavController().navigate(R.id.motionLabFragment) }
        binding.tileAgents.setOnClickListener { findNavController().navigate(R.id.agentsFragment) }

        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val card = layoutInflater.inflate(R.layout.item_project_card, parent, false)
                return object : RecyclerView.ViewHolder(card) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val p = projects[position]
                holder.itemView.findViewById<TextView>(R.id.tvProjName).text = p.name
                holder.itemView.findViewById<TextView>(R.id.tvProjMeta).text =
                    "${p.frameId} · ${p.fps} fps · ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(p.updatedAt))}"
                holder.itemView.setOnClickListener {
                    startActivity(Intent(requireContext(), TimelineEditorActivity::class.java).putExtra("project_id", p.id))
                }
            }

            override fun getItemCount(): Int = projects.size
        }

        binding.rvProjects.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.rvProjects.adapter = adapter

        binding.btnCreateProject.setOnClickListener {
            val rawName = binding.etProjectName.text?.toString()?.trim().orEmpty()
            val name = rawName.ifBlank { "Untitled Sequence" }
            val entity = ProjectEntity(id = UUID.randomUUID().toString(), name = name)
            viewLifecycleOwner.lifecycleScope.launch {
                projectDao.upsert(entity)
                binding.etProjectName.setText("")
                startActivity(Intent(requireContext(), TimelineEditorActivity::class.java).putExtra("project_id", entity.id))
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                projectDao.observeAll().collect { list ->
                    projects = list
                    binding.tvRecentTitle.text = "Recent projects (${list.size})"
                    binding.tvEmptyProjects.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

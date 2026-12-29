package com.genzlabs.clipperstudio.ui.home

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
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
import com.genzlabs.clipperstudio.data.prefs.UserPreferences
import com.genzlabs.clipperstudio.databinding.FragmentHomeBinding
import com.genzlabs.clipperstudio.domain.logic.ClipPlanner
import com.genzlabs.clipperstudio.media.OverlayRenderer
import com.genzlabs.clipperstudio.ui.common.TimecodeFormatter
import com.genzlabs.clipperstudio.ui.timeline.TimelineEditorActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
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
    @Inject lateinit var userPreferences: UserPreferences

    private var allProjects: List<ProjectEntity> = emptyList()
    private var filteredProjects: List<ProjectEntity> = emptyList()
    private var searchQuery: String = ""

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val freeBytes = overlayRenderer.freeBytes()
        binding.tvFreeStorage.text = "${TimecodeFormatter.formatBytes(freeBytes)} free"
        if (freeBytes < ClipPlanner.MIN_FREE_SPACE_BYTES) {
            binding.tvFreeStorage.setBackgroundResource(R.drawable.bg_pill_danger)
        }

        binding.cardQuickS2V.setOnClickListener { findNavController().navigate(R.id.scriptToVideoFragment) }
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
                val p = filteredProjects[position]
                holder.itemView.findViewById<TextView>(R.id.tvProjName).text = p.name
                holder.itemView.findViewById<TextView>(R.id.tvProjMeta).text =
                    "${p.frameId} · ${p.fps} fps · ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(p.updatedAt))}"
                holder.itemView.setOnClickListener {
                    startActivity(Intent(requireContext(), TimelineEditorActivity::class.java).putExtra("project_id", p.id))
                }
                holder.itemView.setOnLongClickListener {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle("Delete project?")
                        .setMessage("Remove \"${p.name}\" from recent projects? Original media stays safe.")
                        .setPositiveButton("Delete") { _, _ ->
                            viewLifecycleOwner.lifecycleScope.launch { projectDao.deleteById(p.id) }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                    true
                }
            }

            override fun getItemCount(): Int = filteredProjects.size
        }

        binding.rvProjects.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.rvProjects.adapter = adapter

        binding.etSearchProjects.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                applyFilter(adapter)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.btnCreateProject.setOnClickListener {
            val rawName = binding.etProjectName.text?.toString()?.trim().orEmpty()
            val name = rawName.ifBlank { "Untitled Sequence" }
            viewLifecycleOwner.lifecycleScope.launch {
                val prefs = userPreferences.preferences.first()
                val entity = ProjectEntity(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    frameId = if (prefs.frame == "auto") "9:16" else prefs.frame,
                    fps = prefs.fps,
                    backgroundHex = prefs.backgroundHex,
                )
                projectDao.upsert(entity)
                binding.etProjectName.setText("")
                startActivity(Intent(requireContext(), TimelineEditorActivity::class.java).putExtra("project_id", entity.id))
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                projectDao.observeAll().collect { list ->
                    allProjects = list
                    applyFilter(adapter)
                }
            }
        }
    }

    private fun applyFilter(adapter: RecyclerView.Adapter<*>) {
        filteredProjects = if (searchQuery.isEmpty()) allProjects
        else allProjects.filter { it.name.contains(searchQuery, ignoreCase = true) }
        binding.tvRecentTitle.text = "Recent projects (${allProjects.size})"
        binding.tvEmptyProjects.visibility = if (filteredProjects.isEmpty()) View.VISIBLE else View.GONE
        binding.tvEmptyProjects.text = if (allProjects.isEmpty()) {
            "Your first frame starts here.\nCreate a sequence above or open Batch Clips, Script to Video, or Voice Studio."
        } else {
            "No projects match \"$searchQuery\"."
        }
        adapter.notifyDataSetChanged()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

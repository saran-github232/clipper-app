package com.genzlabs.clipperstudio.ui.review

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.genzlabs.clipperstudio.databinding.DialogReviewClipBinding
import com.genzlabs.clipperstudio.media.MediaStoreExporter
import com.genzlabs.clipperstudio.media.ZipBundler
import com.genzlabs.clipperstudio.ui.clipeditor.ClipEditorActivity
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Full Review Clip modal matching web Batch → Review:
 * live ExoPlayer, PrecisionScrubber, part switcher, Preview last 10s, Edit clip,
 * Save MP4 to Gallery, Share ZIP (MP4+SRT), Share SRT.
 */
class ReviewClipDialogFragment : DialogFragment() {

    private var _binding: DialogReviewClipBinding? = null
    private val binding get() = _binding!!
    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var outputs: List<JSONObject> = emptyList()
    private var currentIdx = 0

    var onDismissedAfterReview: (() -> Unit)? = null

    private val tick = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && _binding != null) {
                val dur = (p.duration.takeIf { it > 0 } ?: 1L) / 1000.0
                val cur = (p.currentPosition.coerceAtLeast(0L)) / 1000.0
                binding.reviewScrubber.updateState(dur, cur, p.isPlaying)
                handler.postDelayed(this, 200L)
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = DialogReviewClipBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val raw = arguments?.getString(ARG_OUTPUTS).orEmpty()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: JSONArray()
        outputs = (0 until arr.length()).map { arr.getJSONObject(it) }
        if (outputs.isEmpty()) {
            dismiss()
            return
        }

        player = ExoPlayer.Builder(requireContext()).build().also {
            binding.reviewPlayerView.player = it
        }

        binding.spReviewPart.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            outputs.map { o ->
                val label = o.optString("label")
                if (label.isNotBlank()) "${o.optString("name")} · $label" else o.optString("name")
            },
        )
        binding.spReviewPart.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) = loadPart(pos)
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.reviewScrubber.onSeek = { sec -> player?.seekTo((sec * 1000).toLong()) }
        binding.reviewScrubber.onTogglePlay = { player?.let { if (it.isPlaying) it.pause() else it.play() } }

        binding.btnLast10s.setOnClickListener {
            val dur = player?.duration ?: 0L
            if (dur > 0) {
                player?.seekTo((dur - 10_000L).coerceAtLeast(0L))
                player?.play()
            }
        }

        binding.btnEditOverlay.setOnClickListener {
            val path = outputs[currentIdx].optString("path")
            startActivity(Intent(requireContext(), ClipEditorActivity::class.java).putExtra("video_path", path))
        }

        binding.btnSaveMp4.setOnClickListener {
            val cur = outputs[currentIdx]
            val f = File(cur.optString("path"))
            val name = cur.optString("name", "clip.mp4")
            if (!f.exists()) {
                toast("Preview file is missing or expired. Render again.")
                return@setOnClickListener
            }
            viewLifecycleOwner.lifecycleScope.launch {
                MediaStoreExporter.saveVideoToGallery(requireContext(), f, name)
                toast("Saved $name to Movies/ClipperStudio")
            }
        }

        binding.btnShareZip.setOnClickListener {
            val files = outputs.flatMap { o ->
                listOfNotNull(
                    File(o.optString("path")).takeIf { it.exists() },
                    o.optString("subtitlePath").takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() },
                )
            }
            if (files.isEmpty()) {
                toast("No files available to zip.")
                return@setOnClickListener
            }
            val zip = ZipBundler.bundle(files, File(requireContext().cacheDir, "exports/clipper-review-${System.currentTimeMillis()}.zip"))
            shareFile(zip, "application/zip")
        }

        binding.btnShareSrt.setOnClickListener {
            val srtPath = outputs[currentIdx].optString("subtitlePath")
            val srtFile = File(srtPath)
            if (srtPath.isBlank() || !srtFile.exists()) {
                toast("No SRT captions attached to this clip.")
                return@setOnClickListener
            }
            shareFile(srtFile, "text/plain")
        }

        binding.btnCloseReview.setOnClickListener { dismiss() }
        handler.post(tick)
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun loadPart(index: Int) {
        currentIdx = index
        val o = outputs[index]
        val f = File(o.optString("path"))
        binding.tvReviewTitle.text = o.optString("name", "Review")
        val hasSrt = o.optString("subtitlePath").isNotBlank() && File(o.optString("subtitlePath")).exists()
        binding.btnShareSrt.isEnabled = hasSrt
        if (f.exists()) {
            player?.setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
            player?.prepare()
        } else {
            toast("Preview file missing or expired.")
        }
    }

    private fun shareFile(file: File, mime: String) {
        val uri = FileProvider.getUriForFile(requireContext(), "${requireContext().packageName}.fileprovider", file)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Share ${file.name}"))
    }

    private fun toast(msg: String) = Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()

    override fun onDismiss(dialog: android.content.DialogInterface) {
        val act = activity
        if (act != null && !act.isChangingConfigurations && !act.isFinishing) {
            onDismissedAfterReview?.invoke()
        }
        super.onDismiss(dialog)
    }

    override fun onDestroyView() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_OUTPUTS = "outputs_json"
        fun newInstance(outputsJson: String) = ReviewClipDialogFragment().apply {
            arguments = Bundle().apply { putString(ARG_OUTPUTS, outputsJson) }
        }
    }
}

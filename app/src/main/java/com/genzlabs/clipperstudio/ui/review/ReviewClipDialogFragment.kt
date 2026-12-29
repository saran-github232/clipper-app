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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.genzlabs.clipperstudio.databinding.DialogReviewClipBinding
import com.genzlabs.clipperstudio.media.MediaStoreExporter
import com.genzlabs.clipperstudio.media.ZipBundler
import com.genzlabs.clipperstudio.ui.clipeditor.ClipEditorActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Full Review Clip modal matching web Batch -> Review:
 * live ExoPlayer, PrecisionScrubber, part switcher, Preview last 10s, Edit clip,
 * Save MP4 to Gallery, off-main-thread Share ZIP (MP4+SRT), Share SRT.
 */
class ReviewClipDialogFragment : DialogFragment() {

    private var _binding: DialogReviewClipBinding? = null
    private val binding get() = _binding!!
    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var outputs: List<JSONObject> = emptyList()
    private var currentIdx = 0
    private var tickerRunning = false

    var onDismissedAfterReview: (() -> Unit)? = null

    private val tick = object : Runnable {
        override fun run() {
            val p = player
            val b = _binding
            if (p == null || b == null || !isResumed) {
                tickerRunning = false
                return
            }
            val dur = (p.duration.takeIf { it > 0 } ?: 1L) / 1000.0
            val cur = (p.currentPosition.coerceAtLeast(0L)) / 1000.0
            b.reviewScrubber.updateState(dur, cur, p.isPlaying)
            if (p.isPlaying) {
                handler.postDelayed(this, 250L)
            } else {
                tickerRunning = false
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
        outputs = (0 until arr.length()).mapNotNull { runCatching { arr.getJSONObject(it) }.getOrNull() }
        if (outputs.isEmpty()) {
            dismissAllowingStateLoss()
            return
        }

        runCatching {
            player = ExoPlayer.Builder(requireContext()).build().also { exo ->
                binding.reviewPlayerView.player = exo
                exo.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        val b = _binding ?: return
                        val dur = (exo.duration.takeIf { it > 0 } ?: 1L) / 1000.0
                        b.reviewScrubber.updateState(dur, exo.currentPosition.coerceAtLeast(0L) / 1000.0, isPlaying)
                        if (isPlaying) startTicker()
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        toast("Preview error: ${error.cause?.message ?: error.errorCodeName}")
                    }
                })
            }
        }.onFailure {
            toast("Video player unavailable: ${it.message ?: "unknown error"}")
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

        binding.reviewScrubber.onSeek = { sec -> player?.seekTo((sec * 1000).toLong().coerceAtLeast(0L)) }
        binding.reviewScrubber.onTogglePlay = {
            player?.let {
                if (it.isPlaying) it.pause() else {
                    if (it.playbackState == Player.STATE_ENDED) it.seekTo(0L)
                    it.play()
                    startTicker()
                }
            }
        }

        binding.btnLast10s.setOnClickListener {
            val dur = player?.duration ?: 0L
            if (dur > 0) {
                player?.seekTo((dur - 10_000L).coerceAtLeast(0L))
                player?.play()
                startTicker()
            }
        }

        binding.btnEditOverlay.setOnClickListener {
            val path = outputs.getOrNull(currentIdx)?.optString("path").orEmpty()
            if (path.isBlank() || !File(path).exists()) {
                toast("Preview file is missing or expired.")
                return@setOnClickListener
            }
            runCatching {
                startActivity(Intent(requireContext(), ClipEditorActivity::class.java).putExtra("video_path", path))
            }.onFailure {
                toast("Unable to open clip editor.")
            }
        }

        binding.btnSaveMp4.setOnClickListener {
            val cur = outputs.getOrNull(currentIdx) ?: return@setOnClickListener
            val f = File(cur.optString("path"))
            val name = cur.optString("name", "clip.mp4")
            if (!f.exists()) {
                toast("Preview file is missing or expired. Render again.")
                return@setOnClickListener
            }
            binding.btnSaveMp4.isEnabled = false
            val appCtx = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                runCatching {
                    val uri = MediaStoreExporter.saveVideoToGallery(appCtx, f, name)
                    if (isAdded) {
                        toast(if (uri != null) "Saved $name to Movies/ClipperStudio" else "Failed to save video to Gallery.")
                    }
                }.onFailure {
                    if (isAdded) toast("Save failed: ${it.message ?: "storage error"}")
                }
                _binding?.btnSaveMp4?.isEnabled = true
            }
        }

        binding.btnShareZip.setOnClickListener {
            val snapshot = outputs.toList()
            val cacheDir = requireContext().cacheDir
            binding.btnShareZip.isEnabled = false
            toast("Creating ZIP bundle…")
            viewLifecycleOwner.lifecycleScope.launch {
                runCatching {
                    val zip = withContext(Dispatchers.IO) {
                        val files = snapshot.flatMap { o ->
                            listOfNotNull(
                                File(o.optString("path")).takeIf { it.exists() },
                                o.optString("subtitlePath").takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() },
                            )
                        }
                        if (files.isEmpty()) error("No files available to zip.")
                        ZipBundler.bundle(files, File(cacheDir, "exports/clipper-review-${System.currentTimeMillis()}.zip"))
                    }
                    if (isAdded) shareFile(zip, "application/zip")
                }.onFailure {
                    if (isAdded) toast(it.message ?: "Failed to create ZIP.")
                }
                _binding?.btnShareZip?.isEnabled = true
            }
        }

        binding.btnShareSrt.setOnClickListener {
            val srtPath = outputs.getOrNull(currentIdx)?.optString("subtitlePath").orEmpty()
            val srtFile = File(srtPath)
            if (srtPath.isBlank() || !srtFile.exists()) {
                toast("No SRT captions attached to this clip.")
                return@setOnClickListener
            }
            shareFile(srtFile, "text/plain")
        }

        binding.btnCloseReview.setOnClickListener { dismissAllowingStateLoss() }
    }

    private fun startTicker() {
        if (!tickerRunning && isResumed && _binding != null) {
            tickerRunning = true
            handler.post(tick)
        }
    }

    private fun stopTicker() {
        tickerRunning = false
        handler.removeCallbacks(tick)
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun loadPart(index: Int) {
        val o = outputs.getOrNull(index) ?: return
        currentIdx = index
        val f = File(o.optString("path"))
        binding.tvReviewTitle.text = o.optString("name", "Review")
        val hasSrt = o.optString("subtitlePath").isNotBlank() && File(o.optString("subtitlePath")).exists()
        binding.btnShareSrt.isEnabled = hasSrt
        if (f.exists()) {
            runCatching {
                player?.setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
                player?.prepare()
            }.onFailure {
                toast("Unable to play clip: ${it.message ?: "unsupported format"}")
            }
        } else {
            toast("Preview file missing or expired.")
        }
    }

    private fun shareFile(file: File, mime: String) {
        runCatching {
            val ctx = requireContext()
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = mime
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                    "Share ${file.name}",
                ),
            )
        }.onFailure {
            toast("Share failed: ${it.message ?: "no app available"}")
        }
    }

    private fun toast(msg: String) {
        context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onPause() {
        stopTicker()
        runCatching { player?.pause() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (player?.isPlaying == true) startTicker()
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        val act = activity
        if (act != null && !act.isChangingConfigurations && !act.isFinishing && !act.isDestroyed) {
            onDismissedAfterReview?.invoke()
        }
        super.onDismiss(dialog)
    }

    override fun onDestroyView() {
        stopTicker()
        runCatching { player?.release() }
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

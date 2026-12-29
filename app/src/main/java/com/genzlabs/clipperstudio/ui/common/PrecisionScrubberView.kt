package com.genzlabs.clipperstudio.ui.common

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.FrameLayout
import android.widget.SeekBar
import com.genzlabs.clipperstudio.databinding.ViewPrecisionScrubberBinding
import kotlin.math.max
import kotlin.math.min

/**
 * Custom dual-bar video scrubber ported from src/components/precision-scrubber.tsx.
 * Full bar + zoomed fine bar (±30s / ±2m / ±5m) + exact 1s / 5s / 1m step buttons.
 */
class PrecisionScrubberView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val binding = ViewPrecisionScrubberBinding.inflate(LayoutInflater.from(context), this, true)

    private var durationSec: Double = 0.0
    private var currentSec: Double = 0.0
    private var anchorSec: Double = 0.0
    private var fineWindowSec: Double = 120.0
    private var draggingFine = false
    private var draggingFull = false

    var onSeek: ((Double) -> Unit)? = null
    var onTogglePlay: (() -> Unit)? = null

    init {
        binding.chip30s.setOnClickListener { setFineWindow(30.0, "±30s") }
        binding.chip2m.setOnClickListener { setFineWindow(120.0, "±2m") }
        binding.chip5m.setOnClickListener { setFineWindow(300.0, "±5m") }

        binding.btnBack1m.setOnClickListener { step(-60.0) }
        binding.btnBack5s.setOnClickListener { step(-5.0) }
        binding.btnBack1s.setOnClickListener { step(-1.0) }
        binding.btnPlayPause.setOnClickListener { onTogglePlay?.invoke() }
        binding.btnFwd1s.setOnClickListener { step(1.0) }
        binding.btnFwd5s.setOnClickListener { step(5.0) }
        binding.btnFwd1m.setOnClickListener { step(60.0) }

        binding.seekFull.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && durationSec > 0) {
                    val target = (progress / 1000.0) * durationSec
                    currentSec = target
                    anchorSec = target
                    updateLabels()
                    onSeek?.invoke(target)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) { draggingFull = true }
            override fun onStopTrackingTouch(seekBar: SeekBar?) { draggingFull = false }
        })

        binding.seekFine.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && durationSec > 0) {
                    val winStart = max(0.0, anchorSec - fineWindowSec)
                    val winEnd = min(durationSec, anchorSec + fineWindowSec)
                    val span = max(0.1, winEnd - winStart)
                    val target = winStart + (progress / 1000.0) * span
                    currentSec = target
                    updateLabels()
                    onSeek?.invoke(target)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) { draggingFine = true }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                draggingFine = false
                anchorSec = currentSec
                updateLabels()
            }
        })
    }

    private fun setFineWindow(sec: Double, label: String) {
        fineWindowSec = sec
        anchorSec = currentSec
        binding.tvFineLabel.text = "Fine scrub ($label)"
        updateLabels()
    }

    private fun step(deltaSec: Double) {
        if (durationSec <= 0) return
        val next = (currentSec + deltaSec).coerceIn(0.0, durationSec)
        currentSec = next
        anchorSec = next
        updateLabels()
        onSeek?.invoke(next)
    }

    fun updateState(durationSec: Double, currentSec: Double, isPlaying: Boolean) {
        this.durationSec = max(0.0, durationSec)
        if (!draggingFull && !draggingFine) {
            this.currentSec = currentSec.coerceIn(0.0, max(0.0, this.durationSec))
            this.anchorSec = this.currentSec
        }
        binding.btnPlayPause.text = if (isPlaying) "❚❚" else "▶"
        updateLabels()
    }

    private fun updateLabels() {
        binding.tvFullTime.text = "${TimecodeFormatter.formatSec(currentSec)} / ${TimecodeFormatter.formatSec(durationSec)}"
        if (!draggingFull && durationSec > 0) {
            binding.seekFull.progress = ((currentSec / durationSec) * 1000.0).toInt().coerceIn(0, 1000)
        }
        if (!draggingFine && durationSec > 0) {
            val winStart = max(0.0, anchorSec - fineWindowSec)
            val winEnd = min(durationSec, anchorSec + fineWindowSec)
            val span = max(0.1, winEnd - winStart)
            binding.seekFine.progress = (((currentSec - winStart) / span) * 1000.0).toInt().coerceIn(0, 1000)
        }
    }
}

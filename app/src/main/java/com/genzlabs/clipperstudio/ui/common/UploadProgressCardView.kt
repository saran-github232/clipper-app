package com.genzlabs.clipperstudio.ui.common

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.FrameLayout
import com.genzlabs.clipperstudio.databinding.ViewUploadProgressBinding

class UploadProgressCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val binding = ViewUploadProgressBinding.inflate(LayoutInflater.from(context), this, true)
    var onCancel: (() -> Unit)? = null

    init {
        binding.btnUploadCancel.setOnClickListener { onCancel?.invoke() }
    }

    fun update(name: String, phase: String, loadedBytes: Long, totalBytes: Long, speedBps: Long) {
        val pct = if (totalBytes > 0) ((loadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
        binding.tvUploadName.text = name
        binding.tvUploadPhase.text = phase
        binding.tvUploadPercent.text = "$pct%"
        binding.pbUpload.progress = pct
        val eta = if (speedBps > 0 && totalBytes > loadedBytes) {
            "${((totalBytes - loadedBytes) / speedBps).coerceAtLeast(1L)}s ETA"
        } else "Almost done"
        binding.tvUploadMetrics.text = "${TimecodeFormatter.formatBytes(loadedBytes)} / ${TimecodeFormatter.formatBytes(totalBytes)} · ${TimecodeFormatter.formatBytes(speedBps)}/s · $eta"
    }
}

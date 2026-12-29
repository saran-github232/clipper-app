package com.genzlabs.clipperstudio.ui.photo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.genzlabs.clipperstudio.databinding.FragmentPhotoStudioBinding
import com.genzlabs.clipperstudio.media.MediaStoreExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * OOM-safe Photo Studio: live preview renders off the Main thread (debounced on Dispatchers.Default)
 * using a downsampled bitmap (max 1280px) for smooth slider dragging; Export PNG applies edits at full resolution.
 */
class PhotoStudioFragment : Fragment() {
    private var _binding: FragmentPhotoStudioBinding? = null
    private val binding get() = _binding!!

    private var sourceUri: Uri? = null
    private var previewBase: Bitmap? = null
    private var renderJob: Job? = null
    private var brightness = 100
    private var contrast = 100
    private var saturation = 100
    private var rotation = 0
    private var flipH = false

    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) loadImage(uri)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentPhotoStudioBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.btnOpenPhoto.setOnClickListener {
            runCatching {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }.onFailure {
                toast("Unable to open image picker.")
            }
        }
        val sbListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (_binding == null) return
                brightness = binding.seekBrightness.progress
                contrast = binding.seekContrast.progress
                saturation = binding.seekSaturation.progress
                binding.tvBrightness.text = "Brightness: $brightness%"
                binding.tvContrast.text = "Contrast: $contrast%"
                binding.tvSaturation.text = "Saturation: $saturation%"
                schedulePreviewRender()
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        }
        binding.seekBrightness.setOnSeekBarChangeListener(sbListener)
        binding.seekContrast.setOnSeekBarChangeListener(sbListener)
        binding.seekSaturation.setOnSeekBarChangeListener(sbListener)

        binding.btnRotateLeft.setOnClickListener { rotation = (rotation + 270) % 360; schedulePreviewRender(immediate = true) }
        binding.btnRotateRight.setOnClickListener { rotation = (rotation + 90) % 360; schedulePreviewRender(immediate = true) }
        binding.btnFlipH.setOnClickListener { flipH = !flipH; schedulePreviewRender(immediate = true) }
        binding.btnResetPhoto.setOnClickListener {
            brightness = 100; contrast = 100; saturation = 100; rotation = 0; flipH = false
            binding.seekBrightness.progress = 100
            binding.seekContrast.progress = 100
            binding.seekSaturation.progress = 100
            binding.etPhotoText.setText("")
            schedulePreviewRender(immediate = true)
        }
        binding.etPhotoText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = schedulePreviewRender()
            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.btnExportPng.setOnClickListener { exportFullResolutionPng() }
    }

    private fun loadImage(uri: Uri) {
        val appCtx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val bmp = withContext(Dispatchers.IO) { decodeSampled(appCtx, uri, maxSide = 1280) }
                    ?: error("Could not decode image.")
                sourceUri = uri
                previewBase = bmp
                schedulePreviewRender(immediate = true)
            }.onFailure {
                if (isAdded) toast(it.message ?: "Failed to open photo.")
            }
        }
    }

    private fun decodeSampled(appCtx: android.content.Context, uri: Uri, maxSide: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        appCtx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        val largest = maxOf(opts.outWidth, opts.outHeight)
        while (largest / sample > maxSide) sample *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        return appCtx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }

    private fun renderBitmap(
        src: Bitmap,
        caption: String,
        bVal: Int,
        cVal: Int,
        sVal: Int,
        rot: Int,
        flip: Boolean,
    ): Bitmap {
        val swapped = rot % 180 != 0
        val w = if (swapped) src.height else src.width
        val h = if (swapped) src.width else src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val satMatrix = ColorMatrix().apply { setSaturation(sVal / 100f) }
        val c = cVal / 100f
        val b = (bVal - 100) * 2.55f
        val t = (1f - c) * 128f + b
        val bcMatrix = ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, t,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        satMatrix.postConcat(bcMatrix)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(satMatrix) }
        val matrix = Matrix().apply {
            postTranslate(-src.width / 2f, -src.height / 2f)
            postRotate(rot.toFloat())
            postScale(if (flip) -1f else 1f, 1f)
            postTranslate(w / 2f, h / 2f)
        }
        canvas.drawBitmap(src, matrix, paint)

        if (caption.isNotEmpty()) {
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = maxOf(22f, w / 24f)
                isFakeBoldText = true
                textAlign = Paint.Align.CENTER
            }
            val stroke = Paint(fill).apply {
                style = Paint.Style.STROKE
                strokeWidth = maxOf(3f, w / 300f)
                color = Color.BLACK
            }
            canvas.drawText(caption, w / 2f, h * 0.90f, stroke)
            canvas.drawText(caption, w / 2f, h * 0.90f, fill)
        }
        return out
    }

    private fun schedulePreviewRender(immediate: Boolean = false) {
        val src = previewBase ?: return
        val b0 = _binding ?: return
        val caption = b0.etPhotoText.text?.toString()?.trim().orEmpty()
        val br = brightness; val co = contrast; val sa = saturation; val rot = rotation; val flip = flipH
        renderJob?.cancel()
        renderJob = viewLifecycleOwner.lifecycleScope.launch {
            if (!immediate) delay(32L)
            val rendered = withContext(Dispatchers.Default) {
                runCatching { renderBitmap(src, caption, br, co, sa, rot, flip) }.getOrNull()
            }
            if (rendered != null && _binding != null && isAdded) {
                _binding?.ivPhotoPreview?.setImageBitmap(rendered)
            }
        }
    }

    private fun exportFullResolutionPng() {
        val uri = sourceUri ?: run {
            toast("Open an image first.")
            return
        }
        val caption = binding.etPhotoText.text?.toString()?.trim().orEmpty()
        val br = brightness; val co = contrast; val sa = saturation; val rot = rotation; val flip = flipH
        val appCtx = requireContext().applicationContext
        binding.btnExportPng.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val outFile = withContext(Dispatchers.IO) {
                    val full = decodeSampled(appCtx, uri, maxSide = 4096) ?: error("Unable to read image.")
                    val edited = renderBitmap(full, caption, br, co, sa, rot, flip)
                    val file = File(appCtx.cacheDir, "exports/photo-${System.currentTimeMillis()}.png")
                    file.parentFile?.mkdirs()
                    FileOutputStream(file).use { edited.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    full.recycle()
                    edited.recycle()
                    file
                }
                MediaStoreExporter.savePngToGallery(appCtx, outFile, outFile.name)
                if (isAdded) toast("Saved ${outFile.name} to Pictures/ClipperStudio")
            }.onFailure {
                if (isAdded) toast(it.message ?: "Export failed.")
            }
            _binding?.btnExportPng?.isEnabled = true
        }
    }

    private fun toast(msg: String) {
        context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        renderJob?.cancel()
        renderJob = null
        previewBase = null
        super.onDestroyView()
        _binding = null
    }
}

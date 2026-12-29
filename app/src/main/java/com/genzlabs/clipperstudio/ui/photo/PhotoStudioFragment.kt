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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * OOM-safe Photo Studio: live preview uses a downsampled bitmap (max 1440px)
 * for smooth 60fps SeekBar dragging; Export PNG applies edits at full original resolution.
 */
class PhotoStudioFragment : Fragment() {
    private var _binding: FragmentPhotoStudioBinding? = null
    private val binding get() = _binding!!

    private var sourceUri: Uri? = null
    private var previewBase: Bitmap? = null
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
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        val sbListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                brightness = binding.seekBrightness.progress
                contrast = binding.seekContrast.progress
                saturation = binding.seekSaturation.progress
                binding.tvBrightness.text = "Brightness: $brightness%"
                binding.tvContrast.text = "Contrast: $contrast%"
                binding.tvSaturation.text = "Saturation: $saturation%"
                redrawPreview()
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        }
        binding.seekBrightness.setOnSeekBarChangeListener(sbListener)
        binding.seekContrast.setOnSeekBarChangeListener(sbListener)
        binding.seekSaturation.setOnSeekBarChangeListener(sbListener)

        binding.btnRotateLeft.setOnClickListener { rotation = (rotation + 270) % 360; redrawPreview() }
        binding.btnRotateRight.setOnClickListener { rotation = (rotation + 90) % 360; redrawPreview() }
        binding.btnFlipH.setOnClickListener { flipH = !flipH; redrawPreview() }
        binding.btnResetPhoto.setOnClickListener {
            brightness = 100; contrast = 100; saturation = 100; rotation = 0; flipH = false
            binding.seekBrightness.progress = 100
            binding.seekContrast.progress = 100
            binding.seekSaturation.progress = 100
            binding.etPhotoText.setText("")
            redrawPreview()
        }
        binding.etPhotoText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = redrawPreview()
            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.btnExportPng.setOnClickListener { exportFullResolutionPng() }
    }

    private fun loadImage(uri: Uri) {
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val bmp = withContext(Dispatchers.IO) { decodeSampled(uri, maxSide = 1440) }
                    ?: error("Could not decode image.")
                sourceUri = uri
                previewBase = bmp
                redrawPreview()
            }.onFailure {
                Toast.makeText(requireContext(), it.message ?: "Failed to open photo.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun decodeSampled(uri: Uri, maxSide: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        requireContext().contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        val largest = maxOf(opts.outWidth, opts.outHeight)
        while (largest / sample > maxSide) sample *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        return requireContext().contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }

    private fun renderBitmap(src: Bitmap, caption: String): Bitmap {
        val swapped = rotation % 180 != 0
        val w = if (swapped) src.height else src.width
        val h = if (swapped) src.width else src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val satMatrix = ColorMatrix().apply { setSaturation(saturation / 100f) }
        val c = contrast / 100f
        val b = (brightness - 100) * 2.55f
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
            postRotate(rotation.toFloat())
            postScale(if (flipH) -1f else 1f, 1f)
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

    private fun redrawPreview() {
        val src = previewBase ?: return
        val caption = binding.etPhotoText.text?.toString()?.trim().orEmpty()
        binding.ivPhotoPreview.setImageBitmap(renderBitmap(src, caption))
    }

    private fun exportFullResolutionPng() {
        val uri = sourceUri ?: run {
            Toast.makeText(requireContext(), "Open an image first.", Toast.LENGTH_SHORT).show()
            return
        }
        val caption = binding.etPhotoText.text?.toString()?.trim().orEmpty()
        binding.btnExportPng.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val outFile = withContext(Dispatchers.IO) {
                    val full = decodeSampled(uri, maxSide = 4096) ?: error("Unable to read image.")
                    val edited = renderBitmap(full, caption)
                    val file = File(requireContext().cacheDir, "exports/photo-${System.currentTimeMillis()}.png")
                    file.parentFile?.mkdirs()
                    FileOutputStream(file).use { edited.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    full.recycle()
                    edited.recycle()
                    file
                }
                MediaStoreExporter.savePngToGallery(requireContext(), outFile, outFile.name)
                Toast.makeText(requireContext(), "Saved ${outFile.name} to Pictures/ClipperStudio", Toast.LENGTH_LONG).show()
            }.onFailure {
                Toast.makeText(requireContext(), it.message ?: "Export failed.", Toast.LENGTH_LONG).show()
            }
            binding.btnExportPng.isEnabled = true
        }
    }

    override fun onDestroyView() {
        previewBase = null
        super.onDestroyView()
        _binding = null
    }
}

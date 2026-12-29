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

class PhotoStudioFragment : Fragment() {
    private var _binding: FragmentPhotoStudioBinding? = null
    private val binding get() = _binding!!

    private var sourceBitmap: Bitmap? = null
    private var renderedBitmap: Bitmap? = null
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
                redraw()
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        }
        binding.seekBrightness.setOnSeekBarChangeListener(sbListener)
        binding.seekContrast.setOnSeekBarChangeListener(sbListener)
        binding.seekSaturation.setOnSeekBarChangeListener(sbListener)

        binding.btnRotateLeft.setOnClickListener { rotation = (rotation + 270) % 360; redraw() }
        binding.btnRotateRight.setOnClickListener { rotation = (rotation + 90) % 360; redraw() }
        binding.btnFlipH.setOnClickListener { flipH = !flipH; redraw() }
        binding.btnResetPhoto.setOnClickListener {
            brightness = 100; contrast = 100; saturation = 100; rotation = 0; flipH = false
            binding.seekBrightness.progress = 100
            binding.seekContrast.progress = 100
            binding.seekSaturation.progress = 100
            binding.etPhotoText.setText("")
            redraw()
        }
        binding.etPhotoText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = redraw()
            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.btnExportPng.setOnClickListener {
            val bmp = renderedBitmap ?: run {
                Toast.makeText(requireContext(), "Open an image first.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            viewLifecycleOwner.lifecycleScope.launch {
                val out = withContext(Dispatchers.IO) {
                    val file = File(requireContext().cacheDir, "exports/photo-${System.currentTimeMillis()}.png")
                    file.parentFile?.mkdirs()
                    FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    file
                }
                MediaStoreExporter.savePngToGallery(requireContext(), out, out.name)
                Toast.makeText(requireContext(), "Saved ${out.name} to Pictures/ClipperStudio", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun loadImage(uri: Uri) {
        viewLifecycleOwner.lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                requireContext().contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            }
            sourceBitmap = bmp
            redraw()
        }
    }

    private fun redraw() {
        val src = sourceBitmap ?: return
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

        val caption = binding.etPhotoText.text?.toString()?.trim().orEmpty()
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
        renderedBitmap = out
        binding.ivPhotoPreview.setImageBitmap(out)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

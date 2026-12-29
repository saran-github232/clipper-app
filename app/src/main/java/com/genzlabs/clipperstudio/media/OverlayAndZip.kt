package com.genzlabs.clipperstudio.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.StatFs
import com.genzlabs.clipperstudio.domain.model.MotionTemplate
import com.genzlabs.clipperstudio.domain.model.TextOverlayLayer
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

/**
 * Generates transparent PNG Bitmaps for PART N above-frame badges, SRT cues,
 * timed text/emoji layers, and local Motion Template cards.
 */
@Singleton
class OverlayRenderer @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun renderLabelBadgeBitmap(
        width: Int,
        height: Int,
        label: String,
        position: String = "above",
        textColorHex: String = "#FFFFFF",
        bgColorHex: String = "#111827",
    ): Bitmap {
        val bmp = Bitmap.createBitmap(max(2, width), max(2, height), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(textColorHex) }.getOrDefault(Color.WHITE)
            textSize = max(24f, minOf(width, height) * 0.055f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val textW = paint.measureText(label)
        val fm = paint.fontMetrics
        val textH = fm.descent - fm.ascent
        val padX = paint.textSize * 0.6f
        val padY = paint.textSize * 0.32f
        val cx = width / 2f
        val cy = when (position) {
            "bottom" -> height * 0.88f
            "top" -> height * 0.09f
            else -> height * 0.075f
        }
        val rect = RectF(cx - textW / 2f - padX, cy - textH / 2f - padY, cx + textW / 2f + padX, cy + textH / 2f + padY)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(bgColorHex) }.getOrDefault(Color.parseColor("#111827"))
            alpha = 210
        }
        canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, bgPaint)
        canvas.drawText(label, cx, cy - (fm.ascent + fm.descent) / 2f, paint)
        return bmp
    }

    fun renderTextLayerBitmap(width: Int, height: Int, layer: TextOverlayLayer): Bitmap {
        val bmp = Bitmap.createBitmap(max(2, width), max(2, height), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val style = when {
            layer.bold && layer.italic -> Typeface.BOLD_ITALIC
            layer.bold -> Typeface.BOLD
            layer.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val family = when (layer.fontName) {
            "Georgia", "Times New Roman" -> Typeface.SERIF
            "Courier New" -> Typeface.MONOSPACE
            else -> Typeface.SANS_SERIF
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(layer.colorHex) }.getOrDefault(Color.WHITE)
            textSize = max(24f, layer.sizeSp * (width / 360f))
            typeface = Typeface.create(family, style)
            textAlign = Paint.Align.CENTER
        }
        val lines = layer.text.split("\n")
        val fm = paint.fontMetrics
        val lineH = (fm.descent - fm.ascent) * 1.18f
        val startY = height * layer.yFraction - (lines.size - 1) * lineH / 2f
        val cx = width * layer.xFraction
        if (layer.showBox) {
            val maxW = lines.maxOfOrNull { paint.measureText(it) } ?: 0f
            val totalH = lines.size * lineH
            val rect = RectF(cx - maxW / 2f - 24f, startY - lineH * 0.7f, cx + maxW / 2f + 24f, startY + totalH - lineH * 0.55f)
            canvas.drawRoundRect(rect, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(185, 0, 0, 0) })
        }
        lines.forEachIndexed { idx, line ->
            canvas.drawText(line, cx, startY + idx * lineH, paint)
        }
        return bmp
    }

    fun renderMotionCardBitmap(
        width: Int,
        height: Int,
        template: MotionTemplate,
        title: String,
        subtitle: String,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(max(2, width), max(2, height), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bg = runCatching { Color.parseColor(template.bgHex) }.getOrDefault(Color.parseColor("#090B0F"))
        val accent = runCatching { Color.parseColor(template.accentHex) }.getOrDefault(Color.parseColor("#34D399"))
        val fg = runCatching { Color.parseColor(template.fgHex) }.getOrDefault(Color.WHITE)

        canvas.drawColor(bg)
        val decorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = accent
            alpha = 70
        }
        canvas.drawRoundRect(RectF(width * 0.06f, height * 0.06f, width * 0.94f, height * 0.94f), 40f, 40f, decorPaint)

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        val barW = width * 0.24f
        canvas.drawRoundRect(RectF(width / 2f - barW / 2f, height * 0.40f, width / 2f + barW / 2f, height * 0.40f + 12f), 99f, 99f, barPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fg
            textSize = minOf(width, height) * 0.065f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(title.take(40), width / 2f, height * 0.49f, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fg
            alpha = 200
            textSize = minOf(width, height) * 0.036f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(subtitle.take(90), width / 2f, height * 0.56f, subPaint)
        return bmp
    }

    fun getPreviewDir(subDir: String = ""): File {
        val base = File(context.cacheDir, "clipper-previews")
        val target = if (subDir.isBlank()) base else File(base, subDir)
        return target.apply { mkdirs() }
    }

    fun freeBytes(dir: File = context.cacheDir): Long = runCatching {
        val stat = StatFs(dir.absolutePath)
        stat.availableBytes
    }.getOrDefault(0L)
}

/**
 * Streaming ZIP archive creator for MP4+SRT bundles and 1–50 Voice Studio batches.
 */
object ZipBundler {
    fun bundle(files: List<File>, destination: File): File {
        destination.parentFile?.mkdirs()
        ZipOutputStream(FileOutputStream(destination)).use { zos ->
            val buf = ByteArray(16 * 1024)
            files.filter { it.exists() && it.isFile }.forEach { f ->
                zos.putNextEntry(ZipEntry(f.name))
                BufferedInputStream(FileInputStream(f)).use { bis ->
                    while (true) {
                        val read = bis.read(buf)
                        if (read <= 0) break
                        zos.write(buf, 0, read)
                    }
                }
                zos.closeEntry()
            }
        }
        return destination
    }

    fun copyUriToFile(context: Context, uri: Uri, target: File, onProgress: ((Long, Long) -> Unit)? = null): Long {
        target.parentFile?.mkdirs()
        val total = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
        }.getOrDefault(-1L)
        var copied = 0L
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(target).use { output ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                    copied += read
                    onProgress?.invoke(copied, total)
                }
            }
        } ?: error("Unable to open selected media file.")
        return copied
    }
}

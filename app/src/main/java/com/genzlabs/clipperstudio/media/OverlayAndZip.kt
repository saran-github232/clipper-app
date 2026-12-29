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
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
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
 * Generates crisp, never-clipped transparent PNG Bitmaps for PART N above-frame badges,
 * timed text/emoji layers, and multi-line Motion Template cards using StaticLayout.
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
        val safeW = max(2, width)
        val safeH = max(2, height)
        val bmp = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(textColorHex) }.getOrDefault(Color.WHITE)
            textSize = max(24f, minOf(safeW, safeH) * 0.055f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val maxTextW = safeW * 0.80f
        var measured = paint.measureText(label)
        while (measured > maxTextW && paint.textSize > 18f) {
            paint.textSize -= 2f
            measured = paint.measureText(label)
        }
        val fm = paint.fontMetrics
        val textH = fm.descent - fm.ascent
        val padX = paint.textSize * 0.6f
        val padY = paint.textSize * 0.32f
        val cx = safeW / 2f
        val cy = when (position) {
            "bottom" -> safeH * 0.88f
            "top" -> safeH * 0.09f
            else -> safeH * 0.075f
        }
        val rect = RectF(
            (cx - measured / 2f - padX).coerceAtLeast(12f),
            cy - textH / 2f - padY,
            (cx + measured / 2f + padX).coerceAtMost(safeW - 12f),
            cy + textH / 2f + padY,
        )
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(bgColorHex) }.getOrDefault(Color.parseColor("#111827"))
            alpha = 215
        }
        canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, bgPaint)
        canvas.drawText(label, cx, cy - (fm.ascent + fm.descent) / 2f, paint)
        return bmp
    }

    fun renderTextLayerBitmap(width: Int, height: Int, layer: TextOverlayLayer): Bitmap {
        val safeW = max(2, width)
        val safeH = max(2, height)
        val bmp = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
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
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(layer.colorHex) }.getOrDefault(Color.WHITE)
            textSize = max(24f, layer.sizeSp * (safeW / 360f))
            typeface = Typeface.create(family, style)
        }
        val wrapW = (safeW * 0.84f).toInt().coerceAtLeast(40)
        val layout = StaticLayout.Builder.obtain(layer.text, 0, layer.text.length, paint, wrapW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(6f, 1.12f)
            .build()

        val left = (safeW * layer.xFraction - wrapW / 2f).coerceIn(16f, (safeW - wrapW - 16f).coerceAtLeast(16f))
        val top = (safeH * layer.yFraction - layout.height / 2f).coerceIn(16f, (safeH - layout.height - 16f).coerceAtLeast(16f))

        if (layer.showBox) {
            val rect = RectF(left - 20f, top - 14f, left + wrapW + 20f, top + layout.height + 14f)
            canvas.drawRoundRect(rect, 20f, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 0, 0, 0) })
        }
        canvas.save()
        canvas.translate(left, top)
        layout.draw(canvas)
        canvas.restore()
        return bmp
    }

    fun renderMotionCardBitmap(
        width: Int,
        height: Int,
        template: MotionTemplate,
        title: String,
        subtitle: String,
    ): Bitmap {
        val safeW = max(2, width)
        val safeH = max(2, height)
        val bmp = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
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
        canvas.drawRoundRect(RectF(safeW * 0.06f, safeH * 0.06f, safeW * 0.94f, safeH * 0.94f), 40f, 40f, decorPaint)

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        val barW = safeW * 0.24f
        canvas.drawRoundRect(RectF(safeW / 2f - barW / 2f, safeH * 0.36f, safeW / 2f + barW / 2f, safeH * 0.36f + 12f), 99f, 99f, barPaint)

        val wrapW = (safeW * 0.80f).toInt().coerceAtLeast(40)
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fg
            textSize = minOf(safeW, safeH) * 0.062f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val titleLayout = StaticLayout.Builder.obtain(title.take(60), 0, title.take(60).length, titlePaint, wrapW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        val titleTop = safeH * 0.41f
        canvas.save()
        canvas.translate((safeW - wrapW) / 2f, titleTop)
        titleLayout.draw(canvas)
        canvas.restore()

        val subText = subtitle.take(240)
        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fg
            alpha = 210
            textSize = minOf(safeW, safeH) * 0.036f
        }
        val subLayout = StaticLayout.Builder.obtain(subText, 0, subText.length, subPaint, wrapW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(8f, 1.2f)
            .build()
        canvas.save()
        canvas.translate((safeW - wrapW) / 2f, titleTop + titleLayout.height + 36f)
        subLayout.draw(canvas)
        canvas.restore()
        return bmp
    }

    fun getPreviewDir(subDir: String = ""): File {
        val base = File(context.cacheDir, "clipper-previews")
        val target = if (subDir.isBlank()) base else File(base, subDir)
        return target.apply { mkdirs() }
    }

    fun freeBytes(dir: File = context.cacheDir): Long = runCatching {
        StatFs(dir.absolutePath).availableBytes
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

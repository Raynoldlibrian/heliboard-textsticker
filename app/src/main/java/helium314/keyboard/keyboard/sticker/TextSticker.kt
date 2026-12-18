// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.sticker

import android.content.ClipDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.Log
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max

enum class StickerStyle(
    val label: String,
    val fillColor: Int,
    val strokeColor: Int,
    val shadowColor: Int,
    val useLuckiestGuy: Boolean,
    val uppercase: Boolean,
    val strokeRatio: Float,
    val cardBackgroundColor: Int? = null,
    val cardBorderColor: Int? = null,
) {
    KLASIK(
        label = "Klasik",
        fillColor = Color.rgb(77, 91, 122),
        strokeColor = Color.WHITE,
        shadowColor = 0x80000000.toInt(),
        useLuckiestGuy = true,
        uppercase = true,
        strokeRatio = 0.20f,
    ),
    MEME(
        label = "Meme",
        fillColor = Color.WHITE,
        strokeColor = Color.rgb(17, 17, 17),
        shadowColor = 0x99000000.toInt(),
        useLuckiestGuy = false,
        uppercase = true,
        strokeRatio = 0.18f,
    ),
    CERAH(
        label = "Cerah",
        fillColor = Color.rgb(255, 213, 79),
        strokeColor = Color.rgb(62, 39, 35),
        shadowColor = 0x88000000.toInt(),
        useLuckiestGuy = true,
        uppercase = true,
        strokeRatio = 0.20f,
    ),
    NEON(
        label = "Neon",
        fillColor = Color.rgb(0, 229, 255),
        strokeColor = Color.rgb(11, 19, 43),
        shadowColor = 0xCC00E5FF.toInt(),
        useLuckiestGuy = false,
        uppercase = true,
        strokeRatio = 0.18f,
    ),
    MINIMALIS(
        label = "Minimalis",
        fillColor = Color.rgb(248, 250, 252),
        strokeColor = Color.TRANSPARENT,
        shadowColor = 0x66000000.toInt(),
        useLuckiestGuy = false,
        uppercase = false,
        strokeRatio = 0f,
        cardBackgroundColor = Color.rgb(30, 41, 59),
        cardBorderColor = Color.rgb(71, 85, 105),
    ),
    PASTEL(
        label = "Pastel",
        fillColor = Color.rgb(255, 107, 139),
        strokeColor = Color.rgb(255, 248, 231),
        shadowColor = 0x70000000.toInt(),
        useLuckiestGuy = true,
        uppercase = true,
        strokeRatio = 0.22f,
    ),
}

object TextSticker {
    private const val TAG = "TextSticker"
    private const val SIZE = 512
    private const val MAX_WIDTH = 452f
    private const val MAX_HEIGHT = 452f
    private const val MAX_BYTES = 98_000

    val colorSwatches: List<Int?> = listOf(
        null, // preset default
        Color.WHITE,
        Color.rgb(255, 224, 71),
        Color.rgb(255, 82, 82),
        Color.rgb(59, 130, 246),
        Color.rgb(34, 197, 94),
        Color.rgb(244, 114, 182),
        Color.rgb(24, 24, 27),
    )

    @Volatile
    private var cachedLuckiestGuy: Typeface? = null

    private fun getTypeface(context: Context, style: StickerStyle): Typeface {
        if (style.useLuckiestGuy) {
            cachedLuckiestGuy?.let { return it }
            return try {
                Typeface.createFromAsset(context.assets, "fonts/LuckiestGuy.ttf").also {
                    cachedLuckiestGuy = it
                }
            } catch (_: Exception) {
                Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
        }
        return if (style == StickerStyle.MEME) {
            Typeface.create("sans-serif-condensed", Typeface.BOLD)
        } else {
            Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
    }

    private fun wrapParagraphs(rawText: String, paint: Paint, maxWidth: Float): List<String> {
        val lines = mutableListOf<String>()
        val paragraphs = rawText.split("\n")
        for (para in paragraphs) {
            val words = para.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) continue
            var currentLine = ""
            for (word in words) {
                val candidate = if (currentLine.isEmpty()) word else "$currentLine $word"
                if (paint.measureText(candidate) <= maxWidth) {
                    currentLine = candidate
                } else {
                    if (currentLine.isNotEmpty()) {
                        lines.add(currentLine)
                        currentLine = ""
                    }
                    if (paint.measureText(word) <= maxWidth) {
                        currentLine = word
                    } else {
                        // Break extra-long word so it never overflows
                        var chunk = ""
                        for (ch in word) {
                            val next = chunk + ch
                            if (chunk.isNotEmpty() && paint.measureText(next) > maxWidth) {
                                lines.add(chunk)
                                chunk = ch.toString()
                            } else {
                                chunk = next
                            }
                        }
                        currentLine = chunk
                    }
                }
            }
            if (currentLine.isNotEmpty()) {
                lines.add(currentLine)
            }
        }
        return lines
    }

    fun render(
        context: Context,
        rawText: String,
        style: StickerStyle,
        customTextColor: Int? = null,
    ): Bitmap {
        val cleaned = rawText.trim()
        val display = if (style.uppercase) cleaned.uppercase() else cleaned
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        if (display.isEmpty()) return bitmap

        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = getTypeface(context, style)
            textAlign = Paint.Align.CENTER
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

        val maxW = if (style.cardBackgroundColor != null) MAX_WIDTH - 56f else MAX_WIDTH
        val maxH = if (style.cardBackgroundColor != null) MAX_HEIGHT - 56f else MAX_HEIGHT
        val lineSpacingFactor = if (style.useLuckiestGuy) 0.96f else 1.12f

        var textSize = 156f
        var lines: List<String>
        while (true) {
            paint.textSize = textSize
            lines = wrapParagraphs(display, paint, maxW)
            val totalHeight = lines.size * textSize * lineSpacingFactor
            val fits = lines.isNotEmpty() &&
                lines.all { paint.measureText(it) <= maxW } &&
                totalHeight <= maxH
            if (fits || textSize <= 24f) break
            textSize -= 4f
        }

        val step = textSize * lineSpacingFactor
        val totalTextHeight = step * lines.size
        val fm = paint.fontMetrics
        val textCenterOffset = -(fm.ascent + fm.descent) / 2f
        val startCenterY = (SIZE - totalTextHeight) / 2f + step / 2f

        // Optional pill/card background (Minimalis preset)
        style.cardBackgroundColor?.let { bgColor ->
            val maxLineWidth = lines.maxOfOrNull { paint.measureText(it) } ?: 0f
            val padX = max(36f, textSize * 0.45f)
            val padY = max(28f, textSize * 0.35f)
            val rect = RectF(
                (SIZE - maxLineWidth) / 2f - padX,
                (SIZE - totalTextHeight) / 2f - padY,
                (SIZE + maxLineWidth) / 2f + padX,
                (SIZE + totalTextHeight) / 2f + padY,
            )
            rect.left = rect.left.coerceAtLeast(16f)
            rect.top = rect.top.coerceAtLeast(16f)
            rect.right = rect.right.coerceAtMost(SIZE - 16f)
            rect.bottom = rect.bottom.coerceAtMost(SIZE - 16f)
            val radius = max(36f, textSize * 0.45f)

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = bgColor
                this.style = Paint.Style.FILL
                setShadowLayer(12f, 0f, 6f, style.shadowColor)
            }
            canvas.drawRoundRect(rect, radius, radius, bgPaint)

            style.cardBorderColor?.let { borderColor ->
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = borderColor
                    this.style = Paint.Style.STROKE
                    strokeWidth = 5f
                }
                canvas.drawRoundRect(rect, radius, radius, borderPaint)
            }
        }

        fun drawLines() {
            lines.forEachIndexed { i, line ->
                val y = startCenterY + i * step + textCenterOffset
                canvas.drawText(line, SIZE / 2f, y, paint)
            }
        }

        if (style.strokeRatio > 0f && style.strokeColor != Color.TRANSPARENT) {
            paint.style = Paint.Style.FILL_AND_STROKE
            paint.strokeWidth = textSize * style.strokeRatio
            paint.color = style.strokeColor
            paint.setShadowLayer(
                if (style == StickerStyle.NEON) 18f else 8f,
                if (style == StickerStyle.NEON) 0f else 2f,
                if (style == StickerStyle.NEON) 0f else 4f,
                style.shadowColor,
            )
            drawLines()
        }

        paint.clearShadowLayer()
        paint.style = Paint.Style.FILL
        paint.color = customTextColor ?: style.fillColor
        drawLines()

        return bitmap
    }

    @Suppress("DEPRECATION")
    fun saveWebp(context: Context, bitmap: Bitmap): File {
        val dir = File(context.filesDir, "text_stickers").apply { mkdirs() }
        // Keep directory clean (retain last 2 files max)
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(2)?.forEach { it.delete() }

        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }

        val out = ByteArrayOutputStream()
        var quality = 95
        do {
            out.reset()
            bitmap.compress(format, quality, out)
            quality -= 10
        } while (out.size() > MAX_BYTES && quality > 20)

        val file = File(dir, "text_sticker_${System.currentTimeMillis()}.webp")
        file.writeBytes(out.toByteArray())
        return file
    }

    private fun convertToPng(context: Context, webpFile: File): File? {
        return try {
            val bmp = android.graphics.BitmapFactory.decodeFile(webpFile.absolutePath) ?: return null
            val pngFile = File(webpFile.parentFile, webpFile.nameWithoutExtension + ".png")
            pngFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
            bmp.recycle()
            pngFile
        } catch (e: Exception) {
            Log.e(TAG, "Failed to convert sticker to PNG", e)
            null
        }
    }

    fun sendToEditor(
        context: Context,
        file: File,
        connection: InputConnection?,
        editorInfo: EditorInfo?,
    ): Boolean {
        if (connection == null || editorInfo == null || !file.exists()) {
            Log.w(TAG, "Cannot send sticker: connection=$connection, editorInfo=$editorInfo, exists=${file.exists()}")
            return false
        }
        val supported = EditorInfoCompat.getContentMimeTypes(editorInfo)
        val authority = context.getString(R.string.clipboard_provider_authority)

        val (targetFile, mime) = when {
            "image/webp.wasticker" in supported -> file to "image/webp.wasticker"
            "image/webp" in supported -> file to "image/webp"
            "image/*" in supported -> file to "image/webp"
            "image/png" in supported -> {
                val png = convertToPng(context, file)
                if (png != null) png to "image/png" else file to "image/webp"
            }
            else -> file to "image/webp"
        }

        return try {
            val uri = FileProvider.getUriForFile(context, authority, targetFile)
            val contentInfo = InputContentInfoCompat(
                uri,
                ClipDescription(targetFile.name, arrayOf(mime)),
                null,
            )
            val committed = InputConnectionCompat.commitContent(
                connection,
                editorInfo,
                contentInfo,
                InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                null,
            )
            if (!committed) {
                Toast.makeText(context, R.string.text_sticker_unsupported, Toast.LENGTH_SHORT).show()
            }
            committed
        } catch (e: Exception) {
            Log.e(TAG, "Failed to commit text sticker", e)
            Toast.makeText(context, R.string.text_sticker_unsupported, Toast.LENGTH_SHORT).show()
            false
        }
    }
}

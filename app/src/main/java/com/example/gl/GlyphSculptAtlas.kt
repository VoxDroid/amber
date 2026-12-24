package com.example.gl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.GLES20
import androidx.core.content.res.ResourcesCompat
import com.example.R
import java.nio.ByteBuffer

/**
 * Generates ultra-lightweight single-channel GL_ALPHA word sprite atlases containing ONLY
 * the word "Amber" / "amber" in graceful calligraphic and clean typographic variations:
 * - [heroTextureId]: Softly glowing serif "Amber" voices for Layer A
 * - [microTextureId]: Crisp "amber" micro-sprites for Layer B
 *
 * Using 1-byte-per-pixel GL_ALPHA cuts VRAM & GPU texture fetch bandwidth by 4x-16x compared
 * to 512x512 RGBA textures while eliminating premultiplied-alpha fringing completely.
 */
class GlyphSculptAtlas(private val context: Context) {

    var heroTextureId: Int = 0
        private set
    var microTextureId: Int = 0
        private set

    fun buildTextures(profile: QualityProfile) {
        release()

        val serif = runCatching {
            ResourcesCompat.getFont(context, R.font.playfair_display)
        }.getOrNull() ?: Typeface.SERIF

        val decorative = runCatching {
            ResourcesCompat.getFont(context, R.font.cinzel_decorative)
        }.getOrNull() ?: Typeface.SERIF

        val heroScale = profile.heroAtlasHeight / 512f
        heroTextureId = buildAlphaWordAtlas(
            width = profile.heroAtlasWidth,
            height = profile.heroAtlasHeight,
            withGlow = true,
            trilinear = profile.useTrilinearMipmaps,
            variants = arrayOf(
                WordVariant("Amber", Typeface.create(serif, Typeface.NORMAL), 78f * heroScale),
                WordVariant("amber", Typeface.create(serif, Typeface.ITALIC), 80f * heroScale),
                WordVariant("Amber", Typeface.create(decorative, Typeface.NORMAL), 70f * heroScale),
                WordVariant("amber", Typeface.create(serif, Typeface.NORMAL), 78f * heroScale),
            ),
        )

        val microScale = profile.microAtlasHeight / 512f
        microTextureId = buildAlphaWordAtlas(
            width = profile.microAtlasWidth,
            height = profile.microAtlasHeight,
            withGlow = false,
            trilinear = profile.useTrilinearMipmaps,
            variants = arrayOf(
                WordVariant("amber", Typeface.create(serif, Typeface.BOLD), 88f * microScale),
                WordVariant("Amber", Typeface.create(serif, Typeface.BOLD_ITALIC), 86f * microScale),
                WordVariant("amber", Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD), 84f * microScale),
                WordVariant("Amber", Typeface.create(decorative, Typeface.BOLD), 78f * microScale),
            ),
        )
    }

    fun release() {
        val ids = intArrayOf(heroTextureId, microTextureId)
        if (heroTextureId != 0 || microTextureId != 0) {
            GLES20.glDeleteTextures(ids.size, ids, 0)
        }
        heroTextureId = 0
        microTextureId = 0
    }

    private data class WordVariant(
        val text: String,
        val typeface: Typeface,
        val fontSize: Float,
    )

    private fun buildAlphaWordAtlas(
        width: Int,
        height: Int,
        withGlow: Boolean,
        trilinear: Boolean,
        variants: Array<WordVariant>,
    ): Int {
        val cellH = height / ATLAS_ROWS
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.TRANSPARENT)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        val maxTextW = width * (if (withGlow) 0.78f else 0.88f)
        val maxTextH = cellH * (if (withGlow) 0.66f else 0.80f)

        for (r in 0 until ATLAS_ROWS) {
            val v = variants[r % variants.size]
            paint.typeface = v.typeface
            paint.textSize = maxTextH
            val measuredW = paint.measureText(v.text).coerceAtLeast(1f)
            if (measuredW > maxTextW) {
                paint.textSize = maxTextH * (maxTextW / measuredW)
            }
            paint.clearShadowLayer()

            val fm = paint.fontMetrics
            val cx = width * 0.5f
            val cy = r * cellH + cellH * 0.5f - (fm.ascent + fm.descent) * 0.5f

            if (withGlow) {
                paint.setShadowLayer(cellH * 0.14f, 0f, 0f, Color.argb(180, 255, 255, 255))
                canvas.drawText(v.text, cx, cy, paint)
                paint.clearShadowLayer()
            }
            canvas.drawText(v.text, cx, cy, paint)
        }

        // Extract 1-byte alpha mask directly (4x smaller VRAM & texture bandwidth than GL_RGBA)
        val totalPixels = width * height
        val pixels = IntArray(totalPixels)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()

        val alphaBuffer = ByteBuffer.allocateDirect(totalPixels)
        for (i in 0 until totalPixels) {
            alphaBuffer.put(((pixels[i] ushr 24) and 0xFF).toByte())
        }
        alphaBuffer.position(0)

        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        val texId = texIds[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        val minFilter = if (trilinear) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR_MIPMAP_NEAREST
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, minFilter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_ALPHA,
            width,
            height,
            0,
            GLES20.GL_ALPHA,
            GLES20.GL_UNSIGNED_BYTE,
            alphaBuffer,
        )
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        return texId
    }

    companion object {
        const val ATLAS_ROWS = 4
    }
}

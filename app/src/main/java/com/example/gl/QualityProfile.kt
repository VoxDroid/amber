package com.example.gl

import android.app.ActivityManager
import android.content.Context
import android.opengl.GLES20
import java.util.Locale

/**
 * Hardware-aware rendering profile tuned so lower-end Android devices stay silky-smooth
 * with minimal VRAM/RAM usage while preserving the exact lush 34-petal floating-"amber" rose look.
 */
enum class PerformanceTier {
    LOW,
    MEDIUM,
    HIGH,
}

data class QualityProfile(
    val tier: PerformanceTier,
    val microWordCount: Int,
    val heroWordCount: Int,
    val moteCount: Int,
    val wordScaleBoost: Float,
    val alphaBoost: Float,
    val microAtlasWidth: Int,
    val microAtlasHeight: Int,
    val heroAtlasWidth: Int,
    val heroAtlasHeight: Int,
    val useTrilinearMipmaps: Boolean,
) {
    companion object {
        fun detect(context: Context): QualityProfile {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val isLowRam = am?.isLowRamDevice ?: false
            val memClassMb = am?.memoryClass ?: 192
            val cpuCores = Runtime.getRuntime().availableProcessors()
            val renderer = (GLES20.glGetString(GLES20.GL_RENDERER) ?: "").lowercase(Locale.US)

            val isBudgetGpu = renderer.contains("swiftshader") ||
                renderer.contains("llvmpipe") ||
                renderer.contains("mali-400") ||
                renderer.contains("mali-450") ||
                renderer.contains("mali-t") ||
                renderer.contains("mali-g31") ||
                renderer.contains("mali-g51") ||
                renderer.contains("mali-g52") ||
                renderer.contains("adreno (tm) 3") ||
                renderer.contains("adreno (tm) 4") ||
                renderer.contains("adreno (tm) 5") ||
                renderer.contains("powervr") ||
                renderer.contains("ge8") ||
                renderer.contains("rogue")

            val isFlagshipGpu = renderer.contains("adreno (tm) 7") ||
                renderer.contains("adreno (tm) 8") ||
                renderer.contains("adreno (tm) 66") ||
                renderer.contains("adreno (tm) 67") ||
                renderer.contains("adreno (tm) 68") ||
                renderer.contains("adreno (tm) 69") ||
                renderer.contains("immortalis") ||
                renderer.contains("mali-g7") ||
                renderer.contains("mali-g9") ||
                renderer.contains("xclipse")

            val tier = when {
                isLowRam || memClassMb <= 192 || cpuCores <= 4 || isBudgetGpu -> PerformanceTier.LOW
                isFlagshipGpu && memClassMb >= 256 && cpuCores >= 8 -> PerformanceTier.HIGH
                else -> PerformanceTier.MEDIUM
            }
            return forTier(tier)
        }

        fun forTier(tier: PerformanceTier): QualityProfile = when (tier) {
            // Single VBO (36k verts), 192KB total textures, boosted word size/luminance so petals stay lush
            PerformanceTier.LOW -> QualityProfile(
                tier = PerformanceTier.LOW,
                microWordCount = 9_000,
                heroWordCount = 72,
                moteCount = 120,
                wordScaleBoost = 1.12f,
                alphaBoost = 1.10f,
                microAtlasWidth = 1024,
                microAtlasHeight = 512,
                heroAtlasWidth = 1024,
                heroAtlasHeight = 512,
                useTrilinearMipmaps = false,
            )
            // Single VBO (58k verts < 65,535 max), crisp 1-draw-call rose for midrange phones
            PerformanceTier.MEDIUM -> QualityProfile(
                tier = PerformanceTier.MEDIUM,
                microWordCount = 14_500,
                heroWordCount = 96,
                moteCount = 180,
                wordScaleBoost = 1.05f,
                alphaBoost = 1.05f,
                microAtlasWidth = 1024,
                microAtlasHeight = 512,
                heroAtlasWidth = 1024,
                heroAtlasHeight = 512,
                useTrilinearMipmaps = false,
            )
            // Dual VBO (24k quads) for flagship GPUs
            PerformanceTier.HIGH -> QualityProfile(
                tier = PerformanceTier.HIGH,
                microWordCount = 24_000,
                heroWordCount = 117,
                moteCount = 240,
                wordScaleBoost = 1.00f,
                alphaBoost = 1.00f,
                microAtlasWidth = 1024,
                microAtlasHeight = 512,
                heroAtlasWidth = 1024,
                heroAtlasHeight = 512,
                useTrilinearMipmaps = true,
            )
        }
    }
}

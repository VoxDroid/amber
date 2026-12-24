package com.example.gl

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.example.scene.FlowerSceneState
import com.example.scene.MutableFlowerSnapshot
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sin

/**
 * Lightweight, hardware-adaptive OpenGL ES 2.0 renderer for Amber's floating-word 3D rose:
 * - Zero per-frame heap allocations & cached GL uniform/attribute handles (no per-frame JNI lookups)
 * - Packed 36B/32B GPU VBOs + single-channel GL_ALPHA word atlases (14x less texture VRAM)
 * - Automatic device tier detection + self-healing runtime FPS watchdog that scales drawn quad count
 *   smoothly via stratified IBO prefix with zero rebuilds or clipping
 */
class AmberFlowerRenderer(
    private val context: Context,
    private val sceneState: FlowerSceneState,
) : GLSurfaceView.Renderer {

    private var backdropShader: ShaderProgram? = null
    private var heroShader: ShaderProgram? = null
    private var flowerShader: ShaderProgram? = null
    private var particleShader: ShaderProgram? = null

    private var wordAtlas: GlyphSculptAtlas? = null
    private var backdropQuad: FloatBuffer? = null
    private var heroVbo: VboChunk? = null
    private var flowerVbos: List<VboChunk> = emptyList()

    private var profile: QualityProfile = QualityProfile.forTier(PerformanceTier.MEDIUM)

    // Cached GL handles (resolved once onSurfaceCreated -> zero per-frame string lookups!)
    private var bdPos = -1
    private var bdBreathe = -1
    private var bdAspect = -1

    private var flView = -1
    private var flProj = -1
    private var flTex = -1
    private var flTime = -1
    private var flBorn = -1
    private var flWeave = -1
    private var flStem = -1
    private var flPulse = -1
    private var flSizeScale = -1
    private var flAlphaScale = -1
    private var flCloseUp = -1
    private var flSwirl = -1
    private var flRose = -1
    private var flCol = -1
    private var flMeta = -1
    private var flCornerUv = -1

    private var hrView = -1
    private var hrProj = -1
    private var hrTex = -1
    private var hrTime = -1
    private var hrIntro = -1
    private var hrMerge = -1
    private var hrFade = -1
    private var hrGlow = -1
    private var hrDrift = -1
    private var hrPetals = -1
    private var hrCornerUv = -1
    private var hrMeta = -1

    private var ptViewProj = -1
    private var ptPointScale = -1
    private var ptPos = -1
    private var ptSize = -1
    private var ptAlpha = -1
    private var ptHue = -1

    private val projectionMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val viewProjMatrix = FloatArray(16)
    private val frameSnap = MutableFlowerSnapshot()

    private var viewportWidth = 1
    private var viewportHeight = 1
    private var aspectRatio = 1f
    private var lastFrameNanos = 0L

    // Runtime adaptive FPS watchdog (smoothly protects low-end GPUs from thermal/overdraw dips)
    private var avgFrameMs = 16.6f
    private var slowFrameStreak = 0
    private var fastFrameStreak = 0
    private var lodRatio = 1.0f

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        releaseGpuResources()

        GLES20.glClearColor(0.012f, 0.010f, 0.020f, 1.0f)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_DITHER)

        profile = QualityProfile.detect(context)
        sceneState.setMoteBudget(profile.moteCount)
        lodRatio = 1.0f
        avgFrameMs = 16.6f
        slowFrameStreak = 0
        fastFrameStreak = 0

        val bd = ShaderProgram(ShaderProgram.BACKDROP_VERTEX, ShaderProgram.BACKDROP_FRAGMENT)
        val hr = ShaderProgram(ShaderProgram.HERO_VERTEX, ShaderProgram.HERO_FRAGMENT)
        val fl = ShaderProgram(ShaderProgram.FLOWER_VERTEX, ShaderProgram.FLOWER_FRAGMENT)
        val pt = ShaderProgram(ShaderProgram.PARTICLE_VERTEX, ShaderProgram.PARTICLE_FRAGMENT)
        backdropShader = bd
        heroShader = hr
        flowerShader = fl
        particleShader = pt

        cacheUniformAndAttribLocations(bd, hr, fl, pt)

        wordAtlas = GlyphSculptAtlas(context).also { it.buildTextures(profile) }
        backdropQuad = FlowerMeshBuilder.buildBackdropQuad()
        heroVbo = FlowerMeshBuilder.buildHeroVoicesVbo(profile.heroWordCount)
        flowerVbos = FlowerMeshBuilder.buildFlowerWordCloudVbos(profile.microWordCount)

        lastFrameNanos = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        aspectRatio = viewportWidth.toFloat() / viewportHeight.toFloat()
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)

        val fovY = if (aspectRatio < 0.72f) 52f else 40f
        Matrix.perspectiveM(projectionMatrix, 0, fovY, aspectRatio, 0.1f, 200f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val rawDtMs = ((now - lastFrameNanos) / 1_000_000f).coerceIn(1f, 80f)
        val dt = (rawDtMs * 0.001f).coerceIn(0.001f, 0.05f)
        lastFrameNanos = now

        updateAdaptiveLod(rawDtMs)

        sceneState.stepInto(dt, frameSnap)

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        Matrix.setLookAtM(
            viewMatrix, 0,
            frameSnap.camX, frameSnap.camY, frameSnap.camZ,
            0f, frameSnap.lookY, 0f,
            0f, 1f, 0f,
        )
        Matrix.multiplyMM(viewProjMatrix, 0, projectionMatrix, 0, viewMatrix, 0)

        drawBackdrop()
        drawFlowerWordCloud()
        if (frameSnap.heroIntro > 0.01f && frameSnap.heroFade > 0.01f) {
            drawHeroVoices()
        }
        drawSparkleParticles()
    }

    private fun updateAdaptiveLod(frameMs: Float) {
        avgFrameMs = avgFrameMs * 0.90f + frameMs * 0.10f
        if (avgFrameMs > 26f) {
            slowFrameStreak++
            fastFrameStreak = 0
            if (slowFrameStreak >= 35 && lodRatio > 0.58f) {
                lodRatio = (lodRatio - 0.08f).coerceAtLeast(0.58f)
                slowFrameStreak = 0
            }
        } else if (avgFrameMs < 18.5f && lodRatio < 1.0f) {
            fastFrameStreak++
            slowFrameStreak = 0
            if (fastFrameStreak >= 90) {
                lodRatio = (lodRatio + 0.05f).coerceAtMost(1.0f)
                fastFrameStreak = 0
            }
        } else {
            slowFrameStreak = 0
            fastFrameStreak = 0
        }
    }

    private fun drawBackdrop() {
        val shader = backdropShader ?: return
        val quad = backdropQuad ?: return
        if (!shader.use() || bdPos < 0) return

        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnableVertexAttribArray(bdPos)
        quad.position(0)
        GLES20.glVertexAttribPointer(bdPos, 2, GLES20.GL_FLOAT, false, 0, quad)

        val breathe = 0.65f * (0.88f + 0.12f * sin(frameSnap.wallTime * 0.9f)) + frameSnap.glowPulse * 0.55f
        GLES20.glUniform1f(bdBreathe, breathe)
        GLES20.glUniform1f(bdAspect, aspectRatio)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(bdPos)
    }

    private fun drawFlowerWordCloud() {
        val shader = flowerShader ?: return
        val atlas = wordAtlas ?: return
        if (!shader.use() || flowerVbos.isEmpty()) return

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, atlas.microTextureId)

        // Smooth close-up focus factor: 0 when admiring the full flower, 1 when zoomed in to read words
        val distT = ((frameSnap.cameraDistance - 3.0f) / 13.0f).coerceIn(0f, 1f)
        val smoothDistT = distT * distT * (3f - 2f * distT)
        val closeUp = 1f - smoothDistT

        // Compensate word size & brightness gently if runtime LOD reduces quad count
        val lodBoost = 1f + (1f - lodRatio) * 0.24f
        val sizeScale = profile.wordScaleBoost * (1f + (1f - lodRatio) * 0.16f)
        val alphaScale = profile.alphaBoost * lodBoost

        GLES20.glUniformMatrix4fv(flView, 1, false, viewMatrix, 0)
        GLES20.glUniformMatrix4fv(flProj, 1, false, projectionMatrix, 0)
        GLES20.glUniform1i(flTex, 0)
        GLES20.glUniform1f(flTime, frameSnap.wallTime)
        GLES20.glUniform1f(flBorn, frameSnap.microBorn)
        GLES20.glUniform1f(flWeave, frameSnap.microWeave)
        GLES20.glUniform1f(flStem, frameSnap.stemIgnite)
        GLES20.glUniform1f(flPulse, frameSnap.glowPulse)
        GLES20.glUniform1f(flSizeScale, sizeScale)
        GLES20.glUniform1f(flAlphaScale, alphaScale)
        GLES20.glUniform1f(flCloseUp, closeUp)

        if (flSwirl >= 0) GLES20.glEnableVertexAttribArray(flSwirl)
        if (flRose >= 0) GLES20.glEnableVertexAttribArray(flRose)
        if (flCol >= 0) GLES20.glEnableVertexAttribArray(flCol)
        if (flMeta >= 0) GLES20.glEnableVertexAttribArray(flMeta)
        if (flCornerUv >= 0) GLES20.glEnableVertexAttribArray(flCornerUv)

        var remainingQuads = (profile.microWordCount * lodRatio).toInt().coerceAtLeast(3_500)
        for (i in flowerVbos.indices) {
            if (remainingQuads <= 0) break
            val chunk = flowerVbos[i]
            val drawQuads = minOf(chunk.quadCount, remainingQuads)
            remainingQuads -= drawQuads

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, chunk.vboId)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, chunk.iboId)

            val stride = chunk.strideBytes
            if (flSwirl >= 0)    GLES20.glVertexAttribPointer(flSwirl,    3, GLES20.GL_FLOAT, false, stride, 0)
            if (flRose >= 0)     GLES20.glVertexAttribPointer(flRose,     3, GLES20.GL_FLOAT, false, stride, 12)
            if (flCol >= 0)      GLES20.glVertexAttribPointer(flCol,      4, GLES20.GL_UNSIGNED_BYTE, true, stride, 24)
            if (flMeta >= 0)     GLES20.glVertexAttribPointer(flMeta,     4, GLES20.GL_UNSIGNED_BYTE, true, stride, 28)
            if (flCornerUv >= 0) GLES20.glVertexAttribPointer(flCornerUv, 4, GLES20.GL_UNSIGNED_BYTE, true, stride, 32)

            GLES20.glDrawElements(GLES20.GL_TRIANGLES, drawQuads * 6, GLES20.GL_UNSIGNED_SHORT, 0)
        }

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)

        if (flSwirl >= 0) GLES20.glDisableVertexAttribArray(flSwirl)
        if (flRose >= 0) GLES20.glDisableVertexAttribArray(flRose)
        if (flCol >= 0) GLES20.glDisableVertexAttribArray(flCol)
        if (flMeta >= 0) GLES20.glDisableVertexAttribArray(flMeta)
        if (flCornerUv >= 0) GLES20.glDisableVertexAttribArray(flCornerUv)
    }

    private fun drawHeroVoices() {
        val shader = heroShader ?: return
        val atlas = wordAtlas ?: return
        val vbo = heroVbo ?: return
        if (!shader.use()) return

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, atlas.heroTextureId)

        GLES20.glUniformMatrix4fv(hrView, 1, false, viewMatrix, 0)
        GLES20.glUniformMatrix4fv(hrProj, 1, false, projectionMatrix, 0)
        GLES20.glUniform1i(hrTex, 0)
        GLES20.glUniform1f(hrTime, frameSnap.wallTime)
        GLES20.glUniform1f(hrIntro, frameSnap.heroIntro)
        GLES20.glUniform1f(hrMerge, frameSnap.heroMerge)
        GLES20.glUniform1f(hrFade, frameSnap.heroFade)
        GLES20.glUniform1f(hrGlow, frameSnap.glowPulse)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo.vboId)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, vbo.iboId)

        val stride = vbo.strideBytes
        if (hrDrift >= 0) {
            GLES20.glEnableVertexAttribArray(hrDrift)
            GLES20.glVertexAttribPointer(hrDrift, 3, GLES20.GL_FLOAT, false, stride, 0)
        }
        if (hrPetals >= 0) {
            GLES20.glEnableVertexAttribArray(hrPetals)
            GLES20.glVertexAttribPointer(hrPetals, 3, GLES20.GL_FLOAT, false, stride, 12)
        }
        if (hrCornerUv >= 0) {
            GLES20.glEnableVertexAttribArray(hrCornerUv)
            GLES20.glVertexAttribPointer(hrCornerUv, 4, GLES20.GL_UNSIGNED_BYTE, true, stride, 24)
        }
        if (hrMeta >= 0) {
            GLES20.glEnableVertexAttribArray(hrMeta)
            GLES20.glVertexAttribPointer(hrMeta, 4, GLES20.GL_UNSIGNED_BYTE, true, stride, 28)
        }

        GLES20.glDrawElements(GLES20.GL_TRIANGLES, vbo.indexCount, GLES20.GL_UNSIGNED_SHORT, 0)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)

        if (hrDrift >= 0) GLES20.glDisableVertexAttribArray(hrDrift)
        if (hrPetals >= 0) GLES20.glDisableVertexAttribArray(hrPetals)
        if (hrCornerUv >= 0) GLES20.glDisableVertexAttribArray(hrCornerUv)
        if (hrMeta >= 0) GLES20.glDisableVertexAttribArray(hrMeta)
    }

    private fun drawSparkleParticles() {
        val shader = particleShader ?: return
        val count = sceneState.activeParticleCount
        if (count <= 0 || !shader.use()) return

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)

        GLES20.glUniformMatrix4fv(ptViewProj, 1, false, viewProjMatrix, 0)
        val pointScale = viewportHeight.coerceAtLeast(400) / 360f
        GLES20.glUniform1f(ptPointScale, pointScale)

        val buf = sceneState.particleBuffer
        val stride = FlowerSceneState.FLOATS_PER_PARTICLE * 4

        if (ptPos >= 0) {
            GLES20.glEnableVertexAttribArray(ptPos)
            buf.position(0)
            GLES20.glVertexAttribPointer(ptPos, 3, GLES20.GL_FLOAT, false, stride, buf)
        }
        if (ptSize >= 0) {
            GLES20.glEnableVertexAttribArray(ptSize)
            buf.position(3)
            GLES20.glVertexAttribPointer(ptSize, 1, GLES20.GL_FLOAT, false, stride, buf)
        }
        if (ptAlpha >= 0) {
            GLES20.glEnableVertexAttribArray(ptAlpha)
            buf.position(4)
            GLES20.glVertexAttribPointer(ptAlpha, 1, GLES20.GL_FLOAT, false, stride, buf)
        }
        if (ptHue >= 0) {
            GLES20.glEnableVertexAttribArray(ptHue)
            buf.position(5)
            GLES20.glVertexAttribPointer(ptHue, 1, GLES20.GL_FLOAT, false, stride, buf)
        }

        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, count)

        if (ptPos >= 0) GLES20.glDisableVertexAttribArray(ptPos)
        if (ptSize >= 0) GLES20.glDisableVertexAttribArray(ptSize)
        if (ptAlpha >= 0) GLES20.glDisableVertexAttribArray(ptAlpha)
        if (ptHue >= 0) GLES20.glDisableVertexAttribArray(ptHue)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun cacheUniformAndAttribLocations(
        bd: ShaderProgram,
        hr: ShaderProgram,
        fl: ShaderProgram,
        pt: ShaderProgram,
    ) {
        bdPos = bd.attrib("aPos")
        bdBreathe = bd.uniform("uBreathe")
        bdAspect = bd.uniform("uAspect")

        flView = fl.uniform("uViewMatrix")
        flProj = fl.uniform("uProjMatrix")
        flTex = fl.uniform("uTex")
        flTime = fl.uniform("uTime")
        flBorn = fl.uniform("uBorn")
        flWeave = fl.uniform("uWeave")
        flStem = fl.uniform("uStem")
        flPulse = fl.uniform("uPulse")
        flSizeScale = fl.uniform("uSizeScale")
        flAlphaScale = fl.uniform("uAlphaScale")
        flCloseUp = fl.uniform("uCloseUp")
        flSwirl = fl.attrib("aSwirl")
        flRose = fl.attrib("aRose")
        flCol = fl.attrib("aCol")
        flMeta = fl.attrib("aMeta")
        flCornerUv = fl.attrib("aCornerUv")

        hrView = hr.uniform("uViewMatrix")
        hrProj = hr.uniform("uProjMatrix")
        hrTex = hr.uniform("uTex")
        hrTime = hr.uniform("uTime")
        hrIntro = hr.uniform("uIntro")
        hrMerge = hr.uniform("uMerge")
        hrFade = hr.uniform("uFadeOut")
        hrGlow = hr.uniform("uGlowPulse")
        hrDrift = hr.attrib("aDrift")
        hrPetals = hr.attrib("aPetals")
        hrCornerUv = hr.attrib("aCornerUv")
        hrMeta = hr.attrib("aMeta")

        ptViewProj = pt.uniform("uViewProjMatrix")
        ptPointScale = pt.uniform("uPointScale")
        ptPos = pt.attrib("aPos")
        ptSize = pt.attrib("aSize")
        ptAlpha = pt.attrib("aAlpha")
        ptHue = pt.attrib("aHue")
    }

    private fun releaseGpuResources() {
        backdropShader?.release(); backdropShader = null
        heroShader?.release(); heroShader = null
        flowerShader?.release(); flowerShader = null
        particleShader?.release(); particleShader = null
        wordAtlas?.release(); wordAtlas = null
        heroVbo?.release(); heroVbo = null
        for (chunk in flowerVbos) {
            chunk.release()
        }
        flowerVbos = emptyList()
    }
}

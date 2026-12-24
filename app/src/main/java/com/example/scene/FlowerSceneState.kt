package com.example.scene

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Immutable frame snapshot (used by unit tests).
 */
data class FlowerFrameSnapshot(
    val wallTime: Float,
    val elapsed: Float,
    val heroIntro: Float,
    val heroMerge: Float,
    val heroFade: Float,
    val microBorn: Float,
    val microWeave: Float,
    val stemIgnite: Float,
    val glowPulse: Float,
    val camX: Float,
    val camY: Float,
    val camZ: Float,
    val lookY: Float,
    val yawRad: Float,
    val pitchRad: Float,
    val cameraDistance: Float,
    val bloomAmount: Float,
)

/**
 * Zero-allocation reusable snapshot populated on the GL render thread every frame.
 */
class MutableFlowerSnapshot {
    var wallTime: Float = 0f
    var elapsed: Float = 0f
    var heroIntro: Float = 0f
    var heroMerge: Float = 0f
    var heroFade: Float = 1f
    var microBorn: Float = 0f
    var microWeave: Float = 0f
    var stemIgnite: Float = 0f
    var glowPulse: Float = 0f
    var camX: Float = 6.8f
    var camY: Float = 2.6f
    var camZ: Float = 0.8f
    var lookY: Float = 2.45f
    var yawRad: Float = 0.10f
    var pitchRad: Float = 0.04f
    var cameraDistance: Float = 6.8f
    var bloomAmount: Float = 0f

    fun toImmutable(): FlowerFrameSnapshot = FlowerFrameSnapshot(
        wallTime = wallTime,
        elapsed = elapsed,
        heroIntro = heroIntro,
        heroMerge = heroMerge,
        heroFade = heroFade,
        microBorn = microBorn,
        microWeave = microWeave,
        stemIgnite = stemIgnite,
        glowPulse = glowPulse,
        camX = camX,
        camY = camY,
        camZ = camZ,
        lookY = lookY,
        yawRad = yawRad,
        pitchRad = pitchRad,
        cameraDistance = cameraDistance,
        bloomAmount = bloomAmount,
    )
}

class FlowerSceneState {

    private val lock = Any()

    // 30s cinematic choreography timeline
    private var wallTime: Float = 0f
    private var elapsed: Float = 0f
    private var autoCam: Boolean = true

    // User touch orbit state (seamlessly initialized from active autoCam pose on first touch)
    private var userYaw: Float = 0.25f
    private var userPitch: Float = 0.34f
    private var userDist: Float = 21.5f
    private var userLookY: Float = 0.10f
    private var velYaw: Float = 0f
    private var velPitch: Float = 0f
    private var targetDist: Float = 21.5f
    private var isDragging: Boolean = false

    // Smoothly damped camera position & lookAt
    private var camInitialized: Boolean = false
    private var smoothCamX: Float = 6.8f
    private var smoothCamY: Float = 2.6f
    private var smoothCamZ: Float = 0.8f
    private var smoothLookY: Float = 2.45f

    private var currentAz: Float = 0.10f
    private var currentPt: Float = 0.04f
    private var currentDist: Float = 6.8f
    private var currentLookY: Float = 2.45f

    // Radiant tap bloom shimmer pulse
    private var glowPulse: Float = 0f
    private var bloomSpringOffset: Float = 0f
    private var bloomSpringVelocity: Float = 0f

    // Drifting golden pollen motes (scaled by device tier) + tap-burst sparkles
    private val random = Random(133742)
    private val totalParticles = MAX_MOTE_COUNT + BURST_COUNT
    private var moteBudget: Int = MAX_MOTE_COUNT
    private val px = FloatArray(totalParticles)
    private val py = FloatArray(totalParticles)
    private val pz = FloatArray(totalParticles)
    private val vx = FloatArray(totalParticles)
    private val vy = FloatArray(totalParticles)
    private val vz = FloatArray(totalParticles)
    private val life = FloatArray(totalParticles)
    private val maxLife = FloatArray(totalParticles)
    private val baseSize = FloatArray(totalParticles)
    private val hueShift = FloatArray(totalParticles)
    private val phase = FloatArray(totalParticles)
    private var burstCursor = 0
    private var activeBurstCount = 0

    val particleBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(totalParticles * FLOATS_PER_PARTICLE * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val particleStaging = FloatArray(totalParticles * FLOATS_PER_PARTICLE)

    @Volatile
    var activeParticleCount: Int = MAX_MOTE_COUNT
        private set

    init {
        initGoldenMotes()
    }

    fun setMoteBudget(count: Int) {
        synchronized(lock) {
            moteBudget = count.coerceIn(48, MAX_MOTE_COUNT)
        }
    }

    fun onDragStart() {
        synchronized(lock) {
            handOffAutoCamLocked()
            isDragging = true
            velYaw = 0f
            velPitch = 0f
        }
    }

    fun onDragDelta(dxPx: Float, dyPx: Float, minScreenDimPx: Float) {
        val scale = 2.85f / max(minScreenDimPx, 320f)
        val dYaw = dxPx * scale
        val dPitch = dyPx * scale
        synchronized(lock) {
            handOffAutoCamLocked()
            userYaw += dYaw
            userPitch = (userPitch + dPitch).coerceIn(MIN_PITCH, MAX_PITCH)
            velYaw = velYaw * 0.45f + (dYaw * 50f) * 0.55f
            velPitch = velPitch * 0.45f + (dPitch * 50f) * 0.55f
        }
    }

    fun onDragEnd() {
        synchronized(lock) {
            isDragging = false
            velYaw = velYaw.coerceIn(-6.5f, 6.5f)
            velPitch = velPitch.coerceIn(-4.5f, 4.5f)
        }
    }

    fun onPinchZoom(zoomFactor: Float) {
        if (!zoomFactor.isFinite() || zoomFactor <= 0.01f) return
        synchronized(lock) {
            handOffAutoCamLocked()
            val boosted = zoomFactor.pow(1.25f)
            targetDist = (targetDist / boosted).coerceIn(MIN_ZOOM, MAX_ZOOM)
        }
    }

    fun onToggleCloseUpZoom() {
        synchronized(lock) {
            handOffAutoCamLocked()
            if (targetDist > 9.5f) {
                // Glide smoothly right into a lush close-up of the glowing "amber" petals
                targetDist = CLOSE_UP_ZOOM
                userPitch = userPitch.coerceIn(0.28f, 0.72f)
            } else {
                // Pull back out to admire the full rose + thorny stem + leaves
                targetDist = FULL_VIEW_ZOOM
            }
            velYaw *= 0.35f
            velPitch *= 0.35f
        }
    }

    fun onTapBloom() {
        synchronized(lock) {
            bloomSpringVelocity = (bloomSpringVelocity + 3.4f).coerceAtMost(4.8f)
            glowPulse = 1.0f
            spawnSparkleBurstLocked(count = if (moteBudget <= 130) 28 else 42)
        }
    }

    fun onReplayAnimation() {
        synchronized(lock) {
            elapsed = 0f
            autoCam = true
            camInitialized = false
            velYaw = 0f
            velPitch = 0f
            glowPulse = 0.65f
        }
    }

    fun onDoubleTapReplay() = onReplayAnimation()

    private fun handOffAutoCamLocked() {
        if (autoCam) {
            autoCam = false
            userYaw = currentAz
            userPitch = currentPt.coerceIn(MIN_PITCH, MAX_PITCH)
            userDist = currentDist.coerceIn(MIN_ZOOM, MAX_ZOOM)
            targetDist = userDist
            userLookY = currentLookY
        }
    }

    /**
     * Zero-allocation frame step for the OpenGL render thread.
     */
    fun stepInto(dtRaw: Float, out: MutableFlowerSnapshot) {
        val dt = dtRaw.coerceIn(0.001f, 0.05f)
        synchronized(lock) {
            wallTime += dt
            elapsed = min(DURATION, elapsed + dt)

            val springAcc = -20f * bloomSpringOffset - 4.2f * bloomSpringVelocity
            bloomSpringVelocity += springAcc * dt
            bloomSpringOffset = (bloomSpringOffset + bloomSpringVelocity * dt).coerceIn(-0.10f, 0.55f)
            glowPulse = max(0f, glowPulse - dt * 0.72f)

            val heroIntro  = 0.28f + 0.72f * smoother(0.0f, 5.2f, elapsed)
            val heroMerge  = smoother(6.5f, 14.5f, elapsed)
            val heroFade   = 1.0f - smoother(14.5f, 21.5f, elapsed) * 0.78f

            val microBorn  = 0.28f + 0.72f * smoother(0.0f, 10.5f, elapsed)
            val microWeave = 0.12f + 0.88f * smoother(2.4f, 13.2f, elapsed)
            val stemIgnite = 0.40f + 0.60f * smoother(1.2f, 8.5f, elapsed)

            val desiredCamX: Float
            val desiredCamY: Float
            val desiredCamZ: Float
            val desiredLookY: Float

            if (autoCam && !isDragging) {
                val t = elapsed
                val postOrbit = max(0f, wallTime - DURATION) * 0.13f
                val azBase = 0.10f + t * 0.185f + 0.32f * sin(t * 0.27f) + postOrbit
                val reveal = smoother(13.0f, 29.8f, t)
                val wordDip = -0.14f * sin(min(1f, t / 13.5f) * PI.toFloat())
                val ptBase = 0.04f + wordDip + reveal * 0.36f
                val zoomOut = max(0f, (t - 12.6f) / (DURATION - 12.6f)).pow(1.35f) * 19.2f
                val dist = 6.8f + 1.8f * smoother(0.0f, 14.0f, t) + zoomOut
                val ly = 2.45f - smoother(12.8f, 25.0f, t) * 2.60f

                val az = azBase + sin(wallTime * 0.38f) * 0.035f
                val pt = ptBase + cos(wallTime * 0.31f) * 0.02f

                currentAz = az
                currentPt = pt
                currentDist = dist
                currentLookY = ly

                val cosPt = cos(pt)
                desiredCamX = cos(az) * cosPt * dist
                desiredCamY = ly + sin(pt) * dist
                desiredCamZ = sin(az) * cosPt * dist
                desiredLookY = ly
            } else {
                if (!isDragging) {
                    val friction = exp(-2.4f * dt)
                    velYaw *= friction
                    velPitch *= friction
                    userYaw += velYaw * dt
                    userPitch = (userPitch + velPitch * dt).coerceIn(MIN_PITCH, MAX_PITCH)
                    val idleFactor = 1f - min(1f, abs(velYaw) * 2.2f)
                    userYaw += 0.08f * idleFactor * dt
                }
                val zoomBlend = 1f - exp(-10.0f * dt)
                userDist += (targetDist - userDist) * zoomBlend
                // When zoomed out, frame the full rose + stem; when zoomed in close, glide focus up into the glowing petals
                val fullViewLy = 2.45f - smoother(12.8f, 25.0f, elapsed) * 2.35f
                val closeUpFactor = 1f - smoother(2.6f, 16.0f, userDist)
                val targetLy = fullViewLy + (BLOOM_HEART_Y - fullViewLy) * closeUpFactor
                userLookY += (targetLy - userLookY) * (1f - exp(-4.5f * dt))

                currentAz = userYaw
                currentPt = userPitch
                currentDist = userDist
                currentLookY = userLookY

                val cosPt = cos(userPitch)
                desiredCamX = cos(userYaw) * cosPt * userDist
                desiredCamY = userLookY + sin(userPitch) * userDist
                desiredCamZ = sin(userYaw) * cosPt * userDist
                desiredLookY = userLookY
            }

            if (!camInitialized) {
                smoothCamX = desiredCamX
                smoothCamY = desiredCamY
                smoothCamZ = desiredCamZ
                smoothLookY = desiredLookY
                camInitialized = true
            } else {
                val damp = 1f - exp(-dt * (if (isDragging) 12.0f else 4.2f))
                smoothCamX += (desiredCamX - smoothCamX) * damp
                smoothCamY += (desiredCamY - smoothCamY) * damp
                smoothCamZ += (desiredCamZ - smoothCamZ) * damp
                smoothLookY += (desiredLookY - smoothLookY) * (damp * 1.15f).coerceAtMost(1f)
            }

            stepParticlesLocked(dt)

            out.wallTime = wallTime
            out.elapsed = elapsed
            out.heroIntro = heroIntro
            out.heroMerge = heroMerge
            out.heroFade = heroFade
            out.microBorn = microBorn
            out.microWeave = microWeave
            out.stemIgnite = stemIgnite
            out.glowPulse = (glowPulse + max(0f, bloomSpringOffset)).coerceIn(0f, 1.35f)
            out.camX = smoothCamX
            out.camY = smoothCamY
            out.camZ = smoothCamZ
            out.lookY = smoothLookY
            out.yawRad = currentAz
            out.pitchRad = currentPt
            out.cameraDistance = currentDist
            out.bloomAmount = (microWeave + bloomSpringOffset).coerceIn(0f, 1.8f)
        }
    }

    fun stepAndBuildSnapshot(dtRaw: Float): FlowerFrameSnapshot {
        val snap = MutableFlowerSnapshot()
        stepInto(dtRaw, snap)
        return snap.toImmutable()
    }

    private fun smoother(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * t * (t * (t * 6f - 15f) + 10f)
    }

    private fun initGoldenMotes() {
        for (i in 0 until MAX_MOTE_COUNT) {
            val r = 3.0f + random.nextFloat() * 16.0f
            val a = random.nextFloat() * 2f * PI.toFloat()
            px[i] = cos(a) * r
            py[i] = (random.nextFloat() - 0.5f) * 16.0f
            pz[i] = sin(a) * r
            vx[i] = 0.018f
            vy[i] = 0.16f
            vz[i] = r
            life[i] = 1f
            maxLife[i] = 1f
            baseSize[i] = 26f + random.nextFloat() * 22f
            hueShift[i] = random.nextFloat()
            phase[i] = a
        }
        for (i in MAX_MOTE_COUNT until totalParticles) {
            life[i] = 0f
            maxLife[i] = 1f
        }
    }

    private fun spawnSparkleBurstLocked(count: Int) {
        for (n in 0 until count) {
            val idx = MAX_MOTE_COUNT + burstCursor
            burstCursor = (burstCursor + 1) % BURST_COUNT

            val ang = random.nextFloat() * 2f * PI.toFloat()
            val startR = 0.5f + random.nextFloat() * 2.8f
            val dirX = cos(ang)
            val dirZ = sin(ang)

            px[idx] = dirX * startR
            py[idx] = 1.6f + (random.nextFloat() - 0.5f) * 1.4f
            pz[idx] = dirZ * startR

            val speed = 1.8f + random.nextFloat() * 3.8f
            vx[idx] = dirX * speed - dirZ * 0.8f
            vy[idx] = 0.8f + random.nextFloat() * 2.6f
            vz[idx] = dirZ * speed + dirX * 0.8f

            maxLife[idx] = 1.4f + random.nextFloat() * 1.4f
            life[idx] = maxLife[idx]
            baseSize[idx] = 36f + random.nextFloat() * 44f
            hueShift[idx] = random.nextFloat()
            phase[idx] = random.nextFloat() * 20f
        }
        activeBurstCount = BURST_COUNT
    }

    private fun stepParticlesLocked(dt: Float) {
        var out = 0
        var count = 0

        // 1. Drifting golden pollen motes (capped to device moteBudget)
        val motes = moteBudget
        val baseMoteAlpha = 0.42f + glowPulse * 0.20f
        for (i in 0 until motes) {
            phase[i] += vx[i] * dt
            py[i] += vy[i] * dt
            if (py[i] > 8.5f) py[i] = -8.5f
            val r = vz[i]
            val x = cos(phase[i]) * r
            val z = sin(phase[i]) * r
            val twinkle = 0.45f + 0.55f * (0.5f + 0.5f * sin(wallTime * 1.6f + i * 1.9f))

            particleStaging[out++] = x
            particleStaging[out++] = py[i]
            particleStaging[out++] = z
            particleStaging[out++] = baseSize[i]
            particleStaging[out++] = baseMoteAlpha * twinkle
            particleStaging[out++] = hueShift[i]
            count++
        }

        // 2. Compact only active tap-triggered sparkles (skip loop entirely when idle!)
        if (activeBurstCount > 0) {
            val drag = exp(-1.55f * dt)
            var liveBursts = 0
            for (i in MAX_MOTE_COUNT until totalParticles) {
                if (life[i] > 0f) {
                    life[i] -= dt
                    if (life[i] > 0f) {
                        vx[i] *= drag
                        vz[i] *= drag
                        vy[i] = vy[i] * drag + 0.25f * dt
                        px[i] += vx[i] * dt
                        py[i] += vy[i] * dt
                        pz[i] += vz[i] * dt

                        val normLife = (life[i] / maxLife[i]).coerceIn(0f, 1f)
                        val fadeIn = ((1f - normLife) * 8f).coerceIn(0f, 1f)
                        val twinkle = 0.55f + 0.45f * sin(wallTime * 13f + phase[i])
                        val alpha = normLife * normLife * fadeIn * twinkle

                        particleStaging[out++] = px[i]
                        particleStaging[out++] = py[i]
                        particleStaging[out++] = pz[i]
                        particleStaging[out++] = baseSize[i] * (0.45f + 0.75f * normLife)
                        particleStaging[out++] = alpha
                        particleStaging[out++] = hueShift[i]
                        count++
                        liveBursts++
                    }
                }
            }
            activeBurstCount = liveBursts
        }

        activeParticleCount = count
        particleBuffer.position(0)
        particleBuffer.put(particleStaging, 0, out)
        particleBuffer.position(0)
    }

    companion object {
        const val DURATION = 30.0f
        const val FLOATS_PER_PARTICLE = 6
        private const val MAX_MOTE_COUNT = 240
        private const val BURST_COUNT = 96
        private const val MIN_PITCH = -0.55f
        private const val MAX_PITCH = 1.42f
        private const val MIN_ZOOM = 1.8f
        private const val MAX_ZOOM = 34.0f
        private const val CLOSE_UP_ZOOM = 5.4f
        private const val FULL_VIEW_ZOOM = 23.0f
        private const val BLOOM_HEART_Y = 2.35f
    }
}

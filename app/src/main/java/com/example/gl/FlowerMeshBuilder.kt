package com.example.gl

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * GPU-resident VBO chunk holding up to 15,000 packed billboard quads (60,000 verts < 65,535 GL_UNSIGNED_SHORT max).
 */
data class VboChunk(
    val vboId: Int,
    val iboId: Int,
    val quadCount: Int,
    val indexCount: Int,
    val strideBytes: Int,
) {
    fun release() {
        val ids = intArrayOf(vboId, iboId)
        GLES20.glDeleteBuffers(2, ids, 0)
    }
}

/**
 * Memory- and GPU-optimized 1:1 builder for Amber's 34-petal 5-whorl floating-word botanical rose:
 * - Compact 36-byte micro-word vertices and 32-byte hero vertices (almost 50% smaller VRAM!)
 * - Streams directly into native ByteBuffer with zero temporary per-quad array allocations
 * - Stratified index distribution (core + 34 petals + receptacle/sepals/stem/leaves evenly interleaved)
 *   so dynamic runtime LOD scaling can lower drawn quad count smoothly on weak GPUs without clipping any part.
 */
object FlowerMeshBuilder {

    const val HERO_STRIDE_BYTES = 32
    const val MICRO_STRIDE_BYTES = 36
    private const val CHUNK_QUADS = 15_000
    private const val GOLDEN_ANGLE = 2.399963229728653

    private class SeededRng(private var state: Int = 133742) {
        fun next(): Float {
            state += 0x6D2B79F5
            var t = (state xor (state ushr 15)) * (1 or state)
            t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
            val unsigned = (t xor (t ushr 14)).toLong() and 0xFFFFFFFFL
            return (unsigned.toDouble() / 4294967296.0).toFloat()
        }
    }

    private class ColorRgb(var r: Float = 0f, var g: Float = 0f, var b: Float = 0f) {
        fun setFrom(other: ColorRgb): ColorRgb {
            r = other.r; g = other.g; b = other.b
            return this
        }

        fun lerp(target: ColorRgb, t: Float): ColorRgb {
            val k = t.coerceIn(0f, 1f)
            r += (target.r - r) * k
            g += (target.g - g) * k
            b += (target.b - b) * k
            return this
        }
    }

    private data class WhorlSpec(
        val count: Int,
        val r0: Float,
        val len: Float,
        val wid: Float,
        val tilt: Float,
        val cup: Float,
        val recurve: Float,
        val y0: Float,
        val wShare: Float,
    )

    private data class RosePetalDesc(
        val wNorm: Float,
        val ang: Float,
        val r0: Float,
        val len: Float,
        val wid: Float,
        val tilt: Float,
        val cup: Float,
        val recurve: Float,
        val y0: Float,
        val weight: Float,
        val twist: Float,
    )

    fun buildBackdropQuad(): FloatBuffer {
        val verts = floatArrayOf(
            -1f, -1f,
             1f, -1f,
            -1f,  1f,
             1f,  1f,
        )
        return ByteBuffer.allocateDirect(verts.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(verts)
                position(0)
            }
    }

    /**
     * Layer A: Spaced glowing "Amber" hero voices.
     * Packed 32-byte vertex layout:
     * - 0..11:  aDrift (3 floats)
     * - 12..23: aPetals (3 floats)
     * - 24..27: aCornerUv (4 ubytes: cx01, cy01, u, v)
     * - 28..31: aMeta (4 ubytes: birth, seed, sc/2.5, 255)
     */
    fun buildHeroVoicesVbo(count: Int): VboChunk {
        val rng = SeededRng(133742)
        val n = count.coerceIn(24, 200)
        val vBuf = ByteBuffer.allocateDirect(n * 4 * HERO_STRIDE_BYTES)
            .order(ByteOrder.nativeOrder())
        val iBuf = ByteBuffer.allocateDirect(n * 6 * 2)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()

        val rows = GlyphSculptAtlas.ATLAS_ROWS

        for (i in 0 until n) {
            val u = i.toFloat() / n
            val ang = (i * GOLDEN_ANGLE).toFloat()

            val rad = 1.4f + sqrt(u) * 7.8f
            val dx = cos(ang) * rad
            val dz = sin(ang) * rad
            val dy = 2.2f + ((i % 13) - 6) * 0.62f

            val pr = 0.8f + sqrt(u) * 5.2f
            val px = cos(ang) * pr
            val pz = sin(ang) * pr
            val py = 2.4f - 0.05f * pr * pr + sin(ang * 5.0f) * 0.45f

            val ar = i % rows
            val v0Byte = toUByte(ar.toFloat() / rows)
            val v1Byte = toUByte((ar + 1).toFloat() / rows)

            val seedByte = toUByte(rng.next())
            val birthByte = toUByte(u * 0.72f)
            val scByte = toUByte((1.25f + (i % 4) * 0.16f) / 2.5f)

            // 4 corners: BL(0,0)->(0,v1), BR(1,0)->(1,v1), TR(1,1)->(1,v0), TL(0,1)->(0,v0)
            putHeroVert(vBuf, dx, dy, dz, px, py, pz, 0, 0, 0, v1Byte, birthByte, seedByte, scByte)
            putHeroVert(vBuf, dx, dy, dz, px, py, pz, -1, 0, -1, v1Byte, birthByte, seedByte, scByte)
            putHeroVert(vBuf, dx, dy, dz, px, py, pz, -1, -1, -1, v0Byte, birthByte, seedByte, scByte)
            putHeroVert(vBuf, dx, dy, dz, px, py, pz, 0, -1, 0, v0Byte, birthByte, seedByte, scByte)

            val bv = i * 4
            iBuf.put(bv.toShort())
            iBuf.put((bv + 1).toShort())
            iBuf.put((bv + 2).toShort())
            iBuf.put(bv.toShort())
            iBuf.put((bv + 2).toShort())
            iBuf.put((bv + 3).toShort())
        }

        vBuf.position(0)
        iBuf.position(0)
        return uploadPackedVboChunk(vBuf, iBuf, n, HERO_STRIDE_BYTES)
    }

    /**
     * Layer B: Floating "amber" micro-words forming the 34-petal 5-whorl rose + golden core + stem & leaves.
     * Packed 36-byte vertex layout:
     * - 0..11:  aSwirl (3 floats)
     * - 12..23: aRose (3 floats)
     * - 24..27: aCol (4 ubytes: r, g, b, 255)
     * - 28..31: aMeta (4 ubytes: seed, partNorm [0=petal, 128=stem, 255=core], layer, birth)
     * - 32..35: aCornerUv (4 ubytes: cx01, cy01, u, v)
     */
    fun buildFlowerWordCloudVbos(totalCount: Int): List<VboChunk> {
        val rng = SeededRng(543219)
        val total = totalCount.coerceIn(4_000, 30_000)

        val cIvory  = ColorRgb(1.00f, 0.97f, 0.88f)
        val cGold   = ColorRgb(0.99f, 0.90f, 0.54f)
        val cHoney  = ColorRgb(0.99f, 0.80f, 0.32f)
        val cAmber  = ColorRgb(0.96f, 0.56f, 0.08f)
        val cBurnt  = ColorRgb(0.74f, 0.25f, 0.04f)
        val cVelvet = ColorRgb(0.32f, 0.08f, 0.02f)
        val cStemHi = ColorRgb(0.43f, 0.91f, 0.72f)
        val cStemMd = ColorRgb(0.06f, 0.73f, 0.51f)
        val cStemDk = ColorRgb(0.02f, 0.37f, 0.27f)
        val col     = ColorRgb()

        val whorls = arrayOf(
            WhorlSpec(4,  0.40f, 2.75f, 1.82f, 0.20f, 1.08f, 0.14f, 1.95f, 0.10f),
            WhorlSpec(5,  0.84f, 3.55f, 2.40f, 0.44f, 0.96f, 0.36f, 1.72f, 0.15f),
            WhorlSpec(7,  1.32f, 4.45f, 3.10f, 0.72f, 0.82f, 0.68f, 1.42f, 0.22f),
            WhorlSpec(8,  1.78f, 5.40f, 3.75f, 1.00f, 0.66f, 1.04f, 1.08f, 0.26f),
            WhorlSpec(10, 2.20f, 6.15f, 4.30f, 1.26f, 0.50f, 1.36f, 0.74f, 0.27f),
        )

        val rosePetals = ArrayList<RosePetalDesc>(34)
        var pIdxAccum = 0
        for (wi in whorls.indices) {
            val w = whorls[wi]
            val wNorm = wi.toFloat() / (whorls.size - 1)
            for (k in 0 until w.count) {
                val baseAng = (k.toFloat() / w.count) * (2f * PI.toFloat()) +
                    wi * 0.618f * PI.toFloat() + (k % 2) * 0.08f
                val twistSign = if (pIdxAccum++ % 2 == 0) 1f else -1f
                rosePetals += RosePetalDesc(
                    wNorm = wNorm,
                    ang = baseAng,
                    r0 = w.r0,
                    len = w.len,
                    wid = w.wid,
                    tilt = w.tilt,
                    cup = w.cup,
                    recurve = w.recurve,
                    y0 = w.y0,
                    weight = w.wShare / w.count,
                    twist = twistSign * (0.06f + wi * 0.025f),
                )
            }
        }
        val roseCdf = FloatArray(rosePetals.size)
        var acc = 0f
        for (idx in rosePetals.indices) {
            acc += rosePetals[idx].weight
            roseCdf[idx] = acc
        }

        val leafConfigs = arrayOf(
            floatArrayOf(-1.80f,  0.15f, 4.85f, 1.85f, 1.55f),
            floatArrayOf(-3.25f,  2.75f, 5.20f, 1.95f, 1.45f),
            floatArrayOf(-5.05f, -1.15f, 4.45f, 1.65f, 1.35f),
        )

        val rows = GlyphSculptAtlas.ATLAS_ROWS
        val rowV0 = ByteArray(rows) { toUByte(it.toFloat() / rows) }
        val rowV1 = ByteArray(rows) { toUByte((it + 1).toFloat() / rows) }
        val chunks = ArrayList<VboChunk>(2)
        val outPos = FloatArray(3)

        // Reuse one native staging buffer across chunks to keep peak startup RAM ultra-low
        val maxChunkQuads = minOf(CHUNK_QUADS, total)
        val vBuf = ByteBuffer.allocateDirect(maxChunkQuads * 4 * MICRO_STRIDE_BYTES)
            .order(ByteOrder.nativeOrder())
        val iBuf = ByteBuffer.allocateDirect(maxChunkQuads * 6 * 2)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()

        var globalStart = 0
        var coreSeq = 0
        while (globalStart < total) {
            val count = minOf(CHUNK_QUADS, total - globalStart)
            vBuf.clear()
            iBuf.clear()

            for (localIdx in 0 until count) {
                val i = globalStart + localIdx
                val seed = rng.next()
                val sAng = rng.next() * 2f * PI.toFloat()

                val sr = 4.8f + rng.next().pow(0.72f) * 14.5f
                val sx = cos(sAng) * sr
                val sz = sin(sAng) * sr
                val sy = 1.9f + (rng.next() - 0.5f) * 11.5f

                val rx: Float
                val ry: Float
                val rz: Float
                val partByte: Byte
                val layer: Float
                val birth: Float

                // Stratified interleaving (6% core, 78% petals, 16% stem/leaves) so any prefix is a complete rose
                val bucket = i % 100
                if (bucket < 6) {
                    // Golden stamen filaments + fuller sculptural inner rose heart
                    partByte = 255.toByte()
                    val u = ((coreSeq * 0.6180339887f) % 1f)
                    val th = (coreSeq * GOLDEN_ANGLE).toFloat()
                    coreSeq++
                    layer = u * 0.35f
                    birth = u * 0.42f
                    val r = sqrt(u) * 1.10f
                    val filamentH = 0.30f + (1f - u) * 0.78f + sin(u * 24f) * 0.14f
                    rx = cos(th) * r
                    rz = sin(th) * r
                    ry = 2.12f + filamentH
                    col.setFrom(cGold).lerp(cHoney, 0.35f + rng.next() * 0.55f)
                } else if (bucket < 84) {
                    // 34 distinct sculpted obovate rose petals across 5 fuller concentric whorls
                    partByte = 0.toByte()
                    val pick = rng.next() * acc
                    var rpIdx = 0
                    while (rpIdx < roseCdf.size - 1 && pick > roseCdf[rpIdx]) rpIdx++
                    val rp = rosePetals[rpIdx]

                    // Concentrate 38% of existing words along the curled upper lip & side margins for crisp 3D silhouette
                    val u: Float
                    val v: Float
                    val featurePick = rng.next()
                    var isRim = false
                    if (featurePick < 0.24f) {
                        u = 0.84f + rng.next() * 0.16f
                        v = rng.next() * 2f - 1f
                        isRim = true
                    } else if (featurePick < 0.38f) {
                        u = 0.16f + rng.next() * 0.84f
                        v = (if (rng.next() < 0.5f) -1f else 1f) * (0.88f + rng.next() * 0.12f)
                        isRim = true
                    } else {
                        u = rng.next().pow(0.68f)
                        v = sin((rng.next() - 0.5f) * PI.toFloat())
                    }

                    evalRosePetal(rp, u, v, outPos)
                    rx = outPos[0]; ry = outPos[1]; rz = outPos[2]

                    layer = rp.wNorm * 0.85f + u * 0.15f
                    birth = 0.10f + layer * 0.78f

                    // Deep velvet throat -> burnt amber -> molten amber -> warm honey-gold curled rim for 3D relief
                    if (u < 0.34f) {
                        col.setFrom(cVelvet).lerp(cBurnt, u / 0.34f)
                    } else if (u < 0.76f) {
                        col.setFrom(cBurnt).lerp(cAmber, (u - 0.34f) / 0.42f)
                    } else {
                        col.setFrom(cAmber).lerp(cHoney, (u - 0.76f) / 0.24f)
                    }
                    if (isRim) {
                        col.lerp(cGold, 0.38f + (1f - rp.wNorm) * 0.18f)
                    } else {
                        col.lerp(cIvory, (1f - rp.wNorm) * 0.14f)
                    }
                } else {
                    // Fuller botanical receptacle + 5 arched sepals + S-curved thorny stem + 3 contour-defined leaves
                    partByte = 128.toByte()
                    val k = rng.next()
                    layer = k
                    birth = 0.08f + k * 0.48f

                    if (k < 0.11f) {
                        val ang = rng.next() * 2f * PI.toFloat()
                        val t = rng.next()
                        val rad = 0.42f + sin(t * PI.toFloat()) * 0.68f
                        rx = cos(ang) * rad
                        rz = sin(ang) * rad
                        ry = 0.28f + t * 1.05f
                        col.setFrom(cStemDk).lerp(cStemMd, t)
                    } else if (k < 0.27f) {
                        val sk = (k - 0.11f) / 0.16f
                        val sIdx = floor(sk * 5f).toInt().coerceIn(0, 4)
                        val st = rng.next()
                        val edgePick = rng.next()
                        val sSpread = if (edgePick < 0.30f) {
                            (1f - st) * 0.32f * (if (rng.next() < 0.5f) -1f else 1f)
                        } else {
                            (1f - st) * 0.28f * (rng.next() * 2f - 1f)
                        }
                        val ang = (sIdx / 5f) * (2f * PI.toFloat()) + 0.31f + sSpread
                        val rad = 0.65f + st * 3.25f
                        rx = cos(ang) * rad
                        rz = sin(ang) * rad
                        ry = 0.85f + sin(st * PI.toFloat() * 0.85f) * 0.58f - st * st * 1.55f
                        col.setFrom(cStemMd).lerp(cStemHi, st * 0.78f)
                    } else if (k < 0.56f) {
                        val st = (k - 0.27f) / 0.29f
                        val cx = sin(st * PI.toFloat() * 1.25f) * 0.62f
                        val cz = cos(st * PI.toFloat() * 0.9f) * 0.24f - 0.22f
                        val ang = rng.next() * 2f * PI.toFloat()
                        val rad = 0.22f + (1f - st) * 0.18f
                        var sxPos = cx + cos(ang) * rad
                        val szPos = cz + sin(ang) * rad
                        var syPos = 0.45f - st * 9.2f
                        if (rng.next() < 0.055f && st > 0.14f && st < 0.86f) {
                            val thSide = if (floor(st * 6f).toInt() % 2 == 0) 1f else -1f
                            val thOut = 0.15f + rng.next() * 0.48f
                            sxPos += thSide * thOut
                            syPos -= thOut * 0.26f
                        }
                        rx = sxPos; ry = syPos; rz = szPos
                        col.setFrom(cStemDk).lerp(cStemMd, 0.38f + rng.next() * 0.55f)
                    } else {
                        val lk = (k - 0.56f) / 0.44f
                        val leafIdx = if (lk < 0.36f) 0 else if (lk < 0.72f) 1 else 2
                        val lf = leafConfigs[leafIdx]
                        val y0 = lf[0]; val ang = lf[1]; val len = lf[2]; val wid = lf[3]; val arch = lf[4]
                        val lt = rng.next().pow(0.80f)
                        val leafPick = rng.next()
                        val isEdge = leafPick < 0.26f
                        val isVein = !isEdge && leafPick < 0.48f
                        val lv = when {
                            isEdge -> (if (rng.next() < 0.5f) -1f else 1f) * (0.90f + rng.next() * 0.10f)
                            else -> rng.next() * 2f - 1f
                        }
                        val leafW = sin(lt.pow(0.75f) * PI.toFloat()) * wid * (if (isVein) 0.12f else 1.0f)
                        val along = 0.28f + lt * len
                        val across = lv * leafW * 0.5f
                        val c = cos(ang); val s = sin(ang)
                        val cx = sin(((0.45f - y0) / 9.2f) * PI.toFloat() * 1.25f) * 0.62f
                        rx = cx + c * along - s * across
                        rz = s * along + c * across
                        ry = y0 + sin(lt * PI.toFloat() * 0.78f) * arch - lt * lt * 1.05f - abs(lv) * 0.20f
                        col.setFrom(cStemDk).lerp(if (isVein || isEdge) cStemHi else cStemMd, 0.42f + lt * 0.58f)
                    }
                }

                val ar = i % rows
                val v0Byte = rowV0[ar]
                val v1Byte = rowV1[ar]
                val rByte = toUByte(col.r)
                val gByte = toUByte(col.g)
                val bByte = toUByte(col.b)
                val seedByte = toUByte(seed)
                val layerByte = toUByte(layer)
                val birthByte = toUByte(birth)

                putMicroVert(vBuf, sx, sy, sz, rx, ry, rz, rByte, gByte, bByte, seedByte, partByte, layerByte, birthByte, 0, 0, 0, v1Byte)
                putMicroVert(vBuf, sx, sy, sz, rx, ry, rz, rByte, gByte, bByte, seedByte, partByte, layerByte, birthByte, -1, 0, -1, v1Byte)
                putMicroVert(vBuf, sx, sy, sz, rx, ry, rz, rByte, gByte, bByte, seedByte, partByte, layerByte, birthByte, -1, -1, -1, v0Byte)
                putMicroVert(vBuf, sx, sy, sz, rx, ry, rz, rByte, gByte, bByte, seedByte, partByte, layerByte, birthByte, 0, -1, 0, v0Byte)

                val bv = localIdx * 4
                iBuf.put(bv.toShort())
                iBuf.put((bv + 1).toShort())
                iBuf.put((bv + 2).toShort())
                iBuf.put(bv.toShort())
                iBuf.put((bv + 2).toShort())
                iBuf.put((bv + 3).toShort())
            }

            vBuf.flip()
            iBuf.flip()
            chunks += uploadPackedVboChunk(vBuf, iBuf, count, MICRO_STRIDE_BYTES)
            globalStart += count
        }

        return chunks
    }

    private fun putHeroVert(
        buf: ByteBuffer,
        dx: Float, dy: Float, dz: Float,
        px: Float, py: Float, pz: Float,
        cx: Byte, cy: Byte, u: Byte, v: Byte,
        birth: Byte, seed: Byte, sc: Byte,
    ) {
        buf.putFloat(dx); buf.putFloat(dy); buf.putFloat(dz)
        buf.putFloat(px); buf.putFloat(py); buf.putFloat(pz)
        buf.put(cx); buf.put(cy); buf.put(u); buf.put(v)
        buf.put(birth); buf.put(seed); buf.put(sc); buf.put(-1)
    }

    private fun putMicroVert(
        buf: ByteBuffer,
        sx: Float, sy: Float, sz: Float,
        rx: Float, ry: Float, rz: Float,
        r: Byte, g: Byte, b: Byte,
        seed: Byte, part: Byte, layer: Byte, birth: Byte,
        cx: Byte, cy: Byte, u: Byte, v: Byte,
    ) {
        buf.putFloat(sx); buf.putFloat(sy); buf.putFloat(sz)
        buf.putFloat(rx); buf.putFloat(ry); buf.putFloat(rz)
        buf.put(r); buf.put(g); buf.put(b); buf.put(-1)
        buf.put(seed); buf.put(part); buf.put(layer); buf.put(birth)
        buf.put(cx); buf.put(cy); buf.put(u); buf.put(v)
    }

    private fun toUByte(value: Float): Byte =
        (value.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()

    private fun evalRosePetal(p: RosePetalDesc, u: Float, v: Float, out: FloatArray) {
        val cleft = 1.0f - 0.10f * exp(-((v * 5.0f) * (v * 5.0f))) * (u * u * u)
        val widthProfile = sin(u.coerceAtLeast(0.0001f).pow(0.72f) * PI.toFloat()).coerceAtLeast(0f).pow(0.78f) *
            (0.55f + 0.52f * u)
        val halfW = p.wid * 0.5f * widthProfile
        val localX = v * halfW

        val uEff = u * cleft
        val radialOut = p.r0 + sin(p.tilt) * (uEff * p.len) + uEff.coerceAtLeast(0.0001f).pow(2.3f) * (0.45f + p.wNorm * 1.15f)
        val archY = cos(p.tilt) * (uEff * p.len) + sin(uEff * PI.toFloat()) * 0.72f * (1.0f - p.wNorm * 0.35f)

        val lipT = max(0f, (uEff - 0.62f) / 0.38f)
        val lipCurlOut = lipT * lipT * p.recurve * 0.85f * (0.7f + 0.3f * (1f - v * v))
        val lipCurlDown = -lipT * lipT * p.recurve * 0.72f

        val cupZ = -(v * v) * p.cup * (0.35f + 0.85f * sin(uEff * PI.toFloat()))
        val ruffle = sin(v * 5.0f + p.ang * 3.0f) * 0.09f * (uEff * uEff)

        val rFinal = radialOut + lipCurlOut + cupZ * 0.55f
        val yFinal = p.y0 + archY + lipCurlDown + ruffle
        val tangX = localX

        val a = p.ang + v * p.twist * uEff
        val c = cos(a)
        val s = sin(a)
        out[0] = c * rFinal - s * tangX
        out[1] = yFinal
        out[2] = s * rFinal + c * tangX
    }

    private fun uploadPackedVboChunk(
        vBuf: ByteBuffer,
        iBuf: java.nio.ShortBuffer,
        quadCount: Int,
        strideBytes: Int,
    ): VboChunk {
        val bufs = IntArray(2)
        GLES20.glGenBuffers(2, bufs, 0)
        val vboId = bufs[0]
        val iboId = bufs[1]

        val vByteLen = quadCount * 4 * strideBytes
        val iCount = quadCount * 6

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vByteLen, vBuf, GLES20.GL_STATIC_DRAW)

        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, iboId)
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, iCount * 2, iBuf, GLES20.GL_STATIC_DRAW)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)

        return VboChunk(
            vboId = vboId,
            iboId = iboId,
            quadCount = quadCount,
            indexCount = iCount,
            strideBytes = strideBytes,
        )
    }
}

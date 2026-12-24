package com.example.gl

import android.opengl.GLES20
import android.util.Log

/**
 * Optimized OpenGL ES 2.0 shader compiler and GLSL ES 1.00 shaders for Amber's floating-word rose:
 * - Compact packed vertex attributes (aCornerUv, normalized ubyte colors/metadata) for half the VRAM bandwidth
 * - Zero-overdraw vertex culling (collapses invisible/unborn/behind-camera quads before rasterization)
 * - Fast rational/polynomial fragment falloffs replacing expensive per-pixel exp() on low-end GPUs
 * - Adaptive uSizeScale & uAlphaScale uniforms so lower-end tiers stay lush and luminous
 */
class ShaderProgram(vertexSource: String, fragmentSource: String) {

    val programId: Int
    val isValid: Boolean

    init {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        if (vertexShader == 0 || fragmentShader == 0) {
            if (vertexShader != 0) GLES20.glDeleteShader(vertexShader)
            if (fragmentShader != 0) GLES20.glDeleteShader(fragmentShader)
            programId = 0
            isValid = false
        } else {
            val id = GLES20.glCreateProgram()
            GLES20.glAttachShader(id, vertexShader)
            GLES20.glAttachShader(id, fragmentShader)
            GLES20.glLinkProgram(id)

            val linkStatus = IntArray(1)
            GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, linkStatus, 0)
            GLES20.glDeleteShader(vertexShader)
            GLES20.glDeleteShader(fragmentShader)

            if (linkStatus[0] == 0) {
                val log = GLES20.glGetProgramInfoLog(id)
                Log.e(TAG, "GLSL program link error: $log")
                GLES20.glDeleteProgram(id)
                programId = 0
                isValid = false
            } else {
                programId = id
                isValid = true
            }
        }
    }

    fun use(): Boolean {
        if (!isValid) return false
        GLES20.glUseProgram(programId)
        return true
    }

    fun attrib(name: String): Int =
        if (isValid) GLES20.glGetAttribLocation(programId, name) else -1

    fun uniform(name: String): Int =
        if (isValid) GLES20.glGetUniformLocation(programId, name) else -1

    fun release() {
        if (isValid) {
            GLES20.glDeleteProgram(programId)
        }
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return 0
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            Log.e(TAG, "GLSL compile error (type=$type): $log")
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    companion object {
        private const val TAG = "AmberShaders"

        // 1. Ultra-fast twilight radial backdrop (zero per-pixel exp() or sqrt() calls)
        const val BACKDROP_VERTEX = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() {
                vUv = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.999, 1.0);
            }
        """

        const val BACKDROP_FRAGMENT = """
            precision mediump float;
            varying vec2 vUv;
            uniform mediump float uBreathe;
            uniform mediump float uAspect;

            void main() {
                vec2 p = vUv - vec2(0.5, 0.48);
                p.x *= uAspect;
                float d2 = dot(p, p);

                vec3 edgeVoid   = vec3(0.008, 0.008, 0.015);
                vec3 midDark    = vec3(0.026, 0.020, 0.036);
                vec3 centerGlow = vec3(0.110, 0.055, 0.032);

                float radial = 1.0 / (1.0 + d2 * 2.8);
                float core = (1.0 / (1.0 + d2 * 6.5)) * uBreathe;

                vec3 col = mix(edgeVoid, midDark, radial) + centerGlow * core;

                vec2 vigUv = vUv - 0.5;
                float vig = clamp(1.18 - dot(vigUv, vigUv) * 1.45, 0.45, 1.0);
                gl_FragColor = vec4(col * vig, 1.0);
            }
        """

        // 2. Layer A: Spaced Hero "Amber" Floating Voices (32-byte packed vertex + early vertex culling)
        const val HERO_VERTEX = """
            attribute vec3 aDrift;
            attribute vec3 aPetals;
            attribute vec4 aCornerUv; // xy: corner 0..1, zw: uv 0..1
            attribute vec4 aMeta;     // x: birth 0..1, y: seed 0..1, z: scale/2.5

            uniform mat4 uViewMatrix;
            uniform mat4 uProjMatrix;
            uniform float uTime;
            uniform float uIntro;
            uniform float uMerge;
            uniform float uFadeOut;

            varying vec2 vUv;
            varying float vAlpha;
            varying float vSeed;

            void main() {
                float birth = aMeta.x;
                float seed  = aMeta.y;
                float sc    = aMeta.z * 2.5;

                float born = smoothstep(birth, birth + 0.16, uIntro);
                if (born * uFadeOut < 0.012) {
                    vUv = vec2(0.0);
                    vAlpha = 0.0;
                    vSeed = 0.0;
                    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                    return;
                }

                float mT = smoothstep(0.0, 1.0, uMerge);
                vec3 p = mix(aDrift, aPetals, mT);
                float driftAmp = 1.0 - mT * 0.6;
                p.y += sin(uTime * 0.55 + seed * 6.2831) * 0.24 * driftAmp;
                p.x += cos(uTime * 0.42 + seed * 6.2831) * 0.16 * driftAmp;

                vec4 mvPos = uViewMatrix * vec4(p, 1.0);
                if (mvPos.z > -0.5) {
                    vUv = vec2(0.0);
                    vAlpha = 0.0;
                    vSeed = 0.0;
                    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                    return;
                }

                float camDist = length(mvPos.xyz);
                float nearFade = smoothstep(1.4, 3.6, camDist);
                float closeDim = mix(0.40, 0.82, smoothstep(2.2, 11.0, camDist));
                float farFade  = clamp(1.0 - max(0.0, camDist - 12.5) / 14.5, 0.14, 1.0);
                float radialOff = length(mvPos.xy) / max(1.0, abs(mvPos.z));
                float focus = smoothstep(0.68, 0.08, radialOff);

                float alpha = born * nearFade * farFade * closeDim * uFadeOut * (0.52 + 0.36 * focus);
                if (alpha < 0.015) {
                    vUv = vec2(0.0);
                    vAlpha = 0.0;
                    vSeed = 0.0;
                    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                    return;
                }

                vUv = aCornerUv.zw;
                vSeed = seed;
                vAlpha = alpha;

                float closeScale = mix(0.74, 1.0, smoothstep(2.0, 8.5, camDist));
                float w = sc * (1.24 + focus * 0.20 - mT * 0.46) * closeScale;
                vec2 corner = aCornerUv.xy - 0.5;
                mvPos.xy += corner * vec2(w, w * 0.26);
                gl_Position = uProjMatrix * mvPos;
            }
        """

        const val HERO_FRAGMENT = """
            precision mediump float;
            uniform sampler2D uTex;
            uniform mediump float uGlowPulse;

            varying vec2 vUv;
            varying float vAlpha;
            varying float vSeed;

            void main() {
                float a = texture2D(uTex, vUv).a * vAlpha;
                if (a < 0.025) discard;
                vec3 tint = mix(vec3(0.95, 0.84, 0.62), vec3(0.92, 0.62, 0.24), vSeed * 0.68);
                tint += vec3(0.14, 0.10, 0.03) * uGlowPulse;
                gl_FragColor = vec4(tint, a * 0.78);
            }
        """

        // 3. Layer B: Floating "amber" Micro-Words (36-byte packed vertex + early vertex culling + adaptive density boost)
        const val FLOWER_VERTEX = """
            attribute vec3 aSwirl;
            attribute vec3 aRose;
            attribute vec4 aCol;      // rgb normalized 0..1
            attribute vec4 aMeta;     // x: seed, y: partNorm (0=petal, 0.5=stem, 1.0=core), z: layer, w: birth
            attribute vec4 aCornerUv; // xy: corner 0..1, zw: uv 0..1

            uniform mat4 uViewMatrix;
            uniform mat4 uProjMatrix;
            uniform float uTime;
            uniform float uBorn;
            uniform float uWeave;
            uniform float uStem;
            uniform float uPulse;
            uniform float uSizeScale;
            uniform float uAlphaScale;
            uniform float uCloseUp; // 0 = far full flower, 1 = zoomed-in close inspection

            varying vec2 vUv;
            varying vec3 vColor;
            varying float vAlpha;

            void main() {
                float seed  = aMeta.x;
                float partN = aMeta.y; // 0.0 = petal, ~0.5 = stem, 1.0 = core
                float layer = aMeta.z;
                float birth = aMeta.w;

                float alive = smoothstep(birth, birth + 0.14, uBorn);
                float isStem = step(0.25, partN) * (1.0 - step(0.75, partN));
                float isCore = step(0.75, partN);
                float stemVis = mix(1.0, uStem, isStem);

                if (alive * stemVis < 0.012) {
                    vUv = vec2(0.0);
                    vColor = vec3(0.0);
                    vAlpha = 0.0;
                    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                    return;
                }

                float wT = clamp((uWeave - layer * 0.22) * 1.28205, 0.0, 1.0);
                wT = wT * wT * (3.0 - 2.0 * wT);

                float rotAng = (1.0 - wT) * (1.7 + seed * 1.3);
                float rc = cos(rotAng);
                float rs = sin(rotAng);
                vec3 sP = vec3(
                    rc * aSwirl.x - rs * aSwirl.z,
                    aSwirl.y,
                    rs * aSwirl.x + rc * aSwirl.z
                );

                vec3 target = aRose;
                float isPetal = 1.0 - step(0.25, partN);
                float bloomKick = uPulse * (0.04 + layer * 0.10) * isPetal;
                target.xz *= (1.0 + bloomKick);
                target.y  += uPulse * 0.12 * layer * isPetal;

                vec3 p = mix(sP, target, wT);

                float wave = sin(length(p.xz) * 0.65 - uTime * 0.72);
                p.x += sin(uTime * 0.34 + p.y * 0.25) * 0.05 * wT;
                p.y += (sin(uTime * 0.42 + seed * 6.2831 + p.x * 0.22) * 0.032 + wave * 0.028) * wT;

                vec4 mvPos = uViewMatrix * vec4(p, 1.0);
                if (mvPos.z > -0.22) {
                    vUv = vec2(0.0);
                    vColor = vec3(0.0);
                    vAlpha = 0.0;
                    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                    return;
                }

                float camDist = length(mvPos.xyz);
                float nearFade = smoothstep(0.55, 2.1, camDist);
                if (nearFade < 0.015) {
                    vUv = vec2(0.0);
                    vColor = vec3(0.0);
                    vAlpha = 0.0;
                    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                    return;
                }

                // Smoothly size words for crisp close-up reading and full far-view silhouette
                float closeSize = mix(0.68, 1.12, smoothstep(1.8, 18.0, camDist));

                float baseSize = mix(mix(0.56, 0.48, isStem), 0.38, isCore);
                float wSize = (baseSize + seed * 0.16) * uSizeScale * closeSize;
                vec2 corner = aCornerUv.xy - 0.5;
                mvPos.xy += corner * vec2(wSize, wSize * 0.25);
                gl_Position = uProjMatrix * mvPos;

                // Depth-of-field exposure when zoomed in:
                // Keep foreground words right in front of the camera crisp & clearly readable (never too faint, never blinding),
                // while gently dimming background layers behind them so clutter & additive glare fade away!
                float fgFocus = 1.0 - smoothstep(3.2, 8.2, camDist);
                float closeExposure = mix(0.26, 0.62, fgFocus);
                float distExposure = mix(1.0, closeExposure, uCloseUp);

                float baseA = mix(mix(0.28, 0.36, isStem), 0.36, isCore);
                float waveDist = (layer - (1.0 - uPulse) * 1.15) * 3.5;
                float pulseFlash = (uPulse / (1.0 + waveDist * waveDist * 1.4));

                vUv = aCornerUv.zw;
                // Slightly warm & brighten foreground focused words up close for effortless reading against dark background
                vec3 readableCol = mix(aCol.rgb, max(aCol.rgb, vec3(0.92, 0.64, 0.22)), fgFocus * uCloseUp * 0.55);
                vColor = readableCol + vec3(0.26, 0.18, 0.05) * pulseFlash;
                vAlpha = min(0.72, alive * nearFade * distExposure * stemVis * (baseA + pulseFlash * 0.14) *
                    uAlphaScale * (0.92 + 0.08 * sin(uTime * 0.75 + seed * 14.0)));
            }
        """

        const val FLOWER_FRAGMENT = """
            precision mediump float;
            uniform sampler2D uTex;

            varying vec2 vUv;
            varying vec3 vColor;
            varying float vAlpha;

            void main() {
                // Crisp glyph edge reconstruction so letters stay razor-sharp even under extreme close-up zoom
                float raw = texture2D(uTex, vUv).a;
                float glyph = smoothstep(0.22, 0.66, raw);
                if (glyph < 0.04) discard;
                float a = glyph * vAlpha;
                if (a < 0.01) discard;
                gl_FragColor = vec4(vColor * 1.08, a);
            }
        """

        // 4. Layer C: Lightweight Drifting Golden Pollen Motes & Tap-Burst Sparkles (zero exp() ALU)
        const val PARTICLE_VERTEX = """
            attribute vec3 aPos;
            attribute float aSize;
            attribute float aAlpha;
            attribute float aHue;

            uniform mat4 uViewProjMatrix;
            uniform float uPointScale;

            varying float vAlpha;
            varying float vHue;

            void main() {
                if (aAlpha <= 0.012) {
                    vAlpha = 0.0;
                    vHue = 0.0;
                    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                    gl_PointSize = 0.0;
                    return;
                }
                vec4 clipPos = uViewProjMatrix * vec4(aPos, 1.0);
                gl_Position = clipPos;
                float invW = 1.0 / max(clipPos.w, 0.5);
                gl_PointSize = clamp(aSize * uPointScale * invW, 2.0, 34.0);
                float closeSoften = mix(0.32, 0.85, smoothstep(1.2, 6.0, clipPos.w));
                vAlpha = aAlpha * closeSoften;
                vHue = aHue;
            }
        """

        const val PARTICLE_FRAGMENT = """
            precision mediump float;
            varying float vAlpha;
            varying float vHue;

            void main() {
                vec2 uv = gl_PointCoord * 2.0 - 1.0;
                float r2 = dot(uv, uv);
                if (r2 > 1.0) discard;

                float inv = 1.0 - r2;
                float core = inv * inv * inv;
                vec2 aUv = abs(uv);
                float crossGlow = max(0.0, 1.0 - aUv.y * 5.5) * max(0.0, 1.0 - aUv.x * 1.2) +
                                  max(0.0, 1.0 - aUv.x * 5.5) * max(0.0, 1.0 - aUv.y * 1.2);
                float shape = clamp(core + crossGlow * 0.45, 0.0, 1.0);

                vec3 champagne = vec3(1.0, 0.96, 0.80);
                vec3 warmGold  = vec3(0.99, 0.86, 0.45);
                vec3 amberGlow = vec3(1.0, 0.62, 0.18);

                vec3 col = mix(warmGold, champagne, smoothstep(0.35, 1.0, core + vHue * 0.4));
                col = mix(amberGlow, col, 0.45 + 0.55 * vHue);

                float alpha = shape * vAlpha;
                gl_FragColor = vec4(col * alpha, alpha);
            }
        """
    }
}

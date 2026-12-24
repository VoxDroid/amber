package com.example

import com.example.scene.FlowerSceneState
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowerSceneStateTest {

    @Test
    fun thirtySecondChoreographyWeavesWordsAndPullsBackCamera() {
        val state = FlowerSceneState()
        val early = state.stepAndBuildSnapshot(0.03f)
        repeat(450) { state.stepAndBuildSnapshot(0.04f) } // ~18s into reveal
        val midReveal = state.stepAndBuildSnapshot(0.04f)
        repeat(350) { state.stepAndBuildSnapshot(0.04f) } // ~30s full bloom
        val fullBloom = state.stepAndBuildSnapshot(0.04f)

        assertTrue("Expected micro words to weave toward 1.0", midReveal.microWeave > early.microWeave + 0.5f)
        assertTrue("Expected camera to pull back smoothly during reveal", fullBloom.cameraDistance > early.cameraDistance + 12f)
    }

    @Test
    fun dragRotatesAndCarriesMomentum() {
        val state = FlowerSceneState()
        val initial = state.stepAndBuildSnapshot(0.016f)

        state.onDragStart()
        state.onDragDelta(dxPx = 120f, dyPx = 60f, minScreenDimPx = 1080f)
        state.onDragEnd()

        val afterDrag = state.stepAndBuildSnapshot(0.016f)
        assertTrue("Expected yaw to advance after horizontal drag", afterDrag.yawRad > initial.yawRad)
        assertTrue("Expected pitch to advance after vertical drag", afterDrag.pitchRad > initial.pitchRad)

        val coasting = state.stepAndBuildSnapshot(0.032f)
        assertTrue("Expected inertial yaw continuation after drag release", coasting.yawRad > afterDrag.yawRad)
    }

    @Test
    fun pinchZoomAllowsCloseUpBloomInspectionAndClampsWithinBounds() {
        val state = FlowerSceneState()
        // Advance past the 30s reveal first
        repeat(800) { state.stepAndBuildSnapshot(0.04f) }

        repeat(60) {
            state.onPinchZoom(2.2f)
            state.stepAndBuildSnapshot(0.033f)
        }
        val zoomedIn = state.stepAndBuildSnapshot(0.033f)
        assertTrue("Zoomed-in distance should reach macro close-up (<= 2.2f)", zoomedIn.cameraDistance <= 2.2f)
        assertTrue("Zoomed-in distance should stay >= 1.75f", zoomedIn.cameraDistance >= 1.75f)
        assertTrue("Close-up zoom should focus upward on the glowing rose petals", zoomedIn.lookY > 1.8f)

        repeat(70) {
            state.onPinchZoom(0.4f)
            state.stepAndBuildSnapshot(0.033f)
        }
        val zoomedOut = state.stepAndBuildSnapshot(0.033f)
        assertTrue("Zoomed-out distance should stay <= 34.1f", zoomedOut.cameraDistance <= 34.1f)
    }

    @Test
    fun tapBloomCloseUpToggleAndReplayWorkCleanly() {
        val state = FlowerSceneState()
        repeat(800) { state.stepAndBuildSnapshot(0.04f) }
        val resting = state.stepAndBuildSnapshot(0.016f)

        state.onTapBloom()
        val afterTap = state.stepAndBuildSnapshot(0.04f)
        assertTrue("Expected glowPulse to flare on tap", afterTap.glowPulse > resting.glowPulse + 0.5f)

        state.onToggleCloseUpZoom()
        repeat(50) { state.stepAndBuildSnapshot(0.033f) }
        val closeUp = state.stepAndBuildSnapshot(0.033f)
        assertTrue("Expected double-tap toggle to glide into close-up", closeUp.cameraDistance < 7.0f)

        state.onReplayAnimation()
        val replayed = state.stepAndBuildSnapshot(0.02f)
        assertTrue("Expected replay button to reset elapsed near 0", replayed.elapsed < 0.2f)
    }
}

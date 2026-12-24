package com.example.ui

import androidx.lifecycle.ViewModel
import com.example.scene.FlowerSceneState

/**
 * Preserves the interactive 3D flower camera, momentum, bloom spring, and sparkle state
 * cleanly across configuration changes such as rotation or foldable posture transitions.
 */
class FlowerViewModel : ViewModel() {

    val sceneState = FlowerSceneState()

    fun onDragStart() = sceneState.onDragStart()

    fun onDragDelta(dxPx: Float, dyPx: Float, minViewportPx: Float) {
        sceneState.onDragDelta(dxPx, dyPx, minViewportPx)
    }

    fun onDragEnd() = sceneState.onDragEnd()

    fun onPinchZoom(zoomFactor: Float) = sceneState.onPinchZoom(zoomFactor)

    fun onToggleCloseUpZoom() = sceneState.onToggleCloseUpZoom()

    fun onTapBloom() = sceneState.onTapBloom()

    fun onReplayAnimation() = sceneState.onReplayAnimation()
}

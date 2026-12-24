package com.example.ui

import android.opengl.GLSurfaceView
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.gl.AmberFlowerRenderer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Full-bleed interactive 3D floating-"amber" flower viewport with a single corner replay button.
 *
 * Touch controls:
 * - Single-finger drag: orbit and tilt smoothly in 3D with rotational momentum
 * - Two-finger pinch: zoom smoothly all the way into macro close-up of the glowing petals or out to the full stem
 * - Double-tap: toggle effortlessly between close-up petal inspection and full-flower view
 * - Single tap: shimmer pulse, golden luminescence wave, and 3D sparkle burst
 * - Corner button: replay the 30-second floating-word weaving animation from the start
 */
@Composable
fun AmberFlowerScreen(
    modifier: Modifier = Modifier,
    viewModel: FlowerViewModel = viewModel(),
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val hostView = LocalView.current
    val accessibilityLabel = stringResource(R.string.amber_flower_content_description)
    val replayLabel = stringResource(R.string.replay_animation_content_description)

    var glSurfaceView by remember { mutableStateOf<GLSurfaceView?>(null) }
    var viewportSize by remember { mutableStateOf(IntSize(1080, 1920)) }
    var replaySpinCount by remember { mutableIntStateOf(0) }
    val replayIconRotation by animateFloatAsState(
        targetValue = replaySpinCount * -360f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "replay_icon_spin",
    )

    DisposableEffect(lifecycleOwner, glSurfaceView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glSurfaceView?.onResume()
                Lifecycle.Event.ON_PAUSE -> glSurfaceView?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("amber_flower_canvas")
                .semantics {
                    contentDescription = accessibilityLabel
                }
                .onSizeChanged { size ->
                    if (size.width > 0 && size.height > 0) {
                        viewportSize = size
                    }
                }
                .pointerInput(viewModel) {
                    var lastTapTimeMs = 0L
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val downTime = firstDown.uptimeMillis
                        val downPosition = firstDown.position

                        var isDragActive = false
                        var usedMultiTouch = false
                        var maxDistanceFromDown = 0f

                        do {
                            val event = awaitPointerEvent()
                            val pressedChanges = event.changes.filter { it.pressed }
                            val pointerCount = pressedChanges.size

                            if (pointerCount >= 2) {
                                usedMultiTouch = true
                                val zoomChange = event.calculateZoom()
                                if (abs(zoomChange - 1f) > 0.002f) {
                                    viewModel.onPinchZoom(zoomChange)
                                }
                                val pan = event.calculatePan()
                                if (pan.x != 0f || pan.y != 0f) {
                                    val minDim = min(viewportSize.width, viewportSize.height).toFloat()
                                    viewModel.onDragDelta(pan.x * 0.55f, pan.y * 0.55f, minDim)
                                }
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            } else if (pointerCount == 1) {
                                val pan = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                val distFromDown = hypot(
                                    centroid.x - downPosition.x,
                                    centroid.y - downPosition.y,
                                )
                                if (distFromDown > maxDistanceFromDown) {
                                    maxDistanceFromDown = distFromDown
                                }

                                if (!isDragActive && maxDistanceFromDown > viewConfiguration.touchSlop) {
                                    isDragActive = true
                                    viewModel.onDragStart()
                                }

                                if (isDragActive && (pan.x != 0f || pan.y != 0f)) {
                                    val minDim = min(viewportSize.width, viewportSize.height).toFloat()
                                    viewModel.onDragDelta(pan.x, pan.y, minDim)
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) change.consume()
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })

                        if (isDragActive) {
                            viewModel.onDragEnd()
                        } else if (!usedMultiTouch) {
                            val upTime = currentEvent.changes.firstOrNull()?.uptimeMillis ?: downTime
                            val duration = upTime - downTime
                            if (duration <= 420L && maxDistanceFromDown <= viewConfiguration.touchSlop) {
                                if (upTime - lastTapTimeMs in 40L..340L) {
                                    viewModel.onToggleCloseUpZoom()
                                    lastTapTimeMs = 0L
                                } else {
                                    viewModel.onTapBloom()
                                    lastTapTimeMs = upTime
                                }
                                hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                    }
                },
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    GLSurfaceView(ctx).apply {
                        setEGLContextClientVersion(2)
                        setEGLConfigChooser(false)
                        preserveEGLContextOnPause = true
                        setRenderer(AmberFlowerRenderer(ctx.applicationContext, viewModel.sceneState))
                        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                        glSurfaceView = this
                    }
                },
            )
        }

        // Single unobtrusive circular replay button in the top-end corner
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.56f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.34f)),
            shadowElevation = 4.dp,
        ) {
            IconButton(
                onClick = {
                    replaySpinCount++
                    viewModel.onReplayAnimation()
                    hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                },
                modifier = Modifier.testTag("replay_animation_button"),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_replay),
                    contentDescription = replayLabel,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .size(22.dp)
                        .rotate(replayIconRotation),
                )
            }
        }
    }
}

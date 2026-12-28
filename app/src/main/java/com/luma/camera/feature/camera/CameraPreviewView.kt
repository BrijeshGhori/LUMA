package com.luma.camera.feature.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.camera.core.MeteringPoint
import androidx.camera.core.Preview
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.luma.camera.ui.theme.LumaAccent
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

class PreviewSnapshotHandle {
    internal var previewView: PreviewView? = null

    fun captureSmallBitmap(maxSidePx: Int = 160): Bitmap? {
        val view = previewView ?: return null
        val full = runCatching { view.bitmap }.getOrNull() ?: return null
        val w = full.width
        val h = full.height
        if (w <= 0 || h <= 0) return null
        val scale = (maxSidePx.toFloat() / maxOf(w, h)).coerceAtMost(1f)
        val outW = (w * scale).roundToInt().coerceAtLeast(1)
        val outH = (h * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(full, outW, outH, true)
        if (scaled !== full) full.recycle()
        return scaled
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
fun CameraPreviewView(
    showGrid: Boolean,
    snapshotHandle: PreviewSnapshotHandle,
    onSurfaceProviderReady: (Preview.SurfaceProvider) -> Unit,
    onScaleZoom: (Float) -> Unit,
    onFocusPoint: (MeteringPoint) -> Unit,
    onDisplayRotationChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }
    var focusVisible by remember { mutableStateOf(false) }
    val orientation = LocalConfiguration.current.orientation

    LaunchedEffect(focusTapOffset) {
        if (focusTapOffset != null) {
            focusVisible = true
            delay(900L)
            focusVisible = false
        }
    }

    val focusAlpha by animateFloatAsState(
        targetValue = if (focusVisible) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "focus_reticle_alpha",
    )

    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                PreviewView(context).apply {
                    implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    snapshotHandle.previewView = this

                    val scaleDetector = ScaleGestureDetector(
                        context,
                        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            override fun onScale(detector: ScaleGestureDetector): Boolean {
                                onScaleZoom(detector.scaleFactor)
                                return true
                            }
                        },
                    )

                    val tapDetector = GestureDetector(
                        context,
                        object : GestureDetector.SimpleOnGestureListener() {
                            override fun onDown(event: MotionEvent): Boolean = true

                            override fun onSingleTapUp(event: MotionEvent): Boolean {
                                if (event.pointerCount > 1 || scaleDetector.isInProgress) {
                                    return false
                                }
                                val point = meteringPointFactory.createPoint(event.x, event.y)
                                focusTapOffset = Offset(event.x, event.y)
                                onFocusPoint(point)
                                return true
                            }
                        },
                    )

                    setOnTouchListener { _, event ->
                        val handledScale = scaleDetector.onTouchEvent(event)
                        val handledTap = tapDetector.onTouchEvent(event)
                        handledScale || handledTap || true
                    }

                    post {
                        display?.rotation?.let(onDisplayRotationChanged)
                        onSurfaceProviderReady(surfaceProvider)
                    }
                }
            },
            update = { view ->
                snapshotHandle.previewView = view
                // Keep Preview.targetRotation synced with the actual window display rotation.
                // Read orientation so Compose re-runs update whenever the Activity rotates.
                if (orientation >= 0) {
                    view.display?.rotation?.let(onDisplayRotationChanged)
                }
            },
        )

        if (showGrid) {
            CompositionGridOverlay(modifier = Modifier.fillMaxSize())
        }

        val tapOffset = focusTapOffset
        if (tapOffset != null && focusAlpha > 0.01f) {
            val boxSizePx = with(LocalDensity.current) { 64.dp.roundToPx() }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (tapOffset.x - boxSizePx / 2f).roundToInt(),
                            y = (tapOffset.y - boxSizePx / 2f).roundToInt(),
                        )
                    }
                    .size(64.dp)
                    .alpha(focusAlpha)
                    .border(
                        width = 1.5.dp,
                        color = LumaAccent,
                        shape = RoundedCornerShape(4.dp),
                    ),
            )
        }
    }

    val context = LocalContext.current

    DisposableEffect(context) {
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                snapshotHandle.previewView?.display?.rotation?.let(onDisplayRotationChanged)
            }
        }
        displayManager?.registerDisplayListener(listener, null)
        onDispose {
            displayManager?.unregisterDisplayListener(listener)
            focusVisible = false
            snapshotHandle.previewView = null
        }
    }
}

@Composable
private fun CompositionGridOverlay(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val lineColor = Color.White.copy(alpha = 0.22f)
        val stroke = 0.9.dp.toPx()

        val thirdW = size.width / 3f
        val thirdH = size.height / 3f

        drawLine(lineColor, Offset(thirdW, 0f), Offset(thirdW, size.height), stroke)
        drawLine(lineColor, Offset(thirdW * 2f, 0f), Offset(thirdW * 2f, size.height), stroke)
        drawLine(lineColor, Offset(0f, thirdH), Offset(size.width, thirdH), stroke)
        drawLine(lineColor, Offset(0f, thirdH * 2f), Offset(size.width, thirdH * 2f), stroke)
    }
}
